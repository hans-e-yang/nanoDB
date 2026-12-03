package org.nanodb.internal.tableFactory;

import org.nanodb.internal.pager.v1.Pager;
import org.nanodb.internal.primitives.StructType;
import org.nanodb.internal.table.InternalTable;
import org.nanodb.internal.table.v1.LinkedListTable;
import org.nanodb.utils.Table;

public class LinkedListTableFactory extends TableFactory{
    public LinkedListTableFactory(Pager pager) {
        super(pager);
    }

    public InternalTable createNew(StructType rowType) {
        return new LinkedListTable(this.pager, rowType);
    }
    public InternalTable get(int chunkId, StructType rowType) {
        return new LinkedListTable(this.pager, chunkId, rowType);
    }
}
