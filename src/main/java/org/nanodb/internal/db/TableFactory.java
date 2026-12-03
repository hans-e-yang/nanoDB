package org.nanodb.internal.db;

import org.nanodb.internal.pager.v2.api.Pager;
import org.nanodb.internal.primitives.StructType;
import org.nanodb.internal.table.InternalTable;
import org.nanodb.internal.table.BPlusTreeTable.BPlusTreeHeader;
import org.nanodb.internal.table.BPlusTreeTable.BPlusTreeTable;

public class TableFactory {
    protected Pager pager;

    public TableFactory(Pager pager) {
        this.pager = pager;
    }

    public InternalTable createNew(StructType rowType, String keyColumn) {
        return BPlusTreeTable.create(pager, rowType, keyColumn);
    }

    public InternalTable get(int chunkId, StructType rowType) {
        return new BPlusTreeTable(pager, rowType, chunkId);
    }

    /**
     * Opens the table fixed at the pager's initial page, creating it there on
     * a fresh database.
     */
    public InternalTable getOrCreateInitial(StructType rowType, String keyColumn) {
        int initial = pager.getInitialPageId();
        var header = new BPlusTreeHeader(pager.readPage(initial));

        return header.isInitialized()
                ? get(initial, rowType)
                : BPlusTreeTable.createAt(pager, rowType, keyColumn, initial);
    }
}
