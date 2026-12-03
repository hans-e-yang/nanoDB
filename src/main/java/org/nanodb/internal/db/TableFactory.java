package org.nanodb.internal.db;

import java.util.Optional;

import org.nanodb.internal.exception.NanoDBException;
import org.nanodb.internal.pager.v2.api.Pager;
import org.nanodb.internal.primitives.StructType;
import org.nanodb.internal.table.BPlusTreeTable.BPlusTreeHeader;
import org.nanodb.internal.table.BPlusTreeTable.BPlusTreeTable;
import org.nanodb.internal.table.HeapTable.HeapTable;
import org.nanodb.internal.table.InternalTable;

public class TableFactory {
    protected Pager pager;

    public TableFactory(Pager pager) {
        this.pager = pager;
    }

    /**
     * Creates a new table. {@code keyColumn} is only needed to initialize a
     * B+tree; the definition itself stores the kind, and the key lives in the
     * B+tree header afterwards.
     */
    public InternalTable createNew(TableDefinition def, String keyColumn) {
        if (def.kind().equals(TableKind.BTREE) && keyColumn == null) {
            throw new NanoDBException("B+Tree Tables must have a primary key column");
        }
        return switch (def.kind()) {
            case HEAP -> new HeapTable(pager, def.schema());
            case BTREE -> BPlusTreeTable.create(pager, def.schema(), keyColumn);
        };
    }

    public InternalTable get(int pageId, TableDefinition def) {
        return switch (def.kind()) {
            case HEAP -> new HeapTable(pager, pageId, def.schema());
            case BTREE -> new BPlusTreeTable(pager, def.schema(), pageId);
        };
    }

    /**
     * Opens the table fixed at the pager's initial page, creating it there on
     * a fresh database. The metadata table is a B+tree keyed by table name.
     */
    public InternalTable getOrCreateInitial(StructType schema, String keyColumn) {
        int initial = pager.getInitialPageId();
        var header = new BPlusTreeHeader(pager.readPage(initial));

        return header.isInitialized()
                ? get(initial, new TableDefinition(schema, TableKind.BTREE))
                : BPlusTreeTable.createAt(pager, schema, keyColumn, initial);
    }
}
