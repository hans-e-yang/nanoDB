package org.nanodb.internal.table.v2;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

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
import static org.nanodb.internal.table.v2.BTreeTestSupport.rowType;
import static org.nanodb.internal.table.v2.BTreeTestSupport.sampleTable;

/**
 * Tests the {@link BPlusTreeTable#select} path end to end: the tree cursor
 * prunes leaves with the key ranges, and the leaf cursor filters the rows that
 * survive with the full condition.
 */
class BPlusTreeTableSelectTest {

    @Test
    void selectAllReturnsEveryRowInKeyOrder(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("selectall.ndb").toString(), 4096)) {
            BPlusTreeTable table = sampleTable(pager);

            assertEquals(List.of(1, 2, 3, 10, 11, 12, 20, 21, 22, 30, 31, 32),
                    ids(table.selectAll()));
        }
    }

    @Test
    void keyConditionNarrowsTheLeaves(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("key.ndb").toString(), 4096)) {
            BPlusTreeTable table = sampleTable(pager);

            Condition condition = new Condition.Comparison(KEY_ID, ComparisonOperation.GREATER_EQUALS, 21);
            assertEquals(List.of(21, 22, 30, 31, 32), ids(table.select(condition)));
        }
    }

    @Test
    void separatorKeyIsFoundInTheRightChild(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("separator.ndb").toString(), 4096)) {
            BPlusTreeTable table = sampleTable(pager);

            Condition condition = new Condition.Comparison(KEY_ID, ComparisonOperation.EQUAL, 20);
            assertEquals(List.of(20), ids(table.select(condition)));
        }
    }

    @Test
    void nonKeyConditionFiltersRowsWithinTheVisitedLeaves(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("nonkey.ndb").toString(), 4096)) {
            BPlusTreeTable table = sampleTable(pager);

            // The key is unconstrained, so every leaf is visited; the leaf
            // cursor must reject the non-matching rows itself.
            Condition condition = new Condition.Comparison(NAME, ComparisonOperation.EQUAL, "n21");
            assertEquals(List.of(21), ids(table.select(condition)));
        }
    }

    @Test
    void andConditionIntersectsTheKeyRange(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("and.ndb").toString(), 4096)) {
            BPlusTreeTable table = sampleTable(pager);

            Condition condition = new Condition.And(
                    new Condition.Comparison(KEY_ID, ComparisonOperation.GREATER_EQUALS, 11),
                    new Condition.Comparison(KEY_ID, ComparisonOperation.LESS_THAN, 31));

            assertEquals(List.of(11, 12, 20, 21, 22, 30), ids(table.select(condition)));
        }
    }

    @Test
    void limitStopsAtTheRequestedCount(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("limit.ndb").toString(), 4096)) {
            BPlusTreeTable table = sampleTable(pager);

            assertEquals(List.of(1, 2, 3, 10, 11), ids(table.select(Condition.TRUE, 5)));
        }
    }

    @Test
    void limitAtALeafBoundaryDoesNotSpillIntoTheNextLeaf(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("boundary.ndb").toString(), 4096)) {
            BPlusTreeTable table = sampleTable(pager);

            assertEquals(List.of(1, 2, 3), ids(table.select(Condition.TRUE, 3)));
        }
    }

    @Test
    void limitIsNotExceededAfterCrossingLeaves(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("crosslimit.ndb").toString(), 4096)) {
            BPlusTreeTable table = sampleTable(pager);

            Condition condition = new Condition.Comparison(KEY_ID, ComparisonOperation.GREATER_EQUALS, 11);
            assertEquals(List.of(11, 12, 20, 21), ids(table.select(condition, 4)));
        }
    }

    @Test
    void limitZeroReturnsNothing(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("zerolimit.ndb").toString(), 4096)) {
            BPlusTreeTable table = sampleTable(pager);

            assertEquals(List.of(), table.select(Condition.TRUE, 0));
        }
    }

    @Test
    void selectDoesNotReturnAPhantomRowPastTheLastEntry(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("phantom.ndb").toString(), 4096)) {
            BPlusTreeTable table = sampleTable(pager);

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
            BPlusTreeTable table = sampleTable(pager);

            assertThrows(MissingWhereConditionException.class, () -> table.select(null));
        }
    }
}
