package org.nanodb.internal.table.v2;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nanodb.internal.condition.ComparisonOperation;
import org.nanodb.internal.condition.Condition;
import org.nanodb.internal.exception.MissingWhereConditionException;
import org.nanodb.internal.pager.v2.io.PageIO;
import org.nanodb.internal.primitives.Int32Type;
import org.nanodb.internal.primitives.StructType;
import org.nanodb.internal.primitives.VarCharType;
import org.nanodb.internal.table.v2.node.BTreeNode;
import org.nanodb.internal.table.v2.node.InternalNode;
import org.nanodb.internal.table.v2.node.LeafNode;
import org.nanodb.utils.Pair;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Tests {@link BPlusTreeTable#update}: the tree cursor still only selects
 * leaves, while the leaf cursor rewrites matching rows in place.
 *
 * <pre>
 *                 root
 *            ┌─────┴─────┐
 *           I1 (20)      I2
 *         ┌──┴──┐      ┌──┴──┐
 *        L1    L2     L3    L4
 *     {1,2,3} {10,11,12} {20,21,22} {30,31,32}
 * </pre>
 */
class BPlusTreeTableUpdateTest {

    private static final String KEY_ID = "id";
    private static final String NAME = "name";

    private static StructType rowType() {
        return new StructType(List.of(
                new Pair<>(KEY_ID, new Int32Type()),
                new Pair<>(NAME, new VarCharType(8))));
    }

    private static Map<String, Object> row(int id) {
        return Map.of(KEY_ID, id, NAME, "n" + id);
    }

    private static LeafNode leaf(PageIO pager, int... ids) {
        LeafNode leaf = new LeafNode(pager.createPage(), rowType(), KEY_ID);
        leaf.initialize();
        for (int i = 0; i < ids.length; i++) {
            leaf.writeRow(i, row(ids[i]));
        }
        leaf.setCount(ids.length);
        return leaf;
    }

    private static InternalNode internal(PageIO pager, BTreeNode first, int separator, BTreeNode right) {
        InternalNode node = new InternalNode(pager.createPage(), rowType(), KEY_ID);
        node.initialize();
        node.setFirstChild(first.pageId());
        node.writeSeparator(0, separator, right.pageId());
        node.setCount(1);
        return node;
    }

    private static BPlusTreeTable table(PageIO pager) {
        LeafNode l1 = leaf(pager, 1, 2, 3);
        LeafNode l2 = leaf(pager, 10, 11, 12);
        LeafNode l3 = leaf(pager, 20, 21, 22);
        LeafNode l4 = leaf(pager, 30, 31, 32);

        InternalNode i1 = internal(pager, l1, 10, l2);
        InternalNode i2 = internal(pager, l3, 30, l4);
        InternalNode root = internal(pager, i1, 20, i2);

        return new BPlusTreeTable(pager, rowType(), root.pageId(), KEY_ID);
    }

    private static List<Integer> ids(List<Map<String, Object>> rows) {
        List<Integer> ids = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            ids.add((Integer) row.get(KEY_ID));
        }
        return ids;
    }

    private static String nameOf(List<Map<String, Object>> rows, int id) {
        for (Map<String, Object> row : rows) {
            if (row.get(KEY_ID).equals(id)) {
                return (String) row.get(NAME);
            }
        }
        throw new AssertionError("No row with id " + id);
    }

    private static Map<String, Object> rename(Map<String, Object> row) {
        return Map.of(KEY_ID, row.get(KEY_ID), NAME, "u" + row.get(KEY_ID));
    }

    @Test
    void updateRewritesMatchingRowsAndReturnsTheCount(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("update.ndb").toString(), 4096)) {
            BPlusTreeTable table = table(pager);

            Condition condition = new Condition.Comparison(KEY_ID, ComparisonOperation.GREATER_EQUALS, 20);
            assertEquals(6, table.update(condition, BPlusTreeTableUpdateTest::rename));

            List<Map<String, Object>> rows = table.selectAll();
            assertEquals(List.of(1, 2, 3, 10, 11, 12, 20, 21, 22, 30, 31, 32), ids(rows));
            assertEquals("n12", nameOf(rows, 12));
            assertEquals("u20", nameOf(rows, 20));
            assertEquals("u32", nameOf(rows, 32));
        }
    }

    @Test
    void nonKeyConditionFiltersWithinLeavesAndSeesTheOldRow(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("nonkey.ndb").toString(), 4096)) {
            BPlusTreeTable table = table(pager);

            // The function changes the very column the condition uses. If the
            // condition were evaluated after the update, nothing would match.
            Condition condition = new Condition.Comparison(NAME, ComparisonOperation.EQUAL, "n11");
            int updated = table.update(condition,
                    row -> Map.of(KEY_ID, row.get(KEY_ID), NAME, "changed"));

            assertEquals(1, updated);
            List<Map<String, Object>> rows = table.selectAll();
            assertEquals("changed", nameOf(rows, 11));
            assertEquals("n10", nameOf(rows, 10));
            assertEquals("n12", nameOf(rows, 12));
        }
    }

    @Test
    void limitStopsAfterNUpdatesAcrossLeaves(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("limit.ndb").toString(), 4096)) {
            BPlusTreeTable table = table(pager);

            Condition condition = new Condition.Comparison(KEY_ID, ComparisonOperation.GREATER_EQUALS, 11);
            assertEquals(4, table.update(condition, BPlusTreeTableUpdateTest::rename, 4));

            List<Map<String, Object>> rows = table.selectAll();
            assertEquals("u11", nameOf(rows, 11));
            assertEquals("u12", nameOf(rows, 12));
            assertEquals("u20", nameOf(rows, 20));
            assertEquals("u21", nameOf(rows, 21));
            assertEquals("n22", nameOf(rows, 22));
            assertEquals("n30", nameOf(rows, 30));
        }
    }

    @Test
    void limitZeroUpdatesNothing(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("zerolimit.ndb").toString(), 4096)) {
            BPlusTreeTable table = table(pager);

            assertEquals(0, table.update(Condition.TRUE, BPlusTreeTableUpdateTest::rename, 0));

            List<Map<String, Object>> rows = table.selectAll();
            assertEquals("n1", nameOf(rows, 1));
            assertEquals("n32", nameOf(rows, 32));
        }
    }

    @Test
    void keyChangingUpdateIsRejected(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("keychange.ndb").toString(), 4096)) {
            BPlusTreeTable table = table(pager);

            Condition condition = new Condition.Comparison(KEY_ID, ComparisonOperation.EQUAL, 11);
            assertThrows(IllegalArgumentException.class, () -> table.update(condition,
                    row -> Map.of(KEY_ID, 99, NAME, "moved")));

            // The key check happens before the row is written.
            assertEquals("n11", nameOf(table.selectAll(), 11));
        }
    }

    @Test
    void nullConditionIsRejected(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("null.ndb").toString(), 4096)) {
            BPlusTreeTable table = table(pager);

            assertThrows(MissingWhereConditionException.class,
                    () -> table.update(null, BPlusTreeTableUpdateTest::rename));
        }
    }
}
