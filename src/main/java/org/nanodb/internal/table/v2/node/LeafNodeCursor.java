package org.nanodb.internal.table.v2.node;

import java.util.Iterator;
import java.util.Map;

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
}