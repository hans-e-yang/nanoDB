package org.nanodb.orm;

import org.nanodb.DbSettings;
import org.nanodb.internal.db.Database;
import org.nanodb.internal.db.Db;
import org.nanodb.internal.exception.NanoDBException;
import org.nanodb.internal.pager.v2.api.Pager;
import org.nanodb.internal.pager.v2.io.PageIO;
import org.nanodb.internal.primitives.StructType;
import org.nanodb.internal.primitives.visitor.DataTypeComparer;
import org.nanodb.orm.annotations.Ignore;
import org.nanodb.orm.internal.ClassToDataType;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;

public class NanoDb implements AutoCloseable {

    // Default settings of this DB
    private static final int CHUNK_SIZE = 4096; // 4Kib chunks

    private Pager pager;
    private Db db;

    public NanoDb(String filename) throws IOException, IllegalAccessException {
        this(filename, DbSettings.DEFAULT_SETTINGS);
    }

    // reflection here
    public NanoDb(String filename, DbSettings settings) throws IOException, IllegalAccessException {
        // pager etcetc here.
        pager = new PageIO(filename, CHUNK_SIZE, settings);
        try {
            db = new Database(pager, settings);

            // If db not initialized, initialize db?
            Class<? extends NanoDb> dbClass = this.getClass();

            // Check if file is initialized?
            Set<String> tableNames = new HashSet<>();

            // Auto Migrations ====
            // Create any tables that doesn't exist in file or is different from the tables we have
            for (Field field : dbClass.getDeclaredFields()) {
                // Ignore any fields annotated by @NanoDbIgnore
                if (field.isAnnotationPresent(Ignore.class)) continue;
                // Ignore any fields that isn't type Table
                if (!field.getType().equals(Table.class)) continue;

                // add into tablenames list
                String tableName = field.getName();
                tableNames.add(tableName);


                // Delete existing table, but schema is different from our schema
                ParameterizedType type = (ParameterizedType) field.getGenericType();
                Class<?> tableType = (Class<?>)type.getActualTypeArguments()[0];
                if (!BaseModel.class.isAssignableFrom(tableType)) throw new UnsupportedOperationException("Table type must inherit from BaseModel");
                StructType dataType = ClassToDataType.getDataType((Class<? extends BaseModel>)tableType);
                var keyColumn = ClassToDataType.getPrimaryKey((Class<? extends BaseModel>)tableType);

                // Drop the table if the schema or the primary key column changed.
                if (db.tableExists(tableName)) {
                    boolean schemaChanged = !DataTypeComparer.compare(dataType, db.getTableSchema(tableName));
                    boolean keyChanged = !db.getPrimaryKey(tableName).equals(keyColumn);
                    if (schemaChanged || keyChanged) db.dropTable(tableName);
                }

                if (!db.tableExists(tableName)) db.createTable(tableName, dataType, keyColumn.orElse(null));

                // Get the tables, and push to the Table<T> wrappers, to check the individual fields
                field.setAccessible(true);
                field.set(this, new Table<>(db.getTable(tableName), tableType));
            }

            // DROP ALL TABLE THAT DOESN'T EXIST IN CLASS
            // Delete any table that doesn't exist in class
            for (String tableName : db.getAllTables()) {
                if (!tableNames.contains(tableName)) db.dropTable(tableName);
            }
            // Migrations ====
        } catch (Exception e) {
            // Close the pager to release file handles if an exception occurs during setup
            try {
                pager.close();
            } catch (NanoDBException ignored) {
                // Suppress any exception during cleanup
            }
            throw e;
        }
    }

    /**
     * Runs {@code work} in a transaction and returns its result. Use this to
     * group several table operations into one atomic unit; nested calls join
     * the outermost transaction.
     */
    public <T> T transaction(Function<Pager, T> work) {
        return pager.transaction(work);
    }

    /** Transaction variant for work that does not produce a value. */
    public void runTransaction(Consumer<Pager> work) {
        pager.runTransaction(work);
    }

    /**
     * Closes this database and releases any associated resources.
     * This method should be called when the database is no longer needed.
     * @throws IOException if an I/O error occurs
     */
    @Override
    public void close() throws IOException {
        if (pager != null) {
            pager.close();
        }
    }

    // Wrap DB!!!
}
