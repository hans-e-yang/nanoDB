package org.nanodb.internal.condition;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Value-semantics tests for {@link Condition.Comparison}. */
public class ComparisonConditionTest {

    @Test
    public void exposesItsComponents() {
        Condition.Comparison condition = new Condition.Comparison("age", ComparisonOperation.GREATER_THAN, 18);

        assertEquals("age", condition.column());
        assertEquals(ComparisonOperation.GREATER_THAN, condition.op());
        assertEquals(18, condition.value());
    }

    @Test
    public void supportsAllOperators() {
        for (ComparisonOperation op : ComparisonOperation.values()) {
            Condition.Comparison condition = new Condition.Comparison("c", op, "v");
            assertEquals(op, condition.op());
        }
    }

    @Test
    public void equalityIsByValue() {
        assertEquals(
                new Condition.Comparison("id", ComparisonOperation.EQUAL, 5),
                new Condition.Comparison("id", ComparisonOperation.EQUAL, 5));
        assertNotEquals(
                new Condition.Comparison("id", ComparisonOperation.EQUAL, 5),
                new Condition.Comparison("id", ComparisonOperation.EQUAL, 6));
    }
}
