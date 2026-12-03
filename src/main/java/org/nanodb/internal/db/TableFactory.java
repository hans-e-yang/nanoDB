package org.nanodb.internal.db;

import java.util.List;

import org.nanodb.internal.pager.v2.api.Pager;
import org.nanodb.internal.primitives.DataType;
import org.nanodb.internal.primitives.Int32Type;
import org.nanodb.internal.primitives.StructType;
import org.nanodb.internal.table.InternalTable;
import org.nanodb.internal.table.v2.BPlusTreeTable;
import org.nanodb.utils.Pair;

public class TableFactory {
    private static final String DEFAULT_ID_NAME = "rowId";
    protected Pager pager;
    public TableFactory(Pager pager) {
        this.pager = pager;
    }

    public InternalTable createNew(StructType rowType) {
        // Create a new Struct with rowId as the key column
        var fields = List.copyOf(rowType.getFields());
        fields.addFirst(new Pair<String, DataType<?>>(DEFAULT_ID_NAME, Int32Type.instance));
        var newRow = new StructType(fields);

        return BPlusTreeTable.create(pager, newRow, DEFAULT_ID_NAME);
    };
    public InternalTable createNew(StructType rowType, String keyColumn) {
        if (keyColumn == null) {return createNew(rowType);}
        return BPlusTreeTable.create(pager, rowType, keyColumn);
    }
    public InternalTable get(int chunkId, StructType rowType) {
        return new BPlusTreeTable(pager, rowType, chunkId);
    }

    // For db metadata
    public InternalTable getInitial(StructType rowType) {
        return get(pager.getInitialPageId(), rowType);
    }
}
