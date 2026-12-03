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
 */
public sealed interface Condition {
    /** Matches every row. */
    Condition TRUE = new Boolean(true);

    /** Matches no row. */
    Condition FALSE = new Boolean(false);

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
