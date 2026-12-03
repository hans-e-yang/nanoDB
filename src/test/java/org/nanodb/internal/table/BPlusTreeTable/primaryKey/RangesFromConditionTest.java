package org.nanodb.internal.table.BPlusTreeTable.primaryKey;

import org.junit.jupiter.api.Test;
import org.nanodb.internal.condition.ComparisonOperation;
import org.nanodb.internal.condition.Condition;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RangesFromConditionTest {

    private static final String KEY = "id";

    private static ExtendedType<Double> n(double value, boolean inclusive) {
        return new ExtendedType.Finite<>(value, inclusive);
    }

    private static Range range(double start, boolean startInclusive, double end, boolean endInclusive) {
        return new Range(n(start, startInclusive), n(end, endInclusive));
    }

    private static Range point(double value) {
        return range(value, true, value, true);
    }

    private static Range upTo(double end, boolean endInclusive) {
        return new Range(ExtendedType.Infinity.NEGATIVE, n(end, endInclusive));
    }

    private static Range from(double start, boolean startInclusive) {
        return new Range(n(start, startInclusive), ExtendedType.Infinity.POSITIVE);
    }

    private static Condition.Comparison cmp(String column, ComparisonOperation op, Object value) {
        return new Condition.Comparison(column, op, value);
    }

    private static void assertRanges(Range[] expected, Condition condition) {
        assertEquals(List.of(expected), Ranges.fromCondition(condition, KEY).ranges());
    }

    // --- single comparisons -----------------------------------------------------

    @Test
    void equalNarrowsToPoint() {
        assertRanges(new Range[]{point(5)}, cmp(KEY, ComparisonOperation.EQUAL, 5.0));
    }

    @Test
    void notEqualSplitsAroundThePoint() {
        assertRanges(new Range[]{upTo(5, false), from(5, false)},
                cmp(KEY, ComparisonOperation.NOT_EQUALS, 5.0));
    }

    @Test
    void lessThanIsOpenAbove() {
        assertRanges(new Range[]{upTo(10, false)}, cmp(KEY, ComparisonOperation.LESS_THAN, 10.0));
    }

    @Test
    void lessEqualsIsClosedAbove() {
        assertRanges(new Range[]{upTo(10, true)}, cmp(KEY, ComparisonOperation.LESS_EQUALS, 10.0));
    }

    @Test
    void greaterThanIsOpenBelow() {
        assertRanges(new Range[]{from(3, false)}, cmp(KEY, ComparisonOperation.GREATER_THAN, 3.0));
    }

    @Test
    void greaterEqualsIsClosedBelow() {
        assertRanges(new Range[]{from(3, true)}, cmp(KEY, ComparisonOperation.GREATER_EQUALS, 3.0));
    }

    @Test
    void likeCannotConstrainTheKey() {
        assertRanges(new Range[]{Range.unbound}, cmp(KEY, ComparisonOperation.LIKE, "a"));
    }

    @Test
    void comparisonOnAnotherColumnIsUnbound() {
        assertRanges(new Range[]{Range.unbound}, cmp("name", ComparisonOperation.EQUAL, "x"));
    }

    // --- boolean structure ------------------------------------------------------

    @Test
    void andIntersects() {
        Condition condition = new Condition.And(
                cmp(KEY, ComparisonOperation.GREATER_EQUALS, 3.0),
                cmp(KEY, ComparisonOperation.LESS_THAN, 10.0));
        assertRanges(new Range[]{range(3, true, 10, false)}, condition);
    }

    @Test
    void orUnions() {
        Condition condition = new Condition.Or(
                cmp(KEY, ComparisonOperation.EQUAL, 5.0),
                cmp(KEY, ComparisonOperation.EQUAL, 7.0));
        assertRanges(new Range[]{point(5), point(7)}, condition);
    }

    @Test
    void trueIsUnbound() {
        assertRanges(new Range[]{Range.unbound}, Condition.TRUE);
    }

    @Test
    void falseIsEmpty() {
        assertRanges(new Range[]{}, Condition.FALSE);
    }

    // --- not --------------------------------------------------------------------

    @Test
    void notEqualIsTheComplement() {
        Condition condition = new Condition.Not(cmp(KEY, ComparisonOperation.EQUAL, 5.0));
        assertRanges(new Range[]{upTo(5, false), from(5, false)}, condition);
    }

    @Test
    void notLessThanBecomesGreaterEquals() {
        Condition condition = new Condition.Not(cmp(KEY, ComparisonOperation.LESS_THAN, 10.0));
        assertRanges(new Range[]{from(10, true)}, condition);
    }

    @Test
    void notOfKeyOnlyAndFlipsTheInterval() {
        Condition condition = new Condition.Not(new Condition.And(
                cmp(KEY, ComparisonOperation.GREATER_EQUALS, 3.0),
                cmp(KEY, ComparisonOperation.LESS_THAN, 10.0)));
        assertRanges(new Range[]{upTo(3, false), from(10, true)}, condition);
    }

    @Test
    void notOfNonKeyComparisonStaysUnbound() {
        Condition condition = new Condition.Not(cmp("name", ComparisonOperation.EQUAL, "x"));
        assertRanges(new Range[]{Range.unbound}, condition);
    }

    @Test
    void notOfKeyLikeStaysUnbound() {
        // LIKE is not range-representable, so it is not safe to complement.
        Condition condition = new Condition.Not(cmp(KEY, ComparisonOperation.LIKE, "a"));
        assertRanges(new Range[]{Range.unbound}, condition);
    }

    // --- mixed key / non-key columns -------------------------------------------

    @Test
    void andIgnoresNonKeyConstraints() {
        Condition condition = new Condition.And(
                cmp(KEY, ComparisonOperation.LESS_THAN, 10.0),
                cmp("name", ComparisonOperation.EQUAL, "x"));
        assertRanges(new Range[]{upTo(10, false)}, condition);
    }

    @Test
    void orWithNonKeyConstraintIsUnbound() {
        Condition condition = new Condition.Or(
                cmp(KEY, ComparisonOperation.LESS_THAN, 10.0),
                cmp("name", ComparisonOperation.EQUAL, "x"));
        assertRanges(new Range[]{Range.unbound}, condition);
    }
}
