package org.nanodb.internal.table.v2;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nanodb.internal.condition.ComparisonOperation;
import org.nanodb.internal.condition.Condition;
import org.nanodb.internal.exception.MissingWhereConditionException;
import org.nanodb.internal.pager.v2.io.PageIO;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.nanodb.internal.table.v2.BTreeTestSupport.KEY_ID;
import static org.nanodb.internal.table.v2.BTreeTestSupport.NAME;
import static org.nanodb.internal.table.v2.BTreeTestSupport.ids;
import static org.nanodb.internal.table.v2.BTreeTestSupport.sampleTable;

/**
 * Tests {@link BPlusTreeTable#delete}: the tree cursor still only selects
 * leaves, while the leaf cursor shifts later rows down and updates the count.
 */
class BPlusTreeTableDeleteTest {

    @Test
    void deleteByKeyRangeRemovesMatchingRowsAndReturnsTheCount(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("delete.ndb").toString(), 4096)) {
            BPlusTreeTable table = sampleTable(pager);

            Condition condition = new Condition.Comparison(KEY_ID, ComparisonOperation.GREATER_EQUALS, 20);
            assertEquals(6, table.delete(condition));

            assertEquals(List.of(1, 2, 3, 10, 11, 12), ids(table.selectAll()));
        }
    }

    @Test
    void nonKeyConditionDeletesWithinLeaves(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("nonkey.ndb").toString(), 4096)) {
            BPlusTreeTable table = sampleTable(pager);

            Condition condition = new Condition.Comparison(NAME, ComparisonOperation.EQUAL, "n11");
            assertEquals(1, table.delete(condition));

            assertEquals(List.of(1, 2, 3, 10, 12, 20, 21, 22, 30, 31, 32), ids(table.selectAll()));
            assertEquals(List.of(), ids(table.select(condition)));
        }
    }

    @Test
    void consecutiveRowsInTheSameLeafAreAllDeleted(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("consecutive.ndb").toString(), 4096)) {
            BPlusTreeTable table = sampleTable(pager);

            // 11 and 12 sit next to each other. After 11 is removed, 12 shifts
            // into its slot; the cursor must step back to still see it.
            Condition condition = new Condition.And(
                    new Condition.Comparison(KEY_ID, ComparisonOperation.GREATER_EQUALS, 11),
                    new Condition.Comparison(KEY_ID, ComparisonOperation.LESS_EQUALS, 12));

            assertEquals(2, table.delete(condition));
            assertEquals(List.of(1, 2, 3, 10, 20, 21, 22, 30, 31, 32), ids(table.selectAll()));
        }
    }

    @Test
    void limitStopsAfterNDeletesAcrossLeaves(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("limit.ndb").toString(), 4096)) {
            BPlusTreeTable table = sampleTable(pager);

            Condition condition = new Condition.Comparison(KEY_ID, ComparisonOperation.GREATER_EQUALS, 11);
            assertEquals(4, table.delete(condition, 4));

            // 11, 12, 20 and 21 are gone; the rest is untouched.
            assertEquals(List.of(1, 2, 3, 10, 22, 30, 31, 32), ids(table.selectAll()));
        }
    }

    @Test
    void limitZeroDeletesNothing(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("zerolimit.ndb").toString(), 4096)) {
            BPlusTreeTable table = sampleTable(pager);

            assertEquals(0, table.delete(Condition.TRUE, 0));
            assertEquals(List.of(1, 2, 3, 10, 11, 12, 20, 21, 22, 30, 31, 32), ids(table.selectAll()));
        }
    }

    @Test
    void emptyingALeafLeavesItInTheTreeButItYieldsNoRows(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("emptyleaf.ndb").toString(), 4096)) {
            BPlusTreeTable table = sampleTable(pager);

            // Delete every row of L1; the leaf itself is not reclaimed (WIP).
            Condition condition = new Condition.And(
                    new Condition.Comparison(KEY_ID, ComparisonOperation.GREATER_EQUALS, 1),
                    new Condition.Comparison(KEY_ID, ComparisonOperation.LESS_EQUALS, 3));
            assertEquals(3, table.delete(condition));

            // Scans still traverse the now-empty leaf without error.
            assertEquals(List.of(10, 11, 12, 20, 21, 22, 30, 31, 32), ids(table.selectAll()));
            assertEquals(List.of(), ids(table.select(new Condition.Comparison(
                    KEY_ID, ComparisonOperation.LESS_EQUALS, 3))));

            // Emptying the rest of the tree also works, leaving no rows at all.
            assertEquals(9, table.delete(Condition.TRUE));
            assertEquals(List.of(), table.selectAll());
        }
    }

    @Test
    void nullConditionIsRejected(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("null.ndb").toString(), 4096)) {
            BPlusTreeTable table = sampleTable(pager);

            assertThrows(MissingWhereConditionException.class, () -> table.delete(null));
        }
    }
}
