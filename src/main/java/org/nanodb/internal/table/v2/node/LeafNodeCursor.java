package org.nanodb.internal.table.v2.node;

import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import org.nanodb.internal.condition.Condition;
import org.nanodb.internal.condition.ConditionEvaluator;

/**
 * Iterates the {@code count + 1} children together with the key span each
 * one covers: {@code child[0] < sep[0] <= child[1] < sep[1] <= ...}.
 */
public class LeafNodeCursor implements Iterator<Map<String, Object>> {
    private int index = 0;
    private final LeafNode node;

    public LeafNodeCursor(LeafNode node) {
        this.node = node;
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
}