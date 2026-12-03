package org.nanodb.internal.table.BPlusTreeTable.node;

import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import org.nanodb.internal.condition.Condition;
import org.nanodb.internal.condition.ConditionEvaluator;
import org.nanodb.internal.exception.NanoDBException;
import org.nanodb.internal.pager.v2.api.Pager;
import org.nanodb.internal.table.BPlusTreeTable.primaryKey.Range;

/**
 * Iterates the {@code count + 1} children together with the key span each
 * one covers: {@code child[0] < sep[0] <= child[1] < sep[1] <= ...}.
 */
public class LeafNodeCursor implements Iterator<Map<String, Object>> {
    private int index = 0;
    private final LeafNode node;
    private final Pager pager;
    private final Range span;

    public LeafNodeCursor(LeafNode node, Pager pager, Range span) {
        this.node = node;
        this.pager = pager;
        this.span = span;
    }

    /** True when {@code key} falls inside the leaf's key span. */
    public boolean contains(Comparable key) {
        return span == null || span.contains(key);
    }

    @Override
    public boolean hasNext() {
        return index < node.count();
    }

    @Override
    public Map<String, Object> next() {
        if (!hasNext()) {return null;}
        return node.rowAt(index++);
    }

    public Map<String, Object> next(Condition condition) {
        Map<String, Object> nextObj;
        while ((nextObj = next()) != null) {
            if (ConditionEvaluator.evaluate(condition, nextObj)) {
                return nextObj;
            }
        }
        return null;
    }

    /**
     * Advances to the next row matching {@code condition}, rewrites it with
     * {@code updateFunction}, and returns the updated row.
     *
     * <p>The condition is evaluated against the row before the update. The key
     * is part of the stored row, so an update may not move it; changing a key
     * would need a delete and reinsert.</p>
     *
     * @return the updated row, or {@code null} once no matching row remains
     * @throws IllegalArgumentException when the update changes the key
     */
    public Map<String, Object> nextUpdate(Condition condition,
            Function<Map<String, Object>, Map<String, Object>> updateFunction) {
        Map<String, Object> row = next(condition);
        if (row == null) {
            return null;
        }

        int slot = index - 1;
        Map<String, Object> updated = updateFunction.apply(row);
        if (!Objects.equals(node.keyAt(slot), updated.get(node.keyColumn))) {
            throw new IllegalArgumentException("Update cannot change the key; remove and reinsert instead");
        }

        node.writeRow(slot, updated);
        return updated;
    }

    /**
     * Advances to the next row matching {@code condition}, removes it, and
     * returns the removed row.
     *
     * <p>The condition is evaluated against the stored row before removal.
     * Later rows shift down one slot, so the cursor steps back one position to
     * re-read the slot the following row moved into.</p>
     *
     * <p><b>WIP:</b> emptying a leaf leaves it in the tree; see
     * {@link LeafNode#removeRow(int)}.</p>
     *
     * @return the removed row, or {@code null} once no matching row remains
     */
    public Map<String, Object> nextDelete(Condition condition) {
        Map<String, Object> row = next(condition);
        if (row == null) {
            return null;
        }

        int slot = index - 1;
        node.removeRow(slot);
        // The row after `slot` moved into it; re-read that slot next time.
        index = slot;
        return row;
    }

    /**
     * Moves the cursor to the first row whose key is greater than or equal to
     * {@code key}, or to the end when every row is smaller.
     *
     * <p>Equal keys are rejected, so the tree stays unique. The seek only moves
     * forward from the current {@code index}, so start from a fresh cursor (or
     * reset it) when re-seeking.</p>
     *
     * @throws IllegalArgumentException when a row with {@code key} is already
     *         present
     */
    public boolean seek(Comparable key) {
        while (index < node.count()
                && BTreeNode.compareKeys(node.keyAt(index), key) < 0) {
            index++;
        }
        if (index < node.count()
                && BTreeNode.compareKeys(node.keyAt(index), key) == 0) {
            throw new IllegalArgumentException("Duplicate key: " + key);
        }
        return index < node.count();
    }

    /**
     * Inserts {@code row} at the cursor's current position, then steps past it.
     *
     * <p>No key comparison happens here: the caller is responsible for placing
     * the cursor where the row belongs. If the leaf is full, a new right leaf
     * is allocated and the leaf copies its upper half into it; the resulting
     * separator and page id come back as a {@link BTreeNode.Split}.</p>
     *
     * @return the split, or {@code null} when the leaf still had room
     */
    public BTreeNode.Split insert(Map<String, Object> row) {
        LeafNode right = null;
        if (node.count() >= node.capacity()) {
            throw new NanoDBException("Child Node cannot be full!");
        }

        var newCount = node.insert(index, row);
        index++;
        if (newCount >= node.capacity()) {
            right = new LeafNode(pager.createPage(), node.rowType, node.keyColumn);
            BTreeNode.Split split = node.split(right);
            return split;
        }

        return null;
    }
}