package org.nanodb.internal.table.BPlusTreeTable.primaryKey;

/**
 * A single (possibly unbounded) interval {@code [start, end]} over keys.
 *
 * <p>The bounds are {@link ExtendedType}{@code <?>} so a range can hold any
 * comparable key type; construction is where the concrete key type is fixed,
 * and comparisons only happen between bounds of the same domain.</p>
 */
public record Range(ExtendedType<?> start, ExtendedType<?> end) {
    /** The empty range, containing no keys. */
    public static final Range empty = new Range(null, null);
    /** The range containing every key. */
    public static final Range unbound = new Range(
            ExtendedType.Infinity.NEGATIVE, ExtendedType.Infinity.POSITIVE);

    public static Range point(Comparable value) {
        return new Range(ExtendedType.finite(value, true), ExtendedType.finite(value, true));
    }

    public boolean isEmpty() {
        return start == null && end == null;
    }

    /** True when {@code key} lies inside this range. */
    public boolean contains(Comparable key) {
        return !intersect(point(key)).isEmpty();
    }

    /**
     * True when there is no gap between {@code this} and {@code other}. 
     * Overlapping and merely touching ranges both count as contiguous.
     *
     * <p>Keys are treated as continuous, so ranges that merely abut without
     * sharing a point (e.g. {@code [1,4]} and {@code [5,10]}) stay separate;
     * only ranges that overlap or meet at a shared endpoint merge.</p>
     */
    public boolean contiguousWith(Range other) {
        // Put the earlier-starting range first so the check does not depend on
        // the caller's argument order.
        Range first = this;
        Range second = other;
        if (first.start().compareTo(second.start()) > 0) {
            first = other;
            second = this;
        }

        int c = first.end().compareTo(second.start());
        if (c < 0) {
            return false; // first ends before second begins
        }
        if (c > 0) {
            return true; // they overlap
        }
        return first.end().isInclusive() || second.start().isInclusive();
    }

    /**
     * The hull of this range and {@code other}. The caller guarantees they
     * are contiguous (see {@link #contiguousWith(Range)}).
     */
    public Range union(Range other) {
        ExtendedType<?> lo = min(start, other.start, start.isInclusive() || other.start.isInclusive());
        ExtendedType<?> hi = max(end, other.end, end.isInclusive() || other.end.isInclusive());
        return new Range(lo, hi);
    }

    /**
     * The intersection of this range and {@code other}, or {@link #empty}
     * when they are disjoint.
     */
    public Range intersect(Range other) {
        if (isEmpty() || other.isEmpty()) {
            return empty;
        }
        ExtendedType<?> lo = max(start, other.start, start.isInclusive() && other.start.isInclusive());
        ExtendedType<?> hi = min(end, other.end, end.isInclusive() && other.end.isInclusive());
        if (lo.compareTo(hi) > 0 || (lo.compareTo(hi) == 0 && !(lo.isInclusive() && hi.isInclusive()))) {
            return empty;
        }
        return new Range(lo, hi);
    }

    private static ExtendedType<?> min(ExtendedType<?> a, ExtendedType<?> b, boolean inclusiveWhenEqual) {
        int c = a.compareTo(b);
        if (c < 0) {
            return a;
        }
        if (c > 0) {
            return b;
        }
        return withInclusive(a, inclusiveWhenEqual);
    }

    private static ExtendedType<?> max(ExtendedType<?> a, ExtendedType<?> b, boolean inclusiveWhenEqual) {
        int c = a.compareTo(b);
        if (c > 0) {
            return a;
        }
        if (c < 0) {
            return b;
        }
        return withInclusive(a, inclusiveWhenEqual);
    }

    private static ExtendedType<?> withInclusive(ExtendedType<?> bound, boolean inclusive) {
        return bound instanceof ExtendedType.Finite<?> f ? f.withInclusive(inclusive) : bound;
    }
}
