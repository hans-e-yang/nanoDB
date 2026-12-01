package org.nanodb.internal.table.v2;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;

import org.nanodb.internal.pager.v2.api.Pager;
import org.nanodb.internal.primitives.StructType;
import org.nanodb.internal.table.v2.node.BTreeNode;
import org.nanodb.internal.table.v2.node.InternalNode;
import org.nanodb.internal.table.v2.node.LeafNode;
import org.nanodb.internal.table.v2.primaryKey.Range;
import org.nanodb.internal.table.v2.primaryKey.Ranges;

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
 * rows within it. This cursor deliberately does not touch the leaf chain and
 * does not evaluate conditions.</p>
 */
public final class BTreeCursor {

    /** One DFS level: the node's child iterator and the keys that node covers. */
    private record Pending(Iterator<InternalNode.Entry> children, Range span) {
    }

    private final Pager pager;
    private final StructType schema;
    private final String keyColumn;
    private final Ranges required;
    private final Deque<Pending> pending = new ArrayDeque<>();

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
        pending.push(new Pending(root.new InternalNodeCursor(root), Range.unbound));
    }

    /**
     * Returns the next leaf whose key span can satisfy {@code required}, or
     * {@code null} once the tree is exhausted.
     *
     * <p>The top iterator is advanced until it runs out, at which point that
     * level is popped; descending into an internal child pushes a new level, so
     * leaves come out left to right.</p>
     */
    public LeafNode next() {
        while (!pending.isEmpty()) {
            Pending level = pending.peek();
            if (!level.children().hasNext()) {
                pending.pop();
                continue;
            }

            InternalNode.Entry entry = level.children().next();
            Range span = entry.range().intersect(level.span());
            if (span.isEmpty() || !required.intersects(span)) {
                continue;
            }

            BTreeNode node = BTreeNode.open(pager.readPage(entry.pageId()), schema, keyColumn);
            if (node instanceof LeafNode leaf) {
                return leaf;
            }
            pending.push(new Pending(((InternalNode) node).new InternalNodeCursor((InternalNode) node), span));
        }
        return null;
    }
}
