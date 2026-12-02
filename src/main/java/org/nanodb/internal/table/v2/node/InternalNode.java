package org.nanodb.internal.table.v2.node;

import org.nanodb.internal.pager.v2.api.Page;
import org.nanodb.internal.primitives.StructType;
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

    /**
     * Number of child pointers. A freshly initialized node has none: its
     * {@code firstChild} is still 0, which is not a valid page id.
     */
    public int childCount() {
        return firstChild() == 0 ? 0 : count() + 1;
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

}
