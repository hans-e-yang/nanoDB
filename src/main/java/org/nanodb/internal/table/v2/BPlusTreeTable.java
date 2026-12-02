package org.nanodb.internal.table.v2;

import java.lang.reflect.Array;
import java.util.ArrayList;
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
import org.nanodb.internal.table.v2.node.LeafNodeCursor;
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
     * Returns a cursor over the leaves that can satisfy {@code condition}, in
     * ascending key order, based on the indexes.
     */
    public BTreeCursor cursor(Condition condition) {
        return new BTreeCursor(pager, schema, keyColumn, root, Ranges.fromCondition(condition, keyColumn));
    }

    @Override
    public List<Map<String, Object>> select(Condition condition, int limit) throws MissingWhereConditionException {
        if (condition == null) {
            throw new MissingWhereConditionException("Where condition cannot be null");
        }
        List<Map<String, Object>> results = new ArrayList<>();
        if (limit <= 0) {
            return results;
        }

        var leaves = cursor(condition);
        while (leaves.hasNext() && results.size() < limit) {
            var leaf = leaves.next();

            while (results.size() < limit) {
                var entry = leaf.next(condition);
                if (entry == null) break;

                results.add(entry);
            }
        }

        return results;
    }

    /**
     * Deletes rows matching {@code condition}, up to {@code limit}.
     *
     * <p>Rows are removed in place: each later row in the leaf shifts down one
     * slot. The leaf cursor owns the shift and the count update; this method
     * only drives the traversal and the limit.</p>
     *
     * <p><b>WIP — empty leaves are not reclaimed.</b> Deleting every row in a
     * leaf leaves the leaf in the tree. There is no merge, rebalance, or
     * unlink yet, so it stays in the sibling chain and its separator still
     * routes scans to it; it just yields no rows. Reclaiming empty leaves is
     * future work.</p>
     *
     * @see LeafNodeCursor#nextDelete(Condition)
     */
    @Override
    public int delete(Condition condition, int limit) throws MissingWhereConditionException {
        if (condition == null) {
            throw new MissingWhereConditionException("Where condition cannot be null");
        }
        if (limit <= 0) {
            return 0;
        }

        int deleted = 0;
        var leaves = cursor(condition);
        while (leaves.hasNext() && deleted < limit) {
            var leaf = leaves.next();

            while (deleted < limit) {
                var row = leaf.nextDelete(condition);
                if (row == null) break;

                deleted++;
            }
        }
        return deleted;
    }

    /** 
     * Updates rows inside the B+Tree using index traversal if key is defined within the condition. 
     * Currently, it will write the entire row back instead of byte diffs. Implementation may be fixed in {@link LeafNode#writeRow(int, Map)}
     * 
     * @see org.nanodb.internal.table.v2.node.LeafNode#writeRow(int, Map)
     * @see org.nanodb.utils.Table#update(org.nanodb.internal.condition.Condition, java.util.function.Function, int)
     */
    @Override
    public int update(Condition condition, Function<Map<String, Object>, Map<String, Object>> updateFunction, int limit)
            throws MissingWhereConditionException {
        if (condition == null) {
            throw new MissingWhereConditionException("Where condition cannot be null");
        }
        if (limit <= 0) {
            return 0;
        }

        int updated = 0;
        var leaves = cursor(condition);
        while (leaves.hasNext() && updated < limit) {
            var leaf = leaves.next();

            while (updated < limit) {
                var row = leaf.nextUpdate(condition, updateFunction);
                if (row == null) break;

                updated++;
            }
        }
        return updated;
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
