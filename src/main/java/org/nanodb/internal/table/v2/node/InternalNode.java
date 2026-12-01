package org.nanodb.internal.table.v2.node;

import java.util.Iterator;
import java.util.NoSuchElementException;

import org.nanodb.internal.pager.v2.api.Page;
import org.nanodb.internal.primitives.StructType;
import org.nanodb.internal.table.v2.primaryKey.ExtendedType;
import org.nanodb.internal.table.v2.primaryKey.Range;

/**
 * An internal B+tree node: it holds separator keys, each paired with a child
 * pointer. Child {@code 0} lives in the header, the rest follow their
 * separators.
 *
 * <pre>
 * firstChild ── sep[0] ── child[1] ── sep[1] ── child[2] ── ...
 *
 * entry i at offset HEADER_SIZE + i * (keySize + 4)
 *   └ key (keySize bytes) | child pointer (u32)
 * </pre>
 *
 * <p>The separators delimit each child's key range:
 * {@code child[0] < sep[0] <= child[1] < sep[1] <= child[2] ...}.</p>
 */
public final class InternalNode extends BTreeNode {
    private final int stride;

    public InternalNode(Page page, StructType rowType, String keyColumn) {
        super(page, rowType, keyColumn);
        this.stride = keySize + Integer.BYTES;
    }

    @Override
    public boolean isLeaf() {
        return false;
    }

    /** Writes the header for a brand-new empty internal node. */
    public void initialize() { initializeHeader(KIND_INTERNAL); }

    public int firstChild() { return readInt(FIRST_CHILD_OFFSET); }

    public void setFirstChild(int pageId) { writeInt(FIRST_CHILD_OFFSET, pageId); }

    /** Byte offset of an internal entry (key followed by a child pointer). */
    public int entryOffset(int slot) { return HEADER_SIZE + slot * stride; }


    /** Reads child page id {@code i} (0-based over the {@code count + 1} children). */
    public int child(int i) {
        if (i == 0) {
            return firstChild();
        }
        return readInt(entryOffset(i - 1) + keySize);
    }

    /** Reads the raw separator key stored at {@code slot}. */
    @Override
    public Object keyAt(int slot) {
        return page.read(keyType, entryOffset(slot));
    }

    /** Overwrites a separator entry: a key and its right child. */
    public void writeSeparator(int slot, Object key, int child) {
        byte[] keyBytes = keyType.toBytes(key);
        int base = entryOffset(slot);
        page.writeBytes(base, keyBytes);
        writeInt(base + keySize, child);
    }

    @Override
    public int capacity() {
        return (page.getData().length - HEADER_SIZE) / stride;
    }

    public record Entry(Range range, int pageId) {}

    /**
     * Iterates the {@code count + 1} children together with the key span each
     * one covers: {@code child[0] < sep[0] <= child[1] < sep[1] <= ...}.
     */
    public class InternalNodeCursor implements Iterator<Entry> {
        private int index = 0;
        private ExtendedType<?> starting = ExtendedType.Infinity.NEGATIVE;
        private final InternalNode node;

        public InternalNodeCursor(InternalNode node) {
            this.node = node;
        }

        @Override
        public boolean hasNext() {
            return index <= node.count();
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
    }
}
