package org.nanodb.internal.table.BPlusTreeTable;

import java.nio.ByteBuffer;
import java.util.NoSuchElementException;

import org.junit.jupiter.api.Test;
import org.nanodb.internal.pager.v2.Page;
import org.nanodb.internal.table.BPlusTreeTable.node.LeafNode;
import org.nanodb.internal.table.BPlusTreeTable.node.LeafNodeCursor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.nanodb.internal.table.BPlusTreeTable.BTreeTestSupport.KEY_ID;
import static org.nanodb.internal.table.BPlusTreeTable.BTreeTestSupport.row;
import static org.nanodb.internal.table.BPlusTreeTable.BTreeTestSupport.rowType;

class LeafNodeCursorTest {

    private static LeafNodeCursor cursor(int... ids) {
        LeafNode node = new LeafNode(
                new Page(1, ByteBuffer.allocate(256), null, false),
                rowType(), KEY_ID);
        node.initialize();
        for (int i = 0; i < ids.length; i++) {
            node.writeRow(i, row(ids[i]));
        }
        node.setCount(ids.length);
        return new LeafNodeCursor(node, null, null);
    }

    @Test
    void nextThrowsWhenTheLeafIsExhausted() {
        LeafNodeCursor cursor = cursor(7);

        assertEquals(7, cursor.next().get(KEY_ID));
        assertThrows(NoSuchElementException.class, cursor::next);
    }

    @Test
    void nextConditionReturnsNullWhenTheLeafIsExhausted() {
        LeafNodeCursor cursor = cursor(7);

        assertEquals(7, cursor.next(org.nanodb.internal.condition.Condition.TRUE).get(KEY_ID));
        assertNull(cursor.next(org.nanodb.internal.condition.Condition.TRUE));
    }
}
