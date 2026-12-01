package org.nanodb.internal.condition;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Tests {@link Condition}: comparisons, dotted paths and list access. */
public class ConditionEvaluatorTest {

    private Map<String, Object> row;

    @BeforeEach
    public void setUp() {
        row = new HashMap<>();
        row.put("id", 1);
        row.put("name", "Alice");
        row.put("age", 30);
        row.put("score", 85.5);

        Map<String, Object> address = new HashMap<>();
        address.put("city", "New York");
        address.put("zip", 10001);
        row.put("address", address);

        List<String> tags = new ArrayList<>(List.of("developer", "admin"));
        row.put("tags", tags);

        List<Object> mixed = new ArrayList<>(List.of(100, "test"));
        row.put("mixed", mixed);
    }

    private boolean eval(String column, ComparisonOperation op, Object value) {
        return ConditionEvaluator.evaluate(new Condition.Comparison(column, op, value), row);
    }

    @Test
    public void equal() {
        assertTrue(eval("id", ComparisonOperation.EQUAL, 1));
        assertFalse(eval("id", ComparisonOperation.EQUAL, 2));
    }

    @Test
    public void notEqual() {
        assertTrue(eval("name", ComparisonOperation.NOT_EQUALS, "Bob"));
        assertFalse(eval("name", ComparisonOperation.NOT_EQUALS, "Alice"));
    }

    @Test
    public void greaterThan() {
        assertTrue(eval("age", ComparisonOperation.GREATER_THAN, 20));
        assertFalse(eval("age", ComparisonOperation.GREATER_THAN, 30));
    }

    @Test
    public void lessThan() {
        assertTrue(eval("score", ComparisonOperation.LESS_THAN, 90.0));
        assertFalse(eval("score", ComparisonOperation.LESS_THAN, 80.0));
    }

    @Test
    public void greaterEquals() {
        assertTrue(eval("age", ComparisonOperation.GREATER_EQUALS, 30));
        assertFalse(eval("age", ComparisonOperation.GREATER_EQUALS, 31));
    }

    @Test
    public void lessEquals() {
        assertTrue(eval("age", ComparisonOperation.LESS_EQUALS, 30));
        assertFalse(eval("age", ComparisonOperation.LESS_EQUALS, 29));
    }

    @Test
    public void like() {
        assertTrue(eval("name", ComparisonOperation.LIKE, "Ali"));
        assertFalse(eval("name", ComparisonOperation.LIKE, "Bob"));
    }

    @Test
    public void dottedPath() {
        assertTrue(eval("address.city", ComparisonOperation.EQUAL, "New York"));
        assertTrue(eval("address.zip", ComparisonOperation.EQUAL, 10001));
    }

    @Test
    public void listIndex() {
        assertTrue(eval("tags.0", ComparisonOperation.EQUAL, "developer"));
        assertTrue(eval("tags.1", ComparisonOperation.EQUAL, "admin"));
    }

    @Test
    public void mixedListAccess() {
        assertTrue(eval("mixed.0", ComparisonOperation.EQUAL, 100));
        assertTrue(eval("mixed.1", ComparisonOperation.EQUAL, "test"));
    }

    @Test
    public void unknownColumnThrows() {
        assertThrows(InvalidColumnNameException.class,
                () -> eval("nonexistent", ComparisonOperation.EQUAL, 1));
    }

    @Test
    public void unknownNestedColumnThrows() {
        assertThrows(InvalidColumnNameException.class,
                () -> eval("address.nonexistent", ComparisonOperation.EQUAL, 1));
    }

    @Test
    public void outOfBoundsIndexThrows() {
        assertThrows(InvalidColumnNameException.class,
                () -> eval("tags.5", ComparisonOperation.EQUAL, "developer"));
    }

    @Test
    public void nonNumericIndexThrows() {
        assertThrows(InvalidColumnNameException.class,
                () -> eval("tags.abc", ComparisonOperation.EQUAL, "developer"));
    }

    @Test
    public void booleanConstants() {
        assertTrue(ConditionEvaluator.evaluate(Condition.TRUE, row));
        assertFalse(ConditionEvaluator.evaluate(Condition.FALSE, row));
    }

    @Test
    public void nestedTree() {
        // (age >= 18 AND name = 'Alice') OR id = 99
        Condition condition = new Condition.Or(
                new Condition.And(
                        new Condition.Comparison("age", ComparisonOperation.GREATER_EQUALS, 18),
                        new Condition.Comparison("name", ComparisonOperation.EQUAL, "Alice")),
                new Condition.Comparison("id", ComparisonOperation.EQUAL, 99));

        assertTrue(ConditionEvaluator.evaluate(condition, row));
        assertFalse(ConditionEvaluator.evaluate(condition, Map.of("age", 10, "name", "Bob", "id", 1)));
    }
}
