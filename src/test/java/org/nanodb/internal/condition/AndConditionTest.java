package org.nanodb.internal.condition;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Truth table and structure tests for {@link Condition.And}.
 * Evaluation is delegated to {@link Condition}, so these tests assert
 * behaviour rather than visitor dispatch.
 */
public class AndConditionTest {

    private static final Map<String, Object> ROW = Map.of("id", 5, "name", "Alice", "age", 30);

    private static Condition.Comparison cmp(String column, ComparisonOperation op, Object value) {
        return new Condition.Comparison(column, op, value);
    }

    private static boolean eval(Condition condition) {
        return ConditionEvaluator.evaluate(condition, ROW);
    }

    @Test
    public void bothTrueIsTrue() {
        assertTrue(eval(new Condition.And(
                cmp("id", ComparisonOperation.EQUAL, 5),
                cmp("name", ComparisonOperation.EQUAL, "Alice"))));
    }

    @Test
    public void leftTrueRightFalseIsFalse() {
        assertFalse(eval(new Condition.And(
                cmp("id", ComparisonOperation.EQUAL, 5),
                cmp("name", ComparisonOperation.EQUAL, "Bob"))));
    }

    @Test
    public void leftFalseRightTrueIsFalse() {
        assertFalse(eval(new Condition.And(
                cmp("id", ComparisonOperation.EQUAL, 4),
                cmp("name", ComparisonOperation.EQUAL, "Alice"))));
    }

    @Test
    public void bothFalseIsFalse() {
        assertFalse(eval(new Condition.And(
                cmp("id", ComparisonOperation.EQUAL, 4),
                cmp("name", ComparisonOperation.EQUAL, "Bob"))));
    }

    @Test
    public void shortCircuitsOnLeftFalse() {
        // The right side would throw on an unknown column, so reaching it fails.
        assertFalse(eval(new Condition.And(
                Condition.FALSE,
                cmp("missing", ComparisonOperation.EQUAL, 1))));
    }

    @Test
    public void exposesChildren() {
        Condition.And and = new Condition.And(Condition.TRUE, Condition.FALSE);
        assertSame(Condition.TRUE, and.left());
        assertSame(Condition.FALSE, and.right());
    }
}
