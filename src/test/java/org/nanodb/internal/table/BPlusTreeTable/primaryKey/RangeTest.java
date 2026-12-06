package org.nanodb.internal.table.BPlusTreeTable.primaryKey;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RangeTest {

    private static ExtendedType<Double> n(double value, boolean inclusive) {
        return new ExtendedType.Finite<>(value, inclusive);
    }

    private static Range r(double start, boolean startInclusive, double end, boolean endInclusive) {
        return new Range(n(start, startInclusive), n(end, endInclusive));
    }

    private static Range point(double value) {
        return r(value, true, value, true);
    }

    // --- contiguousWith: overlap -------------------------------------------------

    @Test
    void overlapIsContiguous() {
        assertTrue(r(1, true, 10, true).contiguousWith(r(3, true, 5, true)));
        assertTrue(r(3, true, 5, true).contiguousWith(r(1, true, 10, true)));
        assertTrue(r(1, true, 10, true).contiguousWith(r(10, true, 20, true)));
    }

    @Test
    void reversedDisjointRangesAreNotContiguous() {
        assertFalse(r(5, true, 10, true).contiguousWith(r(1, true, 4, true)));
        assertFalse(r(1, true, 4, true).contiguousWith(r(5, true, 10, true)));
    }

    @Test
    void reversedTouchingRangesAreContiguous() {
        assertTrue(r(4, true, 10, true).contiguousWith(r(1, true, 4, true)));
        assertTrue(r(4, false, 10, true).contiguousWith(r(1, true, 4, true)));
    }

    // --- contiguousWith: touching (same value) -----------------------------------

    @Test
    void touchingMergesWhenEitherSideIncludesThePoint() {
        assertTrue(r(1, true, 4, true).contiguousWith(r(4, true, 10, true)));
        assertTrue(r(1, true, 4, false).contiguousWith(r(4, true, 10, true)));
        assertTrue(r(1, true, 4, true).contiguousWith(r(4, false, 10, true)));
    }

    @Test
    void touchingDoesNotMergeWhenBothSidesExcludeThePoint() {
        assertFalse(r(1, true, 4, false).contiguousWith(r(4, false, 10, true)));
    }

    // --- contiguousWith: gapped ranges ------------------------------------------

    @Test
    void gappedRangesAreNotContiguous() {
        // Continuous keys: there is a real gap between 4 and 5.
        assertFalse(r(1, true, 4, true).contiguousWith(r(5, true, 10, true)));
        assertFalse(r(1, true, 4, true).contiguousWith(r(6, true, 10, true)));
        assertFalse(r(1, true, 4, false).contiguousWith(r(5, true, 10, true)));
        assertFalse(r(1, true, 4, true).contiguousWith(r(5, false, 10, true)));
    }

    @Test
    void unboundIsContiguousWithEverything() {
        assertTrue(Range.unbound.contiguousWith(r(1, true, 10, true)));
        assertTrue(r(1, true, 10, true).contiguousWith(Range.unbound));
    }

    // --- union (hull of contiguous ranges) --------------------------------------

    @Test
    void unionTakesOuterBounds() {
        assertEquals(r(1, true, 10, true), r(1, true, 4, true).union(r(4, true, 10, true)));
        assertEquals(r(1, true, 10, true), r(1, true, 10, true).union(r(3, true, 5, true)));
        assertEquals(r(1, true, 10, true), r(3, true, 5, true).union(r(1, true, 10, true)));
    }

    @Test
    void unionRelaxesInclusiveWhenTouching() {
        assertEquals(r(1, true, 10, true), r(1, true, 4, false).union(r(4, true, 10, true)));
        assertEquals(r(1, true, 10, true), r(1, true, 4, true).union(r(4, false, 10, true)));
    }

    @Test
    void unionWithUnboundIsUnbound() {
        assertEquals(Range.unbound, r(1, true, 10, true).union(Range.unbound));
        assertEquals(Range.unbound, Range.unbound.union(r(1, true, 10, true)));
    }

    // --- intersect --------------------------------------------------------------

    @Test
    void intersectReturnsSharedPortion() {
        assertEquals(r(3, true, 5, true), r(1, true, 10, true).intersect(r(3, true, 5, true)));
        assertEquals(r(3, true, 5, true), r(3, true, 5, true).intersect(r(1, true, 10, true)));
    }

    @Test
    void intersectDisjointIsEmpty() {
        // Continuous keys: [1,4] and [5,10] do not overlap.
        assertEquals(Range.empty, r(1, true, 4, true).intersect(r(5, true, 10, true)));
        assertEquals(Range.empty, r(5, true, 10, true).intersect(r(1, true, 4, true)));
    }

    @Test
    void intersectTouchingPoint() {
        assertEquals(point(5), r(1, true, 5, true).intersect(r(5, true, 10, true)));
        assertEquals(point(5), r(5, true, 10, true).intersect(r(1, true, 5, true)));
    }

    @Test
    void intersectExcludingTheSharedPointIsEmpty() {
        assertEquals(Range.empty, r(1, true, 5, false).intersect(r(5, true, 10, true)));
        assertEquals(Range.empty, r(1, true, 5, true).intersect(r(5, false, 10, true)));
        assertEquals(Range.empty, r(1, true, 5, false).intersect(r(5, false, 10, true)));
    }

    @Test
    void intersectWithUnboundKeepsTheOtherRange() {
        assertEquals(r(3, true, 5, true), Range.unbound.intersect(r(3, true, 5, true)));
        assertEquals(r(3, true, 5, true), r(3, true, 5, true).intersect(Range.unbound));
    }

    @Test
    void intersectWithEmptyIsEmpty() {
        assertEquals(Range.empty, Range.empty.intersect(r(1, true, 10, true)));
        assertEquals(Range.empty, r(1, true, 10, true).intersect(Range.empty));
    }

    // --- non-numeric keys --------------------------------------------------------

    @Test
    void worksWithStringKeys() {
        Range a = new Range(
                new ExtendedType.Finite<>("apple", true),
                new ExtendedType.Finite<>("mango", true));
        Range b = new Range(
                new ExtendedType.Finite<>("mango", true),
                new ExtendedType.Finite<>("zebra", true));
        Range c = new Range(
                new ExtendedType.Finite<>("banana", true),
                new ExtendedType.Finite<>("cherry", true));

        assertTrue(a.contiguousWith(b));
        assertEquals(new Range(
                new ExtendedType.Finite<>("apple", true),
                new ExtendedType.Finite<>("zebra", true)), a.union(b));
        assertEquals(c, a.intersect(c));
    }
}
