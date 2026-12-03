package org.nanodb.internal.table.BPlusTreeTable;

import java.nio.ByteBuffer;

import org.junit.jupiter.api.Test;
import org.nanodb.internal.pager.v2.Page;
import org.nanodb.internal.table.BPlusTreeTable.node.BTreeNode;
import org.nanodb.internal.table.BPlusTreeTable.node.LeafNode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.nanodb.internal.table.BPlusTreeTable.BTreeTestSupport.KEY_ID;
import static org.nanodb.internal.table.BPlusTreeTable.BTreeTestSupport.keys;
import static org.nanodb.internal.table.BPlusTreeTable.BTreeTestSupport.row;
import static org.nanodb.internal.table.BPlusTreeTable.BTreeTestSupport.rowType;

/**
 * Tests the byte-level {@link LeafNode#insert} and {@link LeafNode#split}:
 * rows shift right, and a full leaf divides its upper half into a sibling.
 */
class LeafNodeInsertTest {

    private static Page page(int id, int size) {
        return new Page(id, ByteBuffer.allocate(size), null, false);
    }

    private static LeafNode leaf(int id, int size, int... ids) {
        LeafNode node = new LeafNode(page(id, size), rowType(), KEY_ID);
        node.initialize();
        for (int i = 0; i < ids.length; i++) {
            node.writeRow(i, row(ids[i]));
        }
        node.setCount(ids.length);
        return node;
    }

    @Test
    void insertsAtSlotAndShiftsLaterRowsRight() {
        LeafNode node = leaf(1, 128, 10, 20, 30);

        assertEquals(4, node.insert(1, row(15)));

        assertEquals(4, node.count());
        assertEquals(java.util.List.of(10, 15, 20, 30), keys(node));
    }

    @Test
    void appendsWhenSlotIsAtTheEnd() {
        LeafNode node = leaf(1, 128, 10, 20);

        assertEquals(3, node.insert(2, row(30)));

        assertEquals(java.util.List.of(10, 20, 30), keys(node));
    }

    @Test
    void splitsAtCapacityAndReturnsTheRightSeparator() {
        // Page 64 = 16-byte header + 4 * 12-byte rows, so capacity is 4.
        LeafNode left = leaf(1, 64, 10, 20, 30);
        LeafNode right = new LeafNode(page(2, 64), rowType(), KEY_ID);

        assertEquals(4, left.insert(3, row(40)));
        BTreeNode.Split split = left.split(right);

        assertEquals(30, split.key());
        assertEquals(2, split.rightPageId());
        assertEquals(java.util.List.of(10, 20), keys(left));
        assertEquals(java.util.List.of(30, 40), keys(right));
    }

    @Test
    void rejectsSlotOutsideTheLeaf() {
        LeafNode node = leaf(1, 128, 10);

        assertThrows(IndexOutOfBoundsException.class, () -> node.insert(2, row(20)));
        assertThrows(IndexOutOfBoundsException.class, () -> node.insert(-1, row(20)));
    }

    @Test
    void rejectsInsertIntoAFullLeaf() {
        // Capacity is 4, so this leaf is already full.
        LeafNode node = leaf(1, 64, 10, 20, 30, 40);

        assertThrows(IllegalStateException.class, () -> node.insert(4, row(50)));
    }
}
