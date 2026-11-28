package org.nanodb.internal.tableFactory;

import org.nanodb.internal.pager.v1.Pager;
import org.nanodb.internal.primitives.StructType;
import org.nanodb.internal.table.InternalTable;
import org.nanodb.utils.Table;

public abstract class TableFactory {
    protected Pager pager;
    public TableFactory(Pager pager) {
        this.pager = pager;
    }

    public abstract InternalTable createNew(StructType rowType);
    public abstract InternalTable get(int chunkId, StructType rowType);
    public InternalTable getInitial(StructType rowType) {
        return get(pager.getInitialPageId(), rowType);
    }
}
