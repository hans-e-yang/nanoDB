package org.nanodb.internal.table.HeapTable;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nanodb.internal.condition.ComparisonOperation;
import org.nanodb.internal.condition.Condition;
import org.nanodb.internal.exception.MissingWhereConditionException;
import org.nanodb.internal.pager.v2.api.Pager;
import org.nanodb.internal.primitives.Int32Type;
import org.nanodb.internal.primitives.StructType;
import org.nanodb.internal.primitives.VarCharType;
import org.nanodb.testutil.TestPagers;
import org.nanodb.utils.Pair;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for LinkedListTable that exercise the underlying LinkedListNode logic
 * (getNext(), getRecords(), updateNode(), createNewNode(), clear(), etc.)
 * indirectly via the public table API.
 */
public class HeapTableTest {

    @TempDir
    Path dir;

    private Pager open(String name) throws IOException {
        return TestPagers.open(dir, name);
    }

    /** Table construction allocates pages, so it needs a transaction. */
    private HeapTable newTable(Pager pager, StructType schema) {
        return pager.transaction(tx -> new HeapTable(tx, schema));
    }

    private StructType singleIntSchema() {
        return new StructType(List.of(new Pair<>("v", new Int32Type())));
    }

    /**
     * Row size is 1004 bytes, so a 4096-byte page holds 4 rows; 20+ rows force
     * multiple nodes without needing tiny pages.
     */
    private StructType paddedSchema() {
        return new StructType(List.of(
                new Pair<>("v", new Int32Type()),
                new Pair<>("pad", new VarCharType(1000))));
    }

    private Map<String, Object> row(int v) {
        Map<String, Object> m = new HashMap<>();
        m.put("v", v);
        return m;
    }

    private Map<String, Object> paddedRow(int v) {
        Map<String, Object> m = new HashMap<>();
        m.put("v", v);
        m.put("pad", "x");
        return m;
    }

    @Test
    public void selectThrowsOnNullCondition() throws Exception {
        try (Pager pager = open("select-null.db")) {
            HeapTable table = newTable(pager, singleIntSchema());

            assertThrows(MissingWhereConditionException.class,
                    () -> table.select(null, 10));
        }
    }

    @Test
    public void deleteThrowsOnNullCondition() throws Exception {
        try (Pager pager = open("delete-null.db")) {
            HeapTable table = newTable(pager, singleIntSchema());

            assertThrows(MissingWhereConditionException.class,
                    () -> table.delete(null, 10));
        }
    }

    @Test
    public void updateThrowsOnNullCondition() throws Exception {
        try (Pager pager = open("update-null.db")) {
            HeapTable table = newTable(pager, singleIntSchema());

            assertThrows(MissingWhereConditionException.class,
                    () -> table.update(null, row -> row, 10));
        }
    }

    @Test
    public void selectFromEmptyTable() throws Exception {
        try (Pager pager = open("empty.db")) {
            HeapTable table = newTable(pager, singleIntSchema());

            List<Map<String, Object>> results = table.select(Condition.TRUE, 100);

            assertEquals(0, results.size());
        }
    }

    @Test
    public void selectSingleRow() throws Exception {
        try (Pager pager = open("single.db")) {
            HeapTable table = newTable(pager, singleIntSchema());
            table.insert(List.of(row(42)));

            List<Map<String, Object>> results = table.select(Condition.TRUE, 100);

            assertEquals(1, results.size());
        }
    }

    @Test
    public void insertCreatesSecondNodeAndTraversalUsesGetNext() throws Exception {
        try (Pager pager = open("multi-insert.db")) {
            HeapTable table = newTable(pager, paddedSchema());

            List<Map<String, Object>> values = new ArrayList<>();
            for (int i = 0; i < 100; i++) {
                values.add(paddedRow(i));
            }

            table.insert(values);

            List<Map<String, Object>> selected =
                    table.select(Condition.TRUE, Integer.MAX_VALUE);

            assertEquals(100, selected.size());
            for (int i = 0; i < 100; i++) {
                assertEquals(i, selected.get(i).get("v"));
            }
        }
    }

    @Test
    public void clearDeletesAllNodes() throws Exception {
        try (Pager pager = open("clear.db")) {
            HeapTable table = newTable(pager, paddedSchema());

            List<Map<String, Object>> values = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                values.add(paddedRow(i));
            }
            table.insert(values);

            table.clear();

            assertEquals(0, table.select(Condition.TRUE, 100).size());

            table.insert(List.of(paddedRow(7)));
            List<Map<String, Object>> afterClear = table.select(Condition.TRUE, 100);
            assertEquals(1, afterClear.size());
            assertEquals(7, afterClear.get(0).get("v"));
        }
    }

    @Test
    public void deleteAcrossMultipleNodesUsesUpdateNodeAndGetNext() throws Exception {
        try (Pager pager = open("multi-delete.db")) {
            HeapTable table = newTable(pager, paddedSchema());

            List<Map<String, Object>> values = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                values.add(paddedRow(i));
            }
            table.insert(values);

            Condition vLessThanTen = new Condition.Comparison("v", ComparisonOperation.LESS_THAN, 10);

            int deleted = table.delete(vLessThanTen, Integer.MAX_VALUE);
            assertEquals(10, deleted);

            List<Map<String, Object>> remaining =
                    table.select(Condition.TRUE, Integer.MAX_VALUE);
            assertEquals(10, remaining.size());
            for (Map<String, Object> r : remaining) {
                int v = (Integer) r.get("v");
                assertTrue(v >= 10, "Only v >= 10 should remain");
            }
        }
    }

    @Test
    public void updateAcrossMultipleNodesUsesUpdateNodeAndGetNext() throws Exception {
        try (Pager pager = open("multi-update.db")) {
            HeapTable table = newTable(pager, paddedSchema());

            List<Map<String, Object>> values = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                values.add(paddedRow(i));
            }
            table.insert(values);

            int updated = table.update(Condition.TRUE, row -> {
                int v = (Integer) row.get("v");
                row.put("v", v + 1000);
                return row;
            }, Integer.MAX_VALUE);

            assertEquals(20, updated);

            List<Map<String, Object>> rows =
                    table.select(Condition.TRUE, Integer.MAX_VALUE);
            assertEquals(20, rows.size());
            for (int i = 0; i < 20; i++) {
                assertEquals(i + 1000, rows.get(i).get("v"));
            }
        }
    }
}
