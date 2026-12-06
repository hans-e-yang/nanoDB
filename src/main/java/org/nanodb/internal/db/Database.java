package org.nanodb.internal.db;

import org.nanodb.internal.exception.MissingWhereConditionException;
import org.nanodb.internal.exception.NanoDBException;
import org.nanodb.internal.pager.v2.api.Pager;
import org.nanodb.DbSettings;
import org.nanodb.internal.condition.ComparisonOperation;
import org.nanodb.internal.condition.Condition;
import org.nanodb.internal.primitives.*;
import org.nanodb.internal.table.InternalTable;
import org.nanodb.utils.serializer.DataTypeSerializer;
import org.nanodb.utils.Pair;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;

public class Database extends Db {
    private final Map<String, InternalTable> tables = new HashMap<>();
    private final InternalTable metadata;

    public static final int MAXIMUM_TABLE_NAME_LENGTH = 64;
    public static final int MAXIMUM_TABLE_DEFINITION_LENGTH = 1024;

    private static final String NAME_FIELD = "n";
    private static final String PTR_FIELD = "p";
    private static final String DEFINITION_FIELD = "d";
    private static final String KIND_FIELD = "t";

    private static final StructType tableDefinitionType;
    static {
        List<Pair<String, DataType<?>>> fields = new ArrayList<>(List.of(
                new Pair<>(NAME_FIELD, new VarCharType(MAXIMUM_TABLE_NAME_LENGTH)),
                new Pair<>(PTR_FIELD, new Int32Type()),
                new Pair<>(DEFINITION_FIELD, new BytesType(MAXIMUM_TABLE_DEFINITION_LENGTH)),
                new Pair<>(KIND_FIELD, new Int32Type())
        ));
        tableDefinitionType = new StructType(fields);
    }

    public Database(Pager pager) {
        this(pager, DbSettings.DEFAULT_SETTINGS);
    }
    public Database(Pager pager, DbSettings settings) {
        super(new TableFactory(pager));
        this.metadata = this.tableFactory.getOrCreateInitial(tableDefinitionType, NAME_FIELD);
        loadTables();
    }

    /** Rebuilds the in-memory table map from the committed catalog rows. */
    private void loadTables() {
        List<Map<String, Object>> rows;
        try {
            rows = this.metadata.selectAll();
        } catch (MissingWhereConditionException e) {
            throw new NanoDBException("Failed to load tables", e);
        }

        tables.clear();
        for (Map<String, Object> table : rows) {
            String tableName = (String) table.get(NAME_FIELD);
            Integer tableBlockId = (Integer) table.get(PTR_FIELD);
            StructType tableSchema = (StructType) DataTypeSerializer.getInstance().serialize((byte[]) table.get(DEFINITION_FIELD));
            if (this.tables.containsKey(tableName)) {
                throw new TableFileCorruptedException("Duplicate table names exist!");
            }

            var kindCode = (Integer) table.get(KIND_FIELD);
            TableKind kind = TableKind.from(kindCode);
            this.tables.put(tableName,
                    this.tableFactory.get(tableBlockId, new TableDefinition(tableSchema, kind)));
        }
    }

    @Override
    public <T> T transaction(Function<Pager, T> work) {
        try {
            return super.transaction(work);
        } catch (RuntimeException | Error e) {
            loadTables();
            throw e;
        }
    }

    @Override
    public void runTransaction(Consumer<Pager> work) {
        try {
            super.runTransaction(work);
        } catch (RuntimeException | Error e) {
            loadTables();
            throw e;
        }
    }

    @Override
    public boolean createTable(String tableName, StructType schema, String keyColumn) {
        if (tables.containsKey(tableName)) return false;

        TableKind kind = keyColumn == null ? TableKind.HEAP : TableKind.BTREE;
        TableDefinition definition = new TableDefinition(schema, kind);

        // Allocating the table and recording it in the catalog must be one
        // atomic unit: never leave a table whose metadata write failed.
        return transaction(tx -> {
            InternalTable newTable = this.tableFactory.createNew(definition, keyColumn);

            // The key itself lives in the B+tree header; the catalog only records
            // which implementation the table uses.
            Map<String, Object> tableDefinition = new HashMap<>(Map.of(
                NAME_FIELD, tableName,
                PTR_FIELD, newTable.getInitialId(),
                DEFINITION_FIELD, DataTypeSerializer.getInstance().deserialize(schema),
                KIND_FIELD, kind.code()
            ));
            metadata.insert(tableDefinition);

            // Also add to memory
            tables.put(tableName, newTable);
            return true;
        });
    }

    @Override
    public boolean dropTable(String tableName) {
        if (!tables.containsKey(tableName)) return false;

        // Clearing the data and removing the catalog row must commit together.
        return transaction(tx -> {
            // clear table
            InternalTable table = this.tables.get(tableName);
            table.clear();

            // remove from metadata where name equal tablename
            try {
                metadata.delete(new Condition.Comparison(NAME_FIELD, ComparisonOperation.EQUAL, tableName));
            } catch (MissingWhereConditionException e) {
                throw new NanoDBException("Failed to delete table metadata", e);
            }

            // remove from memory too
            this.tables.remove(tableName);

            return true;
        });
    }

    @Override
    public InternalTable getTable(String tableName) {
        return this.tables.get(tableName);
    }

    @Override
    public List<String> getAllTables() {
        return this.tables.keySet().stream().toList();
    }

    @Override
    public StructType getTableSchema(String tableName) {
        InternalTable table = this.tables.get(tableName);
        if (table != null) return table.getSchema();
        else return null;
    }
}
