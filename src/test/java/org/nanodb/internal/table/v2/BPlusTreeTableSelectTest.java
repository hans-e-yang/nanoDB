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
 * Tests the {@link BPlusTreeTable#select} path end to end: the tree cursor
 * prunes leaves with the key ranges, and the leaf cursor filters the rows that
 * survive with the full condition.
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
class BPlusTreeTableSelectTest {

    private static final String KEY_ID = "id";

    private static StructType rowType() {
        return new StructType(List.of(
                new Pair<>("id", new Int32Type()),
                new Pair<>("name", new VarCharType(8))));
    }

    private static Map<String, Object> row(int id) {
        return Map.of("id", id, "name", "n" + id);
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

    @Test
    void selectAllReturnsEveryRowInKeyOrder(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("selectall.ndb").toString(), 4096)) {
            BPlusTreeTable table = table(pager);

            assertEquals(List.of(1, 2, 3, 10, 11, 12, 20, 21, 22, 30, 31, 32),
                    ids(table.selectAll()));
        }
    }

    @Test
    void keyConditionNarrowsTheLeaves(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("key.ndb").toString(), 4096)) {
            BPlusTreeTable table = table(pager);

            Condition condition = new Condition.Comparison(KEY_ID, ComparisonOperation.GREATER_EQUALS, 21);
            assertEquals(List.of(21, 22, 30, 31, 32), ids(table.select(condition)));
        }
    }

    @Test
    void separatorKeyIsFoundInTheRightChild(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("separator.ndb").toString(), 4096)) {
            BPlusTreeTable table = table(pager);

            Condition condition = new Condition.Comparison(KEY_ID, ComparisonOperation.EQUAL, 20);
            assertEquals(List.of(20), ids(table.select(condition)));
        }
    }

    @Test
    void nonKeyConditionFiltersRowsWithinTheVisitedLeaves(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("nonkey.ndb").toString(), 4096)) {
            BPlusTreeTable table = table(pager);

            // The key is unconstrained, so every leaf is visited; the leaf
            // cursor must reject the non-matching rows itself.
            Condition condition = new Condition.Comparison("name", ComparisonOperation.EQUAL, "n21");
            assertEquals(List.of(21), ids(table.select(condition)));
        }
    }

    @Test
    void andConditionIntersectsTheKeyRange(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("and.ndb").toString(), 4096)) {
            BPlusTreeTable table = table(pager);

            Condition condition = new Condition.And(
                    new Condition.Comparison(KEY_ID, ComparisonOperation.GREATER_EQUALS, 11),
                    new Condition.Comparison(KEY_ID, ComparisonOperation.LESS_THAN, 31));

            assertEquals(List.of(11, 12, 20, 21, 22, 30), ids(table.select(condition)));
        }
    }

    @Test
    void limitStopsAtTheRequestedCount(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("limit.ndb").toString(), 4096)) {
            BPlusTreeTable table = table(pager);

            assertEquals(List.of(1, 2, 3, 10, 11), ids(table.select(Condition.TRUE, 5)));
        }
    }

    @Test
    void limitAtALeafBoundaryDoesNotSpillIntoTheNextLeaf(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("boundary.ndb").toString(), 4096)) {
            BPlusTreeTable table = table(pager);

            assertEquals(List.of(1, 2, 3), ids(table.select(Condition.TRUE, 3)));
        }
    }

    @Test
    void limitIsNotExceededAfterCrossingLeaves(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("crosslimit.ndb").toString(), 4096)) {
            BPlusTreeTable table = table(pager);

            Condition condition = new Condition.Comparison(KEY_ID, ComparisonOperation.GREATER_EQUALS, 11);
            assertEquals(List.of(11, 12, 20, 21), ids(table.select(condition, 4)));
        }
    }

    @Test
    void limitZeroReturnsNothing(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("zerolimit.ndb").toString(), 4096)) {
            BPlusTreeTable table = table(pager);

            assertEquals(List.of(), table.select(Condition.TRUE, 0));
        }
    }

    @Test
    void selectDoesNotReturnAPhantomRowPastTheLastEntry(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("phantom.ndb").toString(), 4096)) {
            BPlusTreeTable table = table(pager);

            // A zero-filled slot would read back as id 0, which also matches
            // "id <= 12"; the cursor must stop at the real count.
            Condition condition = new Condition.Comparison(KEY_ID, ComparisonOperation.LESS_EQUALS, 12);
            assertEquals(List.of(1, 2, 3, 10, 11, 12), ids(table.select(condition)));
        }
    }

    @Test
    void selectOnAFreshlyCreatedTableReturnsNothing(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("empty.ndb").toString(), 4096)) {
            int rootId = pager.createPage().getId();
            BPlusTreeTable table = BPlusTreeTable.create(pager, rowType(), rootId, KEY_ID);

            // The root has no firstChild yet; it must be treated as childless,
            // not as pointing at page 0.
            assertEquals(List.of(), table.selectAll());
        }
    }

    @Test
    void nullConditionIsRejected(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("null.ndb").toString(), 4096)) {
            BPlusTreeTable table = table(pager);

            assertThrows(MissingWhereConditionException.class, () -> table.select(null));
        }
    }
}
