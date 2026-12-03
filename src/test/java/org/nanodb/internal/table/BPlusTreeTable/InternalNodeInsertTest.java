package org.nanodb.internal.table.BPlusTreeTable;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.nanodb.internal.pager.v2.Page;
import org.nanodb.internal.table.BPlusTreeTable.node.BTreeNode;
import org.nanodb.internal.table.BPlusTreeTable.node.InternalNode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.nanodb.internal.table.BPlusTreeTable.BTreeTestSupport.KEY_ID;
import static org.nanodb.internal.table.BPlusTreeTable.BTreeTestSupport.rowType;

/**
 * Tests {@link InternalNode#insert} and {@link InternalNode#split}: separator
 * shifts and median promotion.
 */
class InternalNodeInsertTest {

    private static Page page(int id, int size) {
        return new Page(id, ByteBuffer.allocate(size), null, false);
    }

    private static InternalNode internal(int id, int size, int firstChild,
            Object... separatorsThenChildren) {
        InternalNode node = new InternalNode(page(id, size), rowType(), KEY_ID);
        node.initialize();
        node.setFirstChild(firstChild);
        int count = separatorsThenChildren.length / 2;
        for (int i = 0; i < count; i++) {
            node.writeSeparator(i, separatorsThenChildren[2 * i],
                    (Integer) separatorsThenChildren[2 * i + 1]);
        }
        node.setCount(count);
        return node;
    }

    private static List<Object> keys(InternalNode node) {
        List<Object> keys = new ArrayList<>();
        for (int i = 0; i < node.count(); i++) {
            keys.add(node.keyAt(i));
        }
        return keys;
    }

    private static List<Integer> children(InternalNode node) {
        List<Integer> children = new ArrayList<>();
        for (int i = 0; i < node.childCount(); i++) {
            children.add(node.child(i));
        }
        return children;
    }

    @Test
    void insertAtSlotShiftsSeparatorsAndChildren() {
        InternalNode node = internal(1, 128, 100, 10, 101, 20, 102);

        assertEquals(3, node.insert(1, 15, 201));

        assertEquals(List.of(10, 15, 20), keys(node));
        assertEquals(List.of(100, 101, 201, 102), children(node));
    }

    @Test
    void insertAtZeroKeepsTheFirstChild() {
        InternalNode node = internal(1, 128, 100, 10, 101, 20, 102);

        assertEquals(3, node.insert(0, 5, 200));

        assertEquals(100, node.child(0));
        assertEquals(List.of(5, 10, 20), keys(node));
        assertEquals(List.of(100, 200, 101, 102), children(node));
    }

    @Test
    void appendsAtSlotCount() {
        InternalNode node = internal(1, 128, 100, 10, 101, 20, 102);

        assertEquals(3, node.insert(2, 30, 103));

        assertEquals(List.of(10, 20, 30), keys(node));
        assertEquals(List.of(100, 101, 102, 103), children(node));
    }

    @Test
    void splitPromotesTheMedianAndCopiesTheRightHalf() {
        InternalNode left = internal(1, 64, 100, 10, 101, 20, 102, 30, 103);
        InternalNode right = new InternalNode(page(2, 64), rowType(), KEY_ID);

        BTreeNode.Split split = left.split(right);

        assertEquals(20, split.key());
        assertEquals(2, split.rightPageId());

        assertEquals(1, left.count());
        assertEquals(List.of(10), keys(left));
        assertEquals(List.of(100, 101), children(left));

        assertEquals(1, right.count());
        assertEquals(List.of(30), keys(right));
        assertEquals(List.of(102, 103), children(right));
    }

    @Test
    void splitWithEvenCountPromotesTheMiddleSeparator() {
        InternalNode left = internal(1, 128, 100, 10, 101, 20, 102, 30, 103, 40, 104);
        InternalNode right = new InternalNode(page(2, 128), rowType(), KEY_ID);

        BTreeNode.Split split = left.split(right);

        assertEquals(30, split.key());

        assertEquals(List.of(10, 20), keys(left));
        assertEquals(List.of(100, 101, 102), children(left));

        assertEquals(List.of(40), keys(right));
        assertEquals(List.of(103, 104), children(right));
    }

    @Test
    void rejectsInsertWhenFull() {
        // Page 32 = 16-byte header + 2 * 8-byte entries, so capacity is 2.
        InternalNode node = internal(1, 32, 100, 10, 101, 20, 102);

        assertThrows(IllegalStateException.class, () -> node.insert(2, 30, 103));
    }

    @Test
    void rejectsSlotOutsideTheNode() {
        InternalNode node = internal(1, 128, 100, 10, 101);

        assertThrows(IndexOutOfBoundsException.class, () -> node.insert(3, 20, 102));
        assertThrows(IndexOutOfBoundsException.class, () -> node.insert(-1, 20, 102));
    }
}
