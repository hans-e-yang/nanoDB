package org.nanodb.internal.db;

import org.nanodb.internal.primitives.StructType;

/**
 * The persisted description of a table. The B+tree key lives in the table's
 * header, so it is not part of the definition; only the kind decides which
 * implementation to open.
 */
public record TableDefinition(StructType schema, TableKind kind) {
    public boolean isBTree() {
        return kind == TableKind.BTREE;
    }
}
