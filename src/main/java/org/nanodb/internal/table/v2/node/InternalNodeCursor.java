package org.nanodb.internal.table.v2.node;

import java.util.Iterator;
import java.util.NoSuchElementException;

import org.nanodb.internal.table.v2.primaryKey.ExtendedType;
import org.nanodb.internal.table.v2.primaryKey.Range;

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

    public InternalNodeCursor(InternalNode node) {
        this.node = node;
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

    public record Entry(Range range, int pageId) {}
}