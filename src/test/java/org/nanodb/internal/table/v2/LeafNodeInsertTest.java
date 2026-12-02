package org.nanodb.internal.table.v2;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.nanodb.internal.pager.v2.Page;
import org.nanodb.internal.table.v2.node.BTreeNode;
import org.nanodb.internal.table.v2.node.LeafNode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.nanodb.internal.table.v2.BTreeTestSupport.KEY_ID;
import static org.nanodb.internal.table.v2.BTreeTestSupport.row;
import static org.nanodb.internal.table.v2.BTreeTestSupport.rowType;

/**
 * Tests the byte-level {@link LeafNode#insert}: rows shift right, and a full
 * leaf splits its upper half into a supplied right leaf.
 */
class LeafNodeInsertTest {

    private static Page page(int id, int size) {
        return new Page(id, ByteBuffer.allocate(size), null, false);
    }

    private static LeafNode leaf(int id, int size, int... keys) {
        LeafNode node = new LeafNode(page(id, size), rowType(), KEY_ID);
        node.initialize();
        for (int i = 0; i < keys.length; i++) {
            node.writeRow(i, row(keys[i]));
        }
        node.setCount(keys.length);
        return node;
    }

    private static List<Integer> keys(LeafNode node) {
        List<Integer> keys = new ArrayList<>();
        for (int i = 0; i < node.count(); i++) {
            keys.add((Integer) node.keyAt(i));
        }
        return keys;
    }

    @Test
    void insertsAtSlotAndShiftsLaterRowsRight() {
        LeafNode node = leaf(1, 128, 10, 20, 30);

        assertNull(node.insert(1, row(15), null));

        assertEquals(4, node.count());
        assertEquals(List.of(10, 15, 20, 30), keys(node));
    }

    @Test
    void appendsWhenSlotIsAtTheEnd() {
        LeafNode node = leaf(1, 128, 10, 20);

        assertNull(node.insert(2, row(30), null));

        assertEquals(List.of(10, 20, 30), keys(node));
    }

    @Test
    void splitsAtCapacityAndReturnsTheRightSeparator() {
        // Page 64 = 16-byte header + 4 * 12-byte rows, so capacity is 4.
        LeafNode left = leaf(1, 64, 10, 20, 30);
        LeafNode right = new LeafNode(page(2, 64), rowType(), KEY_ID);

        BTreeNode.Split split = left.insert(3, row(40), right);

        assertNotNull(split);
        assertEquals(30, split.key());
        assertEquals(2, split.rightPageId());
        assertEquals(List.of(10, 20), keys(left));
        assertEquals(List.of(30, 40), keys(right));
    }

    @Test
    void rejectsSlotOutsideTheLeaf() {
        LeafNode node = leaf(1, 128, 10);

        assertThrows(IndexOutOfBoundsException.class, () -> node.insert(2, row(20), null));
        assertThrows(IndexOutOfBoundsException.class, () -> node.insert(-1, row(20), null));
    }

    @Test
    void splittingWithoutARightLeafFails() {
        LeafNode node = leaf(1, 64, 10, 20, 30);

        assertThrows(IllegalStateException.class, () -> node.insert(3, row(40), null));
    }
}
