package org.nanodb.internal.table.v2.node;

import java.util.Map;

import org.nanodb.internal.pager.v2.api.Page;
import org.nanodb.internal.primitives.StructType;

/**
 * A leaf B+tree node: it holds whole rows, laid out end-to-end.
 *
 * <pre>
 * entry i at offset HEADER_SIZE + i * rowSize
 * </pre>
 *
 * <p>The key is not stored separately — it is read from a fixed offset inside
 * the row. The {@code nextLeaf} pointer chains leaves for range scans.</p>
 */
public final class LeafNode extends BTreeNode {
    public LeafNode(Page page, StructType rowType, String keyColumn) {
        super(page, rowType, keyColumn);
    }

    @Override
    public boolean isLeaf() {
        return true;
    }

    /** Writes the header for a brand-new empty leaf. */
    public void initialize() {
        initializeHeader(KIND_LEAF);
    }

    public int nextLeaf() {
        return readInt(NEXT_LEAF_OFFSET);
    }

    public void setNextLeaf(int pageId) {
        writeInt(NEXT_LEAF_OFFSET, pageId);
    }

    /** Byte offset of a leaf entry (a whole row). */
    public int entryOffset(int slot) {
        return HEADER_SIZE + slot * rowSize;
    }

    @Override
    public Object keyAt(int slot) {
        return keyType.fromBytes(page.getData(), entryOffset(slot) + keyOffset);
    }

    /** Reads the whole row at a slot. */
    public Map<String, Object> rowAt(int slot) {
        return rowType.fromBytes(page.getData(), entryOffset(slot));
    }

    /** Overwrites a whole row at a slot. */
    public void writeRow(int slot, Map<String, Object> row) {
        page.writeBytes(entryOffset(slot), rowType.toBytes(row));
    }

    /**
     * Removes the row at {@code slot} by shifting every later row left one
     * stride, then decrementing the count.
     *
     * <p>The bytes of the old last slot are left behind; they sit past
     * {@link #count()} and are therefore invisible to readers.</p>
     *
     * <p><b>WIP — empty leaves are not reclaimed.</b> Removing the last row of
     * a leaf leaves it in the tree. Nothing merges, rebalances, or unlinks it
     * yet, so it stays in the sibling chain and its separator still routes
     * scans to it; it simply yields no rows. Reclaiming empty leaves is a
     * later change.</p>
     *
     * @throws IndexOutOfBoundsException when {@code slot} is not a live row
     */
    public void removeRow(int slot) {
        int count = count();
        if (slot < 0 || slot >= count) {
            throw new IndexOutOfBoundsException("No row at slot " + slot + " (count " + count + ")");
        }

        int tail = count - slot - 1;
        if (tail > 0) {
            page.moveBytes(entryOffset(slot + 1), entryOffset(slot), tail * rowSize);
        }
        setCount(count - 1);
    }

    @Override
    public int capacity() {
        return (page.getData().length - HEADER_SIZE) / rowSize;
    }
}
