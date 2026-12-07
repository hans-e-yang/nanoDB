package org.nanodb.internal.table.BPlusTreeTable.primaryKey;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RangesTest {

    private static ExtendedType<Double> n(double value, boolean inclusive) {
        return new ExtendedType.Finite<>(value, inclusive);
    }

    private static Range r(double start, double end) {
        return new Range(n(start, true), n(end, true));
    }

    private static Range r(double start, boolean startInclusive, double end, boolean endInclusive) {
        return new Range(n(start, startInclusive), n(end, endInclusive));
    }

    private static Range upTo(double end, boolean endInclusive) {
        return new Range(ExtendedType.Infinity.NEGATIVE, n(end, endInclusive));
    }

    private static Range from(double start, boolean startInclusive) {
        return new Range(n(start, startInclusive), ExtendedType.Infinity.POSITIVE);
    }

    private static Ranges ranges(Range... ranges) {
        return new Ranges(List.of(ranges));
    }

    /** Asserts the canonical invariant: sorted by start and no mergeable neighbours. */
    private static void assertCanonical(Ranges ranges) {
        List<Range> list = ranges.ranges();
        for (int i = 1; i < list.size(); i++) {
            assertTrue(list.get(i - 1).start().compareTo(list.get(i).start()) < 0,
                    "not sorted at index " + i + ": " + list);
            assertFalse(list.get(i - 1).contiguousWith(list.get(i)),
                    "mergeable neighbours at index " + i + ": " + list);
        }
    }

    private static void assertRanges(Range[] expected, Ranges actual) {
        assertEquals(List.of(expected), actual.ranges());
        assertCanonical(actual);
    }

    // --- construction invariant -------------------------------------------------

    @Test
    void rejectsUnsortedRanges() {
        assertThrows(IllegalArgumentException.class, () -> ranges(r(5, 10), r(1, 4)));
    }

    @Test
    void rejectsMergeableRanges() {
        assertThrows(IllegalArgumentException.class, () -> ranges(r(1, 5), r(5, 10)));
    }

    @Test
    void rejectsEmptyRange() {
        assertThrows(IllegalArgumentException.class, () -> ranges(Range.empty));
    }

    // --- union ------------------------------------------------------------------

    @Test
    void unionMergesOverlap() {
        assertRanges(new Range[]{r(1, 10)},
                ranges(r(1, 5)).union(ranges(r(3, 10))));
    }

    @Test
    void unionKeepsGappedRangesSeparate() {
        // Continuous keys: the gap (4,5) is real, so these stay separate.
        assertRanges(new Range[]{r(1, 4), r(5, 10)},
                ranges(r(1, 4)).union(ranges(r(5, 10))));
    }

    @Test
    void unionKeepsDisjointRangesSeparate() {
        // [1,4] and [6,10] skip 5.
        assertRanges(new Range[]{r(1, 4), r(6, 10)},
                ranges(r(1, 4)).union(ranges(r(6, 10))));
    }

    @Test
    void unionPreservesDisjointPoints() {
        assertRanges(new Range[]{r(5, 5), r(500, 500)},
                ranges(r(5, 5)).union(ranges(r(500, 500))));
    }

    @Test
    void unionDrainsTailWhileStillMerging() {
        // Left list is exhausted first; the tail must still merge into [1,10].
        assertRanges(new Range[]{r(1, 10)},
                ranges(r(1, 10)).union(ranges(r(2, 3))));
    }

    @Test
    void unionInterleavesAndCoalescesTouchingRanges() {
        // [1,4]+[4,6] touch at 4; [7,9]+[9,12] touch at 9.
        assertRanges(new Range[]{r(1, 6), r(7, 12)},
                ranges(r(1, 4), r(7, 9)).union(ranges(r(4, 6), r(9, 12))));
    }

    @Test
    void unionWithUnboundIsUnbound() {
        assertRanges(new Range[]{Range.unbound},
                ranges(Range.unbound).union(ranges(r(1, 10))));
        assertRanges(new Range[]{Range.unbound},
                ranges(r(1, 10)).union(ranges(Range.unbound)));
    }

    @Test
    void unionWithEmptySetIsIdentity() {
        assertRanges(new Range[]{r(1, 10)},
                ranges(r(1, 10)).union(ranges()));
        assertRanges(new Range[]{r(1, 10)},
                ranges().union(ranges(r(1, 10))));
    }

    @Test
    void unionIsCommutative() {
        Ranges a = ranges(r(1, 4), r(8, 9));
        Ranges b = ranges(r(5, 6), r(10, 12));
        assertEquals(a.union(b).ranges(), b.union(a).ranges());
    }

    // --- intersect --------------------------------------------------------------

    @Test
    void intersectReturnsOverlap() {
        assertRanges(new Range[]{r(3, 5)},
                ranges(r(1, 10)).intersect(ranges(r(3, 5))));
    }

    @Test
    void intersectDisjointIsEmpty() {
        assertRanges(new Range[]{},
                ranges(r(1, 4)).intersect(ranges(r(5, 10))));
    }

    @Test
    void intersectMultipleRanges() {
        assertRanges(new Range[]{r(2, 3), r(5, 6)},
                ranges(r(1, 3), r(5, 7)).intersect(ranges(r(2, 6))));
    }

    @Test
    void intersectTouchingPoint() {
        assertRanges(new Range[]{r(5, 5)},
                ranges(r(1, 5)).intersect(ranges(r(5, 10))));
    }

    @Test
    void intersectWithUnboundKeepsOther() {
        assertRanges(new Range[]{r(3, 5)},
                ranges(Range.unbound).intersect(ranges(r(3, 5))));
        assertRanges(new Range[]{r(3, 5)},
                ranges(r(3, 5)).intersect(ranges(Range.unbound)));
    }

    @Test
    void intersectWithEmptySetIsEmpty() {
        assertRanges(new Range[]{}, ranges(r(1, 10)).intersect(ranges()));
        assertRanges(new Range[]{}, ranges().intersect(ranges(r(1, 10))));
    }

    @Test
    void intersectResultIsCanonical() {
        // Both inputs are canonical; the result must stay sorted and mergeable-free.
        Ranges a = ranges(r(1, 5), r(10, 20));
        Ranges b = ranges(r(3, 4), r(6, 15));
        assertRanges(new Range[]{r(3, 4), r(10, 15)}, a.intersect(b));
    }

    @Test
    void intersectIsCommutative() {
        Ranges a = ranges(r(1, 5), r(10, 20));
        Ranges b = ranges(r(3, 4), r(6, 15));
        assertEquals(a.intersect(b).ranges(), b.intersect(a).ranges());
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

        Ranges union = new Ranges(List.of(a)).union(new Ranges(List.of(b)));

        assertRanges(new Range[]{new Range(
                new ExtendedType.Finite<>("apple", true),
                new ExtendedType.Finite<>("zebra", true))}, union);
    }

    // --- not (complement) -------------------------------------------------------

    @Test
    void notOfEmptyIsUnbound() {
        assertRanges(new Range[]{Range.unbound}, ranges().not());
    }

    @Test
    void notOfUnboundIsEmpty() {
        assertRanges(new Range[]{}, ranges(Range.unbound).not());
    }

    @Test
    void notOfPointSplitsAroundThePoint() {
        assertRanges(new Range[]{upTo(5, false), from(5, false)}, ranges(r(5, 5)).not());
    }

    @Test
    void notOfClosedIntervalOpensTheEndpoints() {
        assertRanges(new Range[]{upTo(1, false), from(4, false)}, ranges(r(1, 4)).not());
    }

    @Test
    void notOfHalfOpenIntervalKeepsTheSharedPoint() {
        // [1,4) excludes 4, so its complement includes 4.
        assertRanges(new Range[]{upTo(1, false), from(4, true)}, ranges(r(1, true, 4, false)).not());
    }

    @Test
    void notOfGappedRangesKeepsTheGapsAndOuterEdges() {
        assertRanges(new Range[]{upTo(1, false), r(4, false, 6, false), from(10, false)},
                ranges(r(1, 4), r(6, 10)).not());
    }

    @Test
    void notIsAnInvolution() {
        Ranges original = ranges(r(1, 4), r(6, 10));
        assertRanges(new Range[]{r(1, 4), r(6, 10)}, original.not().not());
    }
}
