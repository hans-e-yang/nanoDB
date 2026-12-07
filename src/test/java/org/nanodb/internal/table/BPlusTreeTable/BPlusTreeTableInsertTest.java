package org.nanodb.internal.table.BPlusTreeTable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nanodb.internal.pager.v2.api.Pager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.nanodb.internal.table.BPlusTreeTable.BTreeTestSupport.KEY_ID;
import static org.nanodb.internal.table.BPlusTreeTable.BTreeTestSupport.ids;
import static org.nanodb.internal.table.BPlusTreeTable.BTreeTestSupport.openPager;
import static org.nanodb.internal.table.BPlusTreeTable.BTreeTestSupport.row;
import static org.nanodb.internal.table.BPlusTreeTable.BTreeTestSupport.rowType;
import static org.nanodb.internal.table.BPlusTreeTable.BTreeTestSupport.sampleTable;

/**
 * Tests {@link BPlusTreeTable#insert}: bootstrapping, merging into the right
 * leaf, leaf splits, and duplicate rejection.
 */
class BPlusTreeTableInsertTest {

    private static List<Map<String, Object>> rows(int... ids) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int id : ids) {
            rows.add(row(id));
        }
        return rows;
    }

    @Test
    void insertIntoEmptyTableCreatesTheFirstLeaf(@TempDir Path dir) throws Exception {
        try (Pager pager = openPager(dir, "empty.ndb")) {
            BPlusTreeTable table = pager.transaction(tx -> BPlusTreeTable.create(tx, rowType(), KEY_ID));

            table.insert(rows(1, 2, 3));

            assertEquals(List.of(1, 2, 3), ids(table.selectAll()));
        }
    }

    @Test
    void insertMergesIntoExistingLeaves(@TempDir Path dir) throws Exception {
        try (Pager pager = openPager(dir, "merge.ndb")) {
            BPlusTreeTable table = sampleTable(pager);

            table.insert(rows(5, 15, 25, 35));

            assertEquals(List.of(1, 2, 3, 5, 10, 11, 12, 15, 20, 21, 22, 25, 30, 31, 32, 35),
                    ids(table.selectAll()));
        }
    }

    @Test
    void insertIgnoresAnEmptyBatch(@TempDir Path dir) throws Exception {
        try (Pager pager = openPager(dir, "noop.ndb")) {
            BPlusTreeTable table = sampleTable(pager);

            table.insert(List.of());

            assertEquals(12, table.selectAll().size());
        }
    }

    @Test
    void insertInAnEarlierLeafDoesNotLeakIntoALaterLeaf(@TempDir Path dir) throws Exception {
        try (Pager pager = openPager(dir, "gap.ndb")) {
            BPlusTreeTable table = sampleTable(pager);

            // 5 belongs in the first leaf's gap; 1000 belongs in the last leaf.
            // A failed point probe for 5 must not exhaust the cursor so that
            // 1000 is appended to the first leaf.
            table.insert(rows(5, 1000));

            assertEquals(List.of(1, 2, 3, 5, 10, 11, 12, 20, 21, 22, 30, 31, 32, 1000),
                    ids(table.selectAll()));
        }
    }

    @Test
    void insertSplitsWhenTheLeafFills(@TempDir Path dir) throws Exception {
        try (Pager pager = openPager(dir, "split.ndb")) {
            BPlusTreeTable table = pager.transaction(tx -> BPlusTreeTable.create(tx, rowType(), KEY_ID));

            List<Map<String, Object>> values = new ArrayList<>();
            List<Integer> expected = new ArrayList<>();
            for (int i = 1; i <= 341; i++) {
                values.add(row(i));
                expected.add(i);
            }

            table.insert(values);

            assertEquals(expected, ids(table.selectAll()));
        }
    }

    @Test
    void duplicateKeyIsRejected(@TempDir Path dir) throws Exception {
        try (Pager pager = openPager(dir, "duplicate.ndb")) {
            BPlusTreeTable table = sampleTable(pager);

            assertThrows(IllegalArgumentException.class, () -> table.insert(rows(11)));

            // The duplicate was rejected before any row was written.
            assertEquals(List.of(1, 2, 3, 10, 11, 12, 20, 21, 22, 30, 31, 32),
                    ids(table.selectAll()));
        }
    }
}
