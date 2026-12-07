package org.nanodb.internal.table.BPlusTreeTable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import org.nanodb.internal.condition.Condition;
import org.nanodb.internal.exception.MissingWhereConditionException;
import org.nanodb.internal.exception.NanoDBException;
import org.nanodb.internal.pager.v2.api.Pager;
import org.nanodb.internal.primitives.StructType;
import org.nanodb.internal.table.InternalTable;
import org.nanodb.internal.table.BPlusTreeTable.node.BTreeNode;
import org.nanodb.internal.table.BPlusTreeTable.node.InternalNode;
import org.nanodb.internal.table.BPlusTreeTable.node.LeafNode;
import org.nanodb.internal.table.BPlusTreeTable.node.LeafNodeCursor;
import org.nanodb.internal.table.BPlusTreeTable.primaryKey.Ranges;

public class BPlusTreeTable extends InternalTable {
    private final StructType schema;
    private final int startingBlockId;
    private final BPlusTreeHeader header;
    private final String keyColumn;


    public BPlusTreeTable(Pager pager, StructType schema, int startingBlockId) {
        super(pager);
        this.schema = schema;
        this.startingBlockId = startingBlockId;
        this.header = new BPlusTreeHeader(pager.readPage(startingBlockId));
        this.keyColumn = header.readKeyColumn();
    }

    /**
     * Resolves the root from the header on every operation. The header page is
     * reverted by a rollback, so this always sees the committed root instead
     * of a stale cached node.
     */
    private InternalNode root() {
        var rootId = header.readRootId();
        return (InternalNode) BTreeNode.open(pager.readPage(rootId), schema, keyColumn);
    }

    /**
     * Creates a new B+Tree Table
     * @param pager
     * @param schema
     * @param key
     * @return
     */
    public static BPlusTreeTable create(Pager pager, StructType schema, String key) {
        // The caller owns the transaction: the header and root page must commit
        // or roll back together with whatever else the caller is creating.
        return createAt(pager, schema, key, pager.createPage().getId());
    }

    /**
     * Creates a B+tree whose header is fixed at {@code headerPageId}. The
     * database uses this for its metadata table, which lives at the pager's
     * initial page.
     */
    public static BPlusTreeTable createAt(Pager pager, StructType schema, String key, int headerPageId) {
        // Must run inside a transaction; see create().
        var header = new BPlusTreeHeader(pager.readPage(headerPageId));
        var rootPage = pager.createPage();

        header.writeRootId(rootPage.getId());
        header.writeKeyColumn(key);

        var root = new InternalNode(rootPage, schema, key);
        root.initialize();
        return new BPlusTreeTable(pager, schema, headerPageId);
    }



    @Override
    public StructType getSchema() { return schema; }

    @Override
    public int getInitialId() { return startingBlockId; }

    @Override
    public Optional<String> getKeyColumn() { return Optional.of(keyColumn); }

    /**
     * Returns a cursor over the leaves that can satisfy {@code condition}, in
     * ascending key order, based on the indexes.
     */
    public BTreeCursor cursor(Condition condition) {
        return new BTreeCursor(pager, schema, keyColumn, root(), Ranges.fromCondition(condition, keyColumn));
    }

    /**
     * Returns a cursor over the leaves that can satisfy ranges, in
     * ascending key order, based on the indexes.
     */
    public BTreeCursor cursor(Ranges ranges) {
        return new BTreeCursor(pager, schema, keyColumn, root(), ranges);
    }


    @Override
    protected List<Map<String, Object>> selectInternal(Condition condition, int limit) throws MissingWhereConditionException {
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
     * unlink yet, so it stays in the tree and its separator still
     * routes scans to it; it just yields no rows. Reclaiming empty leaves is
     * future work.</p>
     *
     * @see LeafNodeCursor#nextDelete(Condition)
     */
    @Override
    protected int deleteInternal(Condition condition, int limit) throws MissingWhereConditionException {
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
     * @see org.nanodb.internal.table.BPlusTreeTable.node.LeafNode#writeRow(int, Map)
     * @see org.nanodb.utils.Table#update(org.nanodb.internal.condition.Condition, java.util.function.Function, int)
     */
    @Override
    protected int updateInternal(Condition condition, Function<Map<String, Object>, Map<String, Object>> updateFunction, int limit)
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

    /**
     * Inserts {@code values} in key order.
     *
     * <p>The batch is sorted first, then each row descends to its leaf by key.
     * A full leaf splits, and the separator travels up the path; a full
     * internal node splits in turn, promoting its median. A root split keeps
     * the root at {@link #startingBlockId} by copying the old root to a new
     * page and reinitializing the root page above it.</p>
     *
     * @throws IllegalArgumentException when a key is already present
     */
    @Override
    protected void insertInternal(List<Map<String, Object>> values) {
        if (values.isEmpty()) {
            return;
        }

        ensureRootHasLeaf();

        List<Map<String, Object>> sorted = new ArrayList<>(values);
        sorted.sort((a, b) -> BTreeNode.compareKeys(a.get(keyColumn), b.get(keyColumn)));

        BTreeCursor leaves = cursor(Condition.TRUE);
        LeafNodeCursor leaf = null;

        for (Map<String, Object> row : sorted) {
            var key = (Comparable) row.get(keyColumn);
            var point = Ranges.point(key);

            if (leaf == null) {
                leaf = leaves.next(point);
            }

            // Advance only while the key is outside this leaf's span. A key in
            // the span may still be past its rows; that is the append case,
            // not a reason to move on.
            while (!leaf.contains(key)) {
                if (!leaves.hasNext(point)) {
                    throw new NanoDBException("No leaf spans key " + key);
                }
                leaf = leaves.next(point);
            }

            leaf.seek(key); // rejects duplicates
            var split = leaf.insert(row);

            if (split != null) {
                var newRoot = leaves.split(split);

                if (newRoot != null) {
                    header.writeRootId(newRoot.pageId());
                }

                // The split consumed the cursor's path; re-seek for the next row.
                leaves = cursor(Condition.TRUE);
                leaf = null;
            }
        }
    }


    // Removes all nodes aside from the root 
    @Override
    protected void clearInternal() {
        var root = root();
        if (root.childCount() > 0) {
            for (int i = 0; i < root.childCount(); i++) {
                freeSubtree(root.child(i));
            }
        }
        root.initialize();
    }

    // Ensures that the root node contains a leaf, since later operations rely on it
    private void ensureRootHasLeaf() {
        var root = root();
        if (root.childCount() == 0) {
            LeafNode first = new LeafNode(pager.createPage(), schema, keyColumn);
            first.initialize();
            root.setFirstChild(first.pageId());
        }
    }

    // DFS deletion of all nodes 
    private void freeSubtree(int pageId) {
        BTreeNode node = BTreeNode.open(pager.readPage(pageId), schema, keyColumn);
        if (node instanceof InternalNode internal) {
            for (int i = 0; i < internal.childCount(); i++) {
                freeSubtree(internal.child(i));
            }
        }
        pager.deletePage(pageId);
    }

}
