package org.nanodb.internal.condition;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Truth table and structure tests for {@link Condition.Or}.
 * Evaluation is delegated to {@link Condition}.
 */
public class OrConditionTest {

    private static final Map<String, Object> ROW = Map.of("id", 5, "name", "Alice", "age", 30);

    private static Condition.Comparison cmp(String column, ComparisonOperation op, Object value) {
        return new Condition.Comparison(column, op, value);
    }

    private static boolean eval(Condition condition) {
        return ConditionEvaluator.evaluate(condition, ROW);
    }

    @Test
    public void bothTrueIsTrue() {
        assertTrue(eval(new Condition.Or(
                cmp("id", ComparisonOperation.EQUAL, 5),
                cmp("name", ComparisonOperation.EQUAL, "Alice"))));
    }

    @Test
    public void leftTrueRightFalseIsTrue() {
        assertTrue(eval(new Condition.Or(
                cmp("id", ComparisonOperation.EQUAL, 5),
                cmp("name", ComparisonOperation.EQUAL, "Bob"))));
    }

    @Test
    public void leftFalseRightTrueIsTrue() {
        assertTrue(eval(new Condition.Or(
                cmp("id", ComparisonOperation.EQUAL, 4),
                cmp("name", ComparisonOperation.EQUAL, "Alice"))));
    }

    @Test
    public void bothFalseIsFalse() {
        assertFalse(eval(new Condition.Or(
                cmp("id", ComparisonOperation.EQUAL, 4),
                cmp("name", ComparisonOperation.EQUAL, "Bob"))));
    }

    @Test
    public void shortCircuitsOnLeftTrue() {
        // The right side would throw on an unknown column, so reaching it fails.
        assertTrue(eval(new Condition.Or(
                Condition.TRUE,
                cmp("missing", ComparisonOperation.EQUAL, 1))));
    }

    @Test
    public void exposesChildren() {
        Condition.Or or = new Condition.Or(Condition.TRUE, Condition.FALSE);
        assertSame(Condition.TRUE, or.left());
        assertSame(Condition.FALSE, or.right());
    }
}
