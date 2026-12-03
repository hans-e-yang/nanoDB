package org.nanodb.integration;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.nanodb.internal.db.Database;
import org.nanodb.internal.pager.v2.api.Pager;
import org.nanodb.internal.primitives.*;
import org.nanodb.internal.table.BPlusTreeTable.BPlusTreeTable;
import org.nanodb.internal.table.HeapTable.HeapTable;
import org.nanodb.testutil.TestPagers;
import org.nanodb.utils.Pair;

import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration tests for database operations
 * Tests multi-table operations and schema management
 */
@DisplayName("Database Layer Integration Tests")
public class DatabaseIntegrationTest {
    
    @TempDir
    Path tempDir;
    
    private Pager pager;
    private Database db;
    
    @BeforeEach
    void setUp() throws Exception {
        pager = TestPagers.open(tempDir, "db_integration.db");
        db = new Database(pager);
    }
    
    @AfterEach
    void tearDown() throws Exception {
        if (pager != null) {
            pager.close();
        }
    }
    
    @Test
    @DisplayName("Multiple tables coexist and operate independently")
    void testMultipleTableOperations() throws Exception {
        // Create users table
        List<Pair<String, DataType<?>>> userFields = Arrays.asList(
            new Pair<>("id", new Int32Type()),
            new Pair<>("username", new VarCharType(30))
        );
        db.createTable("users", new StructType(userFields));
        
        // Create orders table
        List<Pair<String, DataType<?>>> orderFields = Arrays.asList(
            new Pair<>("order_id", new Int32Type()),
            new Pair<>("user_id", new Int32Type()),
            new Pair<>("amount", new Int32Type())
        );
        db.createTable("orders", new StructType(orderFields));
        
        // Insert into users
        Map<String, Object> user1 = new HashMap<>();
        user1.put("id", 1);
        user1.put("username", "alice");
        db.getTable("users").insert(List.of(user1));
        
        // Insert into orders
        Map<String, Object> order1 = new HashMap<>();
        order1.put("order_id", 100);
        order1.put("user_id", 1);
        order1.put("amount", 50);
        db.getTable("orders").insert(List.of(order1));
        
        // Verify independence
        assertEquals(1, db.getTable("users").selectAll().size());
        assertEquals(1, db.getTable("orders").selectAll().size());
    }
    
    @Test
    @DisplayName("Database persists metadata and tables across restarts")
    void testDatabasePersistence() throws Exception {
        // Create table and insert data
        List<Pair<String, DataType<?>>> fields = Arrays.asList(
            new Pair<>("id", new Int32Type()),
            new Pair<>("data", new VarCharType(20))
        );
        db.createTable("persistent", new StructType(fields));
        
        Map<String, Object> row = new HashMap<>();
        row.put("id", 42);
        row.put("data", "test_data");
        db.getTable("persistent").insert(List.of(row));
        
        // Close and reopen
        pager.close();
        
        pager = TestPagers.open(tempDir, "db_integration.db");
        db = new Database(pager);
        
        // Verify table and data exist
        assertTrue(db.tableExists("persistent"));
        assertEquals(1, db.getTable("persistent").selectAll().size());
        assertEquals(42, db.getTable("persistent").selectAll().get(0).get("id"));
    }
    
    @Test
    @DisplayName("Complex schema with nested types works end-to-end")
    void testComplexSchemaOperations() throws Exception {
        // Create schema with array type
        List<Pair<String, DataType<?>>> fields = Arrays.asList(
            new Pair<>("id", new Int32Type()),
            new Pair<>("tags", new ArrayType<>(new VarCharType(10), 3))
        );
        db.createTable("complex", new StructType(fields));
        
        Map<String, Object> row = new HashMap<>();
        row.put("id", 1);
        row.put("tags", Arrays.asList("java", "db", "test"));
        
        db.getTable("complex").insert(List.of(row));
        
        List<Map<String, Object>> results = db.getTable("complex").selectAll();
        assertEquals(1, results.size());
        
        @SuppressWarnings("unchecked")
        List<String> retrievedTags = (List<String>) results.get(0).get("tags");
        assertEquals(3, retrievedTags.size());
        assertEquals("java", retrievedTags.get(0));
    }

    @Test
    @DisplayName("Kind selects heap vs B+tree and survives reopen")
    void testTableKindSelection() throws Exception {
        StructType schema = new StructType(Arrays.asList(
                new Pair<>("id", new Int32Type()),
                new Pair<>("name", new VarCharType(30))));

        assertTrue(db.createTable("heap_table", schema));
        assertTrue(db.createTable("btree_table", schema, "id"));

        assertTrue(db.getTable("heap_table") instanceof HeapTable);
        assertTrue(db.getTable("btree_table") instanceof BPlusTreeTable);

        // Both accept inserts; the heap has no key, the B+tree keys on id.
        Map<String, Object> heapRow = new HashMap<>();
        heapRow.put("id", 1);
        heapRow.put("name", "heap");
        db.getTable("heap_table").insert(List.of(heapRow));

        Map<String, Object> btreeRow = new HashMap<>();
        btreeRow.put("id", 2);
        btreeRow.put("name", "btree");
        db.getTable("btree_table").insert(List.of(btreeRow));

        pager.sync();
        pager.close();

        pager = TestPagers.open(tempDir, "db_integration.db");
        db = new Database(pager);

        assertTrue(db.getTable("heap_table") instanceof HeapTable);
        assertTrue(db.getTable("btree_table") instanceof BPlusTreeTable);
        assertEquals(1, db.getTable("heap_table").selectAll().size());
        assertEquals(1, db.getTable("btree_table").selectAll().size());
    }
}