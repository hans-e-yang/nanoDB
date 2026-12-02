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
 * the row. Leaves have no sibling links; scans find the next leaf through the
 * parent's child pointers.</p>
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
     * Inserts {@code row} at {@code slot}, shifting every later row right one
     * stride. The caller is responsible for splitting {@link #Split()} the tree once count is full.
     *
     * @throws IndexOutOfBoundsException when {@code slot} is not in
     *         {@code [0, count]}
     * @throws IllegalStateException when a split is needed but {@code right} is
     *         {@code null}
     */
    public int insert(int slot, Map<String, Object> row) {
        // Count is the current element here. If slot == count, it is an append.
        int count = count();
        if (count >= capacity()) {
            throw new IllegalStateException("Leaf already at capacity; Split the node first");
        }
        if (slot < 0 || slot > count) {
            throw new IndexOutOfBoundsException("Cannot insert at slot " + slot + " (count " + count + ")");
        }

        // Move tail elements and write in slot index
        int tail = count - slot;
        if (tail > 0) {
            page.moveBytes(entryOffset(slot), entryOffset(slot + 1), tail * rowSize);
        }
        writeRow(slot, row);

        // Adjust count data in header
        int newCount = count + 1;
        setCount(newCount);
        return newCount;
    }

    public Split split(LeafNode sibling) {
        // Split at the median, keeping the floor half here. The separator is
        // the first key of the right half, matching child[i] < sep <= child[i+1].
        int count = count();
        sibling.initialize();
        int leftCount = count / 2;
        int rightCount = count - leftCount;
        for (int i = 0; i < rightCount; i++) { sibling.writeRow(i, rowAt(leftCount + i)); }

        // Simply change the count to truncate the list
        sibling.setCount(rightCount);
        setCount(leftCount);

        return new Split(sibling.keyAt(0), sibling.pageId());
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
     * yet, so it stays in the tree and its separator still routes scans to
     * it; it simply yields no rows. Reclaiming empty leaves is a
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
