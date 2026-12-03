package org.nanodb.internal.condition;

import java.util.List;
import java.util.Map;

/**
 * Evaluates a {@link Condition} against a single row.
 *
 * <p>This is the "value" pass: it answers whether the row satisfies the
 * condition. Other passes over the same sealed tree (for example key-range
 * extraction for the B+tree) live separately, so the condition nodes stay
 * pure data.</p>
 *
 * <p>Because {@link Condition} is sealed, the {@code switch} is exhaustive:
 * adding a node type without handling it here is a compile error.</p>
 */
public final class ConditionEvaluator {

    private ConditionEvaluator() {
    }

    /**
     * Returns whether {@code row} satisfies {@code condition}.
     *
     * @throws InvalidColumnNameException when a column path does not resolve
     */
    public static boolean evaluate(Condition condition, Map<String, Object> row) {
        return switch (condition) {
            case Condition.Boolean constant -> constant.value();
            case Condition.Comparison comparison -> compare(comparison, row);
            case Condition.And and -> evaluate(and.left(), row) && evaluate(and.right(), row);
            case Condition.Or or -> evaluate(or.left(), row) || evaluate(or.right(), row);
            case Condition.Not not -> !evaluate(not.condition(), row);
        };
    }

    private static boolean compare(Condition.Comparison condition, Map<String, Object> row) {
        Object actual = valueAt(condition.column(), row);
        Object expected = condition.value();

        return switch (condition.op()) {
            case LIKE -> actual.toString().contains(expected.toString());
            case EQUAL -> compareValues(actual, expected) == 0;
            case NOT_EQUALS -> compareValues(actual, expected) != 0;
            case LESS_THAN -> compareValues(actual, expected) < 0;
            case LESS_EQUALS -> compareValues(actual, expected) <= 0;
            case GREATER_THAN -> compareValues(actual, expected) > 0;
            case GREATER_EQUALS -> compareValues(actual, expected) >= 0;
        };
    }

    /** Resolves a dotted path such as {@code address.city} or {@code tags.0}. */
    private static Object valueAt(String path, Map<String, Object> row) {
        Object current = row;

        for (String field : path.split("\\.")) {
            if (current instanceof Map<?, ?> map) {
                current = map.get(field);
                if (current == null) {
                    throw new InvalidColumnNameException("Column not found: " + field);
                }
            } else if (current instanceof List<?> list) {
                try {
                    current = list.get(Integer.parseInt(field));
                } catch (NumberFormatException e) {
                    throw new InvalidColumnNameException("Invalid index: " + field);
                } catch (IndexOutOfBoundsException e) {
                    throw new InvalidColumnNameException("Index out of bounds: " + field);
                }
            } else {
                throw new InvalidColumnNameException("Invalid path: " + path);
            }
        }

        return current;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static int compareValues(Object a, Object b) {
        if (a instanceof Comparable && b instanceof Comparable) {
            return ((Comparable) a).compareTo(b);
        }
        throw new IllegalArgumentException("Cannot compare values: " + a + " and " + b);
    }
}
