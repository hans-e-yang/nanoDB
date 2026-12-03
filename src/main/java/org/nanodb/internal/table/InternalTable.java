package org.nanodb.internal.table;

import org.nanodb.internal.primitives.StructType;
import org.nanodb.utils.Table;

import java.util.Map;
import java.util.Optional;

public abstract class InternalTable extends Table<Map<String, Object>> {
    public abstract StructType getSchema();
    public abstract int getInitialId();

    /** The B+tree key column, or empty for a heap table. */
    public Optional<String> getKeyColumn() {
        return Optional.empty();
    }
}
