package org.nanodb.internal.table.BPlusTreeTable;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.NoSuchElementException;

import org.nanodb.internal.pager.v2.api.Pager;
import org.nanodb.internal.primitives.StructType;
import org.nanodb.internal.table.BPlusTreeTable.node.BTreeNode;
import org.nanodb.internal.table.BPlusTreeTable.node.InternalNode;
import org.nanodb.internal.table.BPlusTreeTable.node.InternalNodeCursor;
import org.nanodb.internal.table.BPlusTreeTable.node.LeafNode;
import org.nanodb.internal.table.BPlusTreeTable.node.LeafNodeCursor;
import org.nanodb.internal.table.BPlusTreeTable.node.BTreeNode.Split;
import org.nanodb.internal.table.BPlusTreeTable.primaryKey.Range;
import org.nanodb.internal.table.BPlusTreeTable.primaryKey.Ranges;

/**
 * Depth-first cursor over the leaves of a B+tree, in ascending key order.
 *
 * <p>The stack holds one child iterator per level, together with the key span
 * that level covers. An entry's local span is clipped to that parent span
 * before the cursor decides whether to descend, so a subtree's effective range
 * never extends past the separator of the ancestor that led to it. Entries
 * whose clipped span misses the {@link Ranges} requirement are skipped without
 * reading their page.</p>
 *
 * <p>A returned leaf is a candidate: its span intersects the requirement, but
 * it may still contain no matching row, so the caller is expected to filter
 * rows within it. This cursor deliberately does not rely on sibling links and
 * does not evaluate conditions.</p>
 */
public final class BTreeCursor implements Iterator<LeafNodeCursor> {

    /** One DFS level: the node's child iterator and the keys that node covers. */
    private record Pending(InternalNodeCursor children, Range span) {}

    private final Pager pager;
    private final StructType schema;
    private final String keyColumn;
    private final Ranges required;
    private final int rootId;
    private final Deque<Pending> pending = new ArrayDeque<>();

    /** The leaf {@link #next()} will hand back; filled by {@link #hasNext()}. */
    private LeafNodeCursor lookahead;

    /**
     * Creates a cursor over {@code root}, returning only leaves that can
     * intersect {@code required}.
     */
    public BTreeCursor(Pager pager, StructType schema, String keyColumn,
            InternalNode root, Ranges required) {
        this.pager = pager;
        this.schema = schema;
        this.keyColumn = keyColumn;
        this.required = required;
        this.rootId = root.pageId();
        pending.push(new Pending(new InternalNodeCursor(root, pager), Range.unbound));
    }

    public int getRootPageId() { return this.rootId; }

    /**
     * Advances the DFS to the next matching leaf and caches it, so the answer
     * is accurate even when the remaining subtrees are all pruned.
     */
    @Override
    public boolean hasNext() {
        return hasNext(required);
    }

    public boolean hasNext(Ranges range) {
        if (lookahead == null) {
            lookahead = advance(range);
        }
        return lookahead != null;
    }

    @Override
    public LeafNodeCursor next() {
        return next(required);
    }

    public LeafNodeCursor next(Ranges range) {
        if (!hasNext(range)) {
            throw new NoSuchElementException("No more matching leaves");
        }
        LeafNodeCursor result = lookahead;
        lookahead = null;
        return result;
    }




    /**
     * Propagates a child split up the pending path.
     *
     * <p>The split is inserted into each ancestor in turn. If an ancestor has
     * room it absorbs the split and {@code null} is returned, meaning the root
     * is unchanged. If the split reaches the root, a new root is created above
     * the old one and the root is retunrned.</p>
     *
     * <p>Either way the pending path is consumed, so the caller must reseek and recreate a new cursor
     * rather than reuse this cursor.</p>
     */
    public InternalNode split(Split s) {
        Split currentSplit = s;
        while (!pending.isEmpty() && currentSplit != null) {
            var node = pending.pop();
            currentSplit = node.children().insert(currentSplit);
        }

        if (currentSplit == null) {
            return null;
        }

        // The root split: the old root becomes the new root's first child, and
        // the promoted separator + new right sibling become its one entry.
        var newRoot = new InternalNode(pager.createPage(), schema, keyColumn);
        newRoot.initialize();
        newRoot.setFirstChild(rootId);
        newRoot.insert(0, currentSplit.key(), currentSplit.rightPageId());

        return newRoot;
    }

    /**
     * Runs the DFS until the next matching leaf is found or the tree is
     * exhausted.
     *
     * <p>The top iterator is advanced until it runs out, at which point that
     * level is popped; descending into an internal child pushes a new level, so
     * leaves come out left to right. {@link #next()} reuses this result instead
     * of traversing again.</p>
     */
    private LeafNodeCursor advance() { return advance(required); }

    private LeafNodeCursor advance(Ranges ranges) {
        while (!pending.isEmpty()) {
            // Get the most recent internal node with a children
            Pending level = pending.peek();
            if (!level.children().hasNext()) {
                pending.pop();
                continue;
            }

            // Only consider children that intersects our query
            var entry = level.children().next();
            // Add bounds of the first and last pageID based on the parent bounds
            Range span = entry.range().intersect(level.span());
            if (span.isEmpty() || !ranges.intersects(span)) continue;

            // Open the child node and return if leaf node, otherwise traverse further down
            BTreeNode node = BTreeNode.open(pager.readPage(entry.pageId()), schema, keyColumn);
            if (node instanceof LeafNode leaf) {
                return new LeafNodeCursor(leaf, pager, span);
            }

            pending.push(new Pending(new InternalNodeCursor((InternalNode) node, pager), span));
        }
        return null;

    }
}
