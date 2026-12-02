package org.nanodb.internal.table.v2;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nanodb.internal.pager.v2.api.Pager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.nanodb.internal.table.v2.BTreeTestSupport.KEY_ID;
import static org.nanodb.internal.table.v2.BTreeTestSupport.ids;
import static org.nanodb.internal.table.v2.BTreeTestSupport.openPager;
import static org.nanodb.internal.table.v2.BTreeTestSupport.row;
import static org.nanodb.internal.table.v2.BTreeTestSupport.rowType;
import static org.nanodb.internal.table.v2.BTreeTestSupport.sampleTable;

/**
 * Tests {@link BPlusTreeTable#insert}: the table bootstraps an empty root,
 * appends the batch through the leaf cursor, and stops at the first split.
 */
class BPlusTreeTableInsertTest {

    @Test
    void insertIntoEmptyTableCreatesTheFirstLeaf(@TempDir Path dir) throws Exception {
        try (Pager pager = openPager(dir, "empty.ndb")) {
            int rootId = pager.createPage().getId();
            BPlusTreeTable table = BPlusTreeTable.create(pager, rowType(), rootId, KEY_ID);

            table.insert(List.of(row(1), row(2), row(3)));

            assertEquals(List.of(1, 2, 3), ids(table.selectAll()));
        }
    }

    @Test
    void insertAppendsTheBatchToTheLastLeaf(@TempDir Path dir) throws Exception {
        try (Pager pager = openPager(dir, "append.ndb")) {
            BPlusTreeTable table = sampleTable(pager);

            table.insert(List.of(row(40), row(41), row(42)));

            assertEquals(List.of(1, 2, 3, 10, 11, 12, 20, 21, 22, 30, 31, 32, 40, 41, 42),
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
    void insertStopsWhenTheLastLeafSplits(@TempDir Path dir) throws Exception {
        try (Pager pager = openPager(dir, "split.ndb")) {
            int rootId = pager.createPage().getId();
            BPlusTreeTable table = BPlusTreeTable.create(pager, rowType(), rootId, KEY_ID);

            List<Map<String, Object>> values = new ArrayList<>();
            for (int i = 1; i <= 341; i++) {
                values.add(row(i));
            }

            table.insert(values);

            // Capacity is 340 rows. The 340th insert splits the leaf, and the
            // new right half is not linked yet, so only 1..170 stay reachable.
            List<Map<String, Object>> rows = table.selectAll();
            assertEquals(170, rows.size());
            assertEquals(1, rows.get(0).get(KEY_ID));
            assertEquals(170, rows.get(169).get(KEY_ID));
        }
    }
}
