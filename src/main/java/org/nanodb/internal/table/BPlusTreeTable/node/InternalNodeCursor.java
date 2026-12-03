package org.nanodb.internal.table.BPlusTreeTable.node;

import java.util.Iterator;
import java.util.NoSuchElementException;

import org.nanodb.internal.exception.NanoDBException;
import org.nanodb.internal.pager.v2.api.Pager;
import org.nanodb.internal.table.BPlusTreeTable.primaryKey.ExtendedType;
import org.nanodb.internal.table.BPlusTreeTable.primaryKey.Range;

/**
 * Iterates the {@code count + 1} children together with the key span each
 * one covers: {@code child[0] < sep[0] <= child[1] < sep[1] <= ...}.
 * 
 * While returning a clean Entry object of pageID consists of item in range [a, b) or (-inf, b)
 */
public class InternalNodeCursor implements Iterator<InternalNodeCursor.Entry> {
    private int index = 0;
    private ExtendedType<?> starting = ExtendedType.Infinity.NEGATIVE;
    private final InternalNode node;
    private final Pager pager;

    public InternalNodeCursor(InternalNode node, Pager pager) {
        this.node = node;
        this.pager = pager;
    }

    @Override
    public boolean hasNext() {
        return index < node.childCount();
    }

    @Override
    public Entry next() {
        if (!hasNext()) {
            throw new NoSuchElementException();
        }
        int child = node.child(index);

        ExtendedType<?> end = index == node.count()
                ? ExtendedType.Infinity.POSITIVE
                : ExtendedType.finite((Comparable) node.keyAt(index), false);

        Entry entry = new Entry(new Range(starting, end), child);
        index++;
        // The next child starts where this one ended, but inclusively.
        starting = end instanceof ExtendedType.Finite<?> f ? f.withInclusive(true) : end;
        return entry;
    }

    /**
     * Inserts the separator for the child last returned by {@link #next()},
     * then splits this node if it is now full.
     *
     * <p>The new separator's left child is the child that was visited; its
     * right child is the page id carried by {@code childSplit}. Splitting
     * invalidates the cursor's cached spans, so callers that mutate should
     * re-seek rather than continue iterating.</p>
     *
     * @return the split to propagate to the parent, or {@code null} when this
     *         node still had room
     */
    public BTreeNode.Split insert(BTreeNode.Split childSplit) {
        if (node.count() >= node.capacity()) {
            throw new NanoDBException("Child Node cannot be full!");
        }

        var newCount = node.insert(index - 1, childSplit.key(), childSplit.rightPageId());
        index++;
        if (newCount >= node.capacity()) {
            InternalNode right = new InternalNode(pager.createPage(), node.rowType, node.keyColumn);
            return node.split(right);
        }

        return null;
    }

    public record Entry(Range range, int pageId) {}
}