package org.nanodb.internal.table.v2;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.nanodb.internal.condition.Condition;
import org.nanodb.internal.exception.MissingWhereConditionException;
import org.nanodb.internal.pager.v2.api.Pager;
import org.nanodb.internal.primitives.StructType;
import org.nanodb.internal.table.InternalTable;
import org.nanodb.internal.table.v2.node.BTreeNode;
import org.nanodb.internal.table.v2.node.InternalNode;
import org.nanodb.internal.table.v2.primaryKey.Ranges;

public class BPlusTreeTable extends InternalTable {
    private final StructType schema;
    private final Pager pager;
    private final int startingBlockId;
    private final String keyColumn;
    private final InternalNode root;

    public BPlusTreeTable(Pager pager, StructType schema, String key) {
        this(pager, schema, pager.createPage().getId(), key);
    }

    public BPlusTreeTable(Pager pager, StructType schema, int startingBlockId, String key) {
        this.pager = pager;
        this.schema = schema;
        this.startingBlockId = startingBlockId;
        this.keyColumn = key;
        // First node guranteed to be root
        this.root = (InternalNode) BTreeNode.open(this.pager.readPage(startingBlockId), schema, key);
    }

    public static BPlusTreeTable create(Pager pager, StructType schema, int startingBlockId, String key) {
        var rootPage = pager.readPage(startingBlockId);
        var root = new InternalNode(rootPage, schema, key);
        root.initialize();
        return new BPlusTreeTable(pager, schema, startingBlockId, key);
    }


    @Override
    public StructType getSchema() { return schema; }

    @Override
    public int getInitialId() { return startingBlockId; }

    /**
     * Returns a cursor over the leaves that can satisfy {@code ranges}, in
     * ascending key order.
     */
    public BTreeCursor cursor(Ranges ranges) {
        return new BTreeCursor(pager, schema, keyColumn, root, ranges);
    }

    @Override
    public List<Map<String, Object>> select(Condition condition, int limit) throws MissingWhereConditionException {
        // TODO Auto-generated method stub
        throw new UnsupportedOperationException("Unimplemented method 'select'");
    }

    @Override
    public int delete(Condition condition, int limit) throws MissingWhereConditionException {
        // TODO Auto-generated method stub
        throw new UnsupportedOperationException("Unimplemented method 'delete'");
    }

    @Override
    public int update(Condition condition, Function<Map<String, Object>, Map<String, Object>> updateFunction, int limit)
            throws MissingWhereConditionException {
        // TODO Auto-generated method stub
        throw new UnsupportedOperationException("Unimplemented method 'update'");
    }

    @Override
    public void insert(List<Map<String, Object>> values) {
        // TODO Auto-generated method stub
        throw new UnsupportedOperationException("Unimplemented method 'insert'");
    }

    @Override
    public void clear() {
        // TODO Auto-generated method stub
        throw new UnsupportedOperationException("Unimplemented method 'clear'");
    }
    
}
