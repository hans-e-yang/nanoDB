package org.nanodb.internal.table.BPlusTreeTable;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nanodb.internal.pager.v2.api.Pager;
import org.nanodb.internal.primitives.Int32Type;
import org.nanodb.internal.primitives.StructType;
import org.nanodb.internal.primitives.VarCharType;
import org.nanodb.internal.table.BPlusTreeTable.node.BTreeNode;
import org.nanodb.internal.table.BPlusTreeTable.node.InternalNode;
import org.nanodb.internal.table.BPlusTreeTable.node.LeafNode;
import org.nanodb.utils.Pair;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class BTreeNodeTest {
    private static final String KEY_ID = "id";

    private static StructType rowType() {
        return new StructType(List.of(
                new Pair<>("id", new Int32Type()),
                new Pair<>("name", new VarCharType(8))));
    }

    private static Map<String, Object> row(int id, String name) {
        return Map.of("id", id, "name", name);
    }

    @Test
    public void leafRoundTripsRowsAndExtractsKeys(@TempDir Path dir) throws Exception {
        try (Pager pager = BTreeTestSupport.openPager(dir, "leaf.ndb")) {
            pager.runTransaction(tx -> {
                LeafNode node = new LeafNode(tx.createPage(), rowType(), KEY_ID);
                node.initialize();

                assertTrue(node.isLeaf());
                assertEquals(0, node.count());
                assertEquals(12, rowType().byteSize()); // sanity, row = 4 + 8

                node.writeRow(0, row(10, "ten"));
                node.writeRow(1, row(20, "twenty"));
                node.writeRow(2, row(30, "thirty"));
                node.setCount(3);

                assertEquals(3, node.count());
                assertEquals(10, node.rowAt(0).get("id"));
                assertEquals("twenty", node.rowAt(1).get("name"));
                assertEquals(30, node.keyAt(2));
            });
        }
    }

    @Test
    public void internalNodeStoresSeparatorsAndChildren(@TempDir Path dir) throws Exception {
        try (Pager pager = BTreeTestSupport.openPager(dir, "internal.ndb")) {
            pager.runTransaction(tx -> {
                InternalNode node = new InternalNode(tx.createPage(), rowType(), KEY_ID);
                node.initialize();

                assertFalse(node.isLeaf());
                node.setFirstChild(100);
                node.writeSeparator(0, 10, 101);
                node.writeSeparator(1, 20, 102);
                node.writeSeparator(2, 30, 103);
                node.setCount(3);

                assertEquals(100, node.child(0));
                assertEquals(101, node.child(1));
                assertEquals(103, node.child(3));
                assertEquals(20, node.keyAt(1));
            });
        }
    }

    @Test
    public void openReadsKindFromPage(@TempDir Path dir) throws Exception {
        try (Pager pager = BTreeTestSupport.openPager(dir, "open.ndb")) {
            pager.runTransaction(tx -> {
                LeafNode leaf = new LeafNode(tx.createPage(), rowType(), KEY_ID);
                leaf.initialize();
                assertTrue(BTreeNode.open(tx.readPage(leaf.pageId()), rowType(), KEY_ID) instanceof LeafNode);

                InternalNode internal = new InternalNode(tx.createPage(), rowType(), KEY_ID);
                internal.initialize();
                assertTrue(BTreeNode.open(tx.readPage(internal.pageId()), rowType(), KEY_ID) instanceof InternalNode);
            });
        }
    }

    @Test
    public void unknownKeyColumnIsRejected(@TempDir Path dir) throws Exception {
        try (Pager pager = BTreeTestSupport.openPager(dir, "badkey.ndb")) {
            assertThrows(IllegalArgumentException.class,
                    () -> pager.runTransaction(tx -> new LeafNode(tx.createPage(), rowType(), "missing")));
        }
    }

    @Test
    public void stringKeyIsReadFromConfiguredColumn(@TempDir Path dir) throws Exception {
        try (Pager pager = BTreeTestSupport.openPager(dir, "stringkey.ndb")) {
            pager.runTransaction(tx -> {
                LeafNode node = new LeafNode(tx.createPage(), rowType(), "name");
                node.initialize();

                node.writeRow(0, row(10, "apple"));
                node.writeRow(1, row(20, "banana"));
                node.writeRow(2, row(30, "cherry"));
                node.setCount(3);

                assertEquals("banana", node.keyAt(1));
            });
        }
    }
}
