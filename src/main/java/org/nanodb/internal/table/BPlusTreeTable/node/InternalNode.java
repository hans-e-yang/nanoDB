package org.nanodb.internal.table.BPlusTreeTable.node;

import org.nanodb.internal.pager.v2.api.Page;
import org.nanodb.internal.primitives.StructType;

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

    /**
     * Inserts a separator at {@code slot}, shifting every later separator (and
     * its right-child pointer) right one stride.
     *
     * <p>The new separator's left child is the child that already sits at
     * {@code slot}; its right child is {@code rightChild}. The caller is
     * responsible for splitting {@link #split(InternalNode)} the node once
     * count is full.</p>
     *
     * @throws IndexOutOfBoundsException when {@code slot} is not in
     *         {@code [0, count]}
     * @throws IllegalStateException when the node is already at capacity
     */
    public int insert(int slot, Object key, int rightChild) {
        int count = count();
        if (count >= capacity()) {
            throw new IllegalStateException("Internal node already at capacity; split the node first");
        }
        if (slot < 0 || slot > count) {
            throw new IndexOutOfBoundsException("Cannot insert at slot " + slot + " (count " + count + ")");
        }

        // Move tail entries and write the new separator in slot index
        int tail = count - slot;
        if (tail > 0) {
            page.moveBytes(entryOffset(slot), entryOffset(slot + 1), tail * stride);
        }
        writeSeparator(slot, key, rightChild);

        int newCount = count + 1;
        setCount(newCount);
        return newCount;
    }

    /**
     * Splits this node at its median separator, keeping the floor half here and
     * copying the upper half into {@code sibling}.
     *
     * <p>Unlike a leaf split, the median separator is <em>promoted</em>: it is
     * returned for the parent to insert, and neither half keeps it. The sibling
     * takes {@code child(mid + 1)} as its first child and the separators after
     * the median together with their right children.</p>
     *
     * @return the promoted separator and the new right sibling
     */
    public Split split(InternalNode sibling) {
        int count = count();
        int mid = count / 2;
        Object promoted = keyAt(mid);

        sibling.initialize();
        sibling.setFirstChild(child(mid + 1));

        int rightCount = count - mid - 1;
        for (int i = 0; i < rightCount; i++) {
            sibling.writeSeparator(i, keyAt(mid + 1 + i), child(mid + 2 + i));
        }

        sibling.setCount(rightCount);
        setCount(mid);

        return new Split(promoted, sibling.pageId());
    }

    @Override
    public int capacity() {
        return (page.getData().length - HEADER_SIZE) / stride;
    }

}
