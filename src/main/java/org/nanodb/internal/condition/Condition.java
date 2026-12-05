package org.nanodb.internal.condition;

/**
 * A boolean expression over a single row, modelled as a closed tree of nodes.
 *
 * <p>The hierarchy is sealed and every node is a nested record, so the whole
 * condition model is this one file. Behaviour lives outside the nodes:
 * {@link ConditionEvaluator} answers "does this row match?", and other passes
 * (such as key-range extraction for the B+tree) can consume the same tree
 * without touching it.</p>
 *
 * <p>Node reference forms: {@code Condition.And}, {@code Condition.Or},
 * {@code Condition.Not}, {@code Condition.Comparison},
 * {@code Condition.Boolean}.</p>
 *
 * <p>Most callers should build trees with the static factories instead of the
 * records directly, for example:</p>
 *
 * <pre>{@code
 * Condition.and(Condition.eq("name", "Alice"), Condition.gte("age", 18))
 * }</pre>
 */
public sealed interface Condition {
    /** Matches every row. */
    Condition TRUE = new Boolean(true);

    /** Matches no row. */
    Condition FALSE = new Boolean(false);

    // =======================
    // Comparison factories
    // =======================

    /** Compares {@code column} with {@code value} using {@code op}. */
    static Condition comparison(String column, ComparisonOperation op, Object value) {
        return new Comparison(column, op, value);
    }

    /** Matches rows where {@code column = value}. */
    static Condition eq(String column, Object value) {
        return comparison(column, ComparisonOperation.EQUAL, value);
    }

    /** Matches rows where {@code column <> value}. */
    static Condition neq(String column, Object value) {
        return comparison(column, ComparisonOperation.NOT_EQUALS, value);
    }

    /** Matches rows where {@code column > value}. */
    static Condition gt(String column, Object value) {
        return comparison(column, ComparisonOperation.GREATER_THAN, value);
    }

    /** Matches rows where {@code column >= value}. */
    static Condition gte(String column, Object value) {
        return comparison(column, ComparisonOperation.GREATER_EQUALS, value);
    }

    /** Matches rows where {@code column < value}. */
    static Condition lt(String column, Object value) {
        return comparison(column, ComparisonOperation.LESS_THAN, value);
    }

    /** Matches rows where {@code column <= value}. */
    static Condition lte(String column, Object value) {
        return comparison(column, ComparisonOperation.LESS_EQUALS, value);
    }

    /** Matches rows where {@code column} contains {@code value}. */
    static Condition like(String column, Object value) {
        return comparison(column, ComparisonOperation.LIKE, value);
    }

    // =======================
    // Logical factories
    // =======================

    /** Logical negation of {@code condition}. */
    static Condition not(Condition condition) {
        return new Not(condition);
    }

    /** Short-circuiting {@code left AND right}. */
    static Condition and(Condition left, Condition right) {
        return new And(left, right);
    }

    /**
     * Left-folded AND over {@code conditions}.
     *
     * <p>An empty list matches every row ({@link #TRUE}); a single condition is
     * returned unchanged.</p>
     */
    static Condition and(Condition... conditions) {
        if (conditions.length == 0) {
            return TRUE;
        }

        Condition result = conditions[0];
        for (int i = 1; i < conditions.length; i++) {
            result = new And(result, conditions[i]);
        }
        return result;
    }

    /** Short-circuiting {@code left OR right}. */
    static Condition or(Condition left, Condition right) {
        return new Or(left, right);
    }

    /**
     * Left-folded OR over {@code conditions}.
     *
     * <p>An empty list matches no row ({@link #FALSE}); a single condition is
     * returned unchanged.</p>
     */
    static Condition or(Condition... conditions) {
        if (conditions.length == 0) {
            return FALSE;
        }

        Condition result = conditions[0];
        for (int i = 1; i < conditions.length; i++) {
            result = new Or(result, conditions[i]);
        }
        return result;
    }

    // =======================
    // Nodes
    // =======================

    /** Short-circuiting logical AND. */
    record And(Condition left, Condition right) implements Condition {}

    /** Short-circuiting logical OR. */
    record Or(Condition left, Condition right) implements Condition {}

    /** Compares a (possibly dotted or indexed) column path against a literal. */
    record Comparison(String column, ComparisonOperation op, Object value) implements Condition {}

    /** Constant condition, used for {@link #TRUE} and {@link #FALSE}. */
    record Boolean(boolean value) implements Condition {}

    /** Logical negation. */
    record Not(Condition condition) implements Condition {}
}
