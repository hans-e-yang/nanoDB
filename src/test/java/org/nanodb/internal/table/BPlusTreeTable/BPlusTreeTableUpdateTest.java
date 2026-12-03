package org.nanodb.internal.table.BPlusTreeTable;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nanodb.internal.condition.ComparisonOperation;
import org.nanodb.internal.condition.Condition;
import org.nanodb.internal.exception.MissingWhereConditionException;
import org.nanodb.internal.pager.v2.api.Pager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.nanodb.internal.table.BPlusTreeTable.BTreeTestSupport.KEY_ID;
import static org.nanodb.internal.table.BPlusTreeTable.BTreeTestSupport.NAME;
import static org.nanodb.internal.table.BPlusTreeTable.BTreeTestSupport.ids;
import static org.nanodb.internal.table.BPlusTreeTable.BTreeTestSupport.nameOf;
import static org.nanodb.internal.table.BPlusTreeTable.BTreeTestSupport.sampleTable;

/**
 * Tests {@link BPlusTreeTable#update}: the tree cursor still only selects
 * leaves, while the leaf cursor rewrites matching rows in place.
 */
class BPlusTreeTableUpdateTest {

    private static Map<String, Object> rename(Map<String, Object> row) {
        return Map.of(KEY_ID, row.get(KEY_ID), NAME, "u" + row.get(KEY_ID));
    }

    @Test
    void updateRewritesMatchingRowsAndReturnsTheCount(@TempDir Path dir) throws Exception {
        try (Pager pager = BTreeTestSupport.openPager(dir, "update.ndb")) {
            BPlusTreeTable table = sampleTable(pager);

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
        try (Pager pager = BTreeTestSupport.openPager(dir, "nonkey.ndb")) {
            BPlusTreeTable table = sampleTable(pager);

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
        try (Pager pager = BTreeTestSupport.openPager(dir, "limit.ndb")) {
            BPlusTreeTable table = sampleTable(pager);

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
        try (Pager pager = BTreeTestSupport.openPager(dir, "zerolimit.ndb")) {
            BPlusTreeTable table = sampleTable(pager);

            assertEquals(0, table.update(Condition.TRUE, BPlusTreeTableUpdateTest::rename, 0));

            List<Map<String, Object>> rows = table.selectAll();
            assertEquals("n1", nameOf(rows, 1));
            assertEquals("n32", nameOf(rows, 32));
        }
    }

    @Test
    void keyChangingUpdateIsRejected(@TempDir Path dir) throws Exception {
        try (Pager pager = BTreeTestSupport.openPager(dir, "keychange.ndb")) {
            BPlusTreeTable table = sampleTable(pager);

            Condition condition = new Condition.Comparison(KEY_ID, ComparisonOperation.EQUAL, 11);
            assertThrows(IllegalArgumentException.class, () -> table.update(condition,
                    row -> Map.of(KEY_ID, 99, NAME, "moved")));

            // The key check happens before the row is written.
            assertEquals("n11", nameOf(table.selectAll(), 11));
        }
    }

    @Test
    void nullConditionIsRejected(@TempDir Path dir) throws Exception {
        try (Pager pager = BTreeTestSupport.openPager(dir, "null.ndb")) {
            BPlusTreeTable table = sampleTable(pager);

            assertThrows(MissingWhereConditionException.class,
                    () -> table.update(null, BPlusTreeTableUpdateTest::rename));
        }
    }
}
