package org.nanodb.internal.table.BPlusTreeTable.primaryKey;

import java.util.ArrayList;
import java.util.List;

import org.nanodb.internal.condition.ComparisonOperation;
import org.nanodb.internal.condition.Condition;

/**
 * An ordered set of disjoint key ranges, used to narrow which B+tree entries a
 * query has to consider.
 *
 * <p>The list of ranges MUST be sorted and totally disjoint: no two ranges may
 * overlap, and no two may be mergeable (overlapping or merely touching).</p>
 * <ul>
 *   <li>Correct: {@code {[1,4], [5,10]}} (the gap between 4 and 5 is real)</li>
 *   <li>Incorrect: {@code {[1,4), [4,10]}} (touching at 4, so this is {@code [1,10]})</li>
 * </ul>
 */
public record Ranges(List<Range> ranges) {

    /**
     * Copies the list and enforces the canonical form described in the class
     * comment: sorted by start, disjoint, and not mergeable.
     */
    public Ranges {
        ranges = List.copyOf(ranges);
        for (int i = 0; i < ranges.size(); i++) {
            Range range = ranges.get(i);
            if (range.isEmpty()) {
                throw new IllegalArgumentException("Range set cannot contain an empty range: " + ranges);
            }
            if (i == 0) {
                continue;
            }

            Range previous = ranges.get(i - 1);
            if (previous.start().compareTo(range.start()) >= 0) {
                throw new IllegalArgumentException("Ranges must be sorted by start: " + ranges);
            }
            if (previous.contiguousWith(range)) {
                throw new IllegalArgumentException("Ranges must be disjoint and non-touching: " + ranges);
            }
        }
    }

    /** The set containing exactly one key: {@code [value, value]}. */
    public static Ranges point(Comparable value) {
        return new Ranges(List.of(Range.point(value)));
    }

    /**
     * Builds the set of key ranges that can satisfy {@code condition} for the
     * given {@code keyColumn}.
     *
     * <p>A comparison on another column leaves the key unconstrained (the
     * unbound range); {@code AND} intersects the two sides and {@code OR}
     * unions them. Because {@link Condition} is sealed, the {@code switch} is
     * exhaustive.</p>
     */
    public static Ranges fromCondition(Condition condition, String keyColumn) {
        return switch (condition) {
            case Condition.Boolean bool -> bool.value() ? new Ranges(List.of(Range.unbound)) : new Ranges(List.of());
            case Condition.And and -> fromCondition(and.left(), keyColumn).intersect(fromCondition(and.right(), keyColumn));
            case Condition.Or or -> fromCondition(or.left(), keyColumn).union(fromCondition(or.right(), keyColumn));
            case Condition.Not not -> keyOnly(not.condition(), keyColumn)
                    ? fromCondition(not.condition(), keyColumn).not()
                    : new Ranges(List.of(Range.unbound));
            case Condition.Comparison comparison -> {
                if (!comparison.column().equals(keyColumn)) {
                    yield new Ranges(List.of(Range.unbound));
                }
                Comparable value = (Comparable) comparison.value();
                yield switch (comparison.op()) {
                    case EQUAL -> point(value);
                    case NOT_EQUALS -> new Ranges(List.of(
                            new Range(ExtendedType.Infinity.NEGATIVE, ExtendedType.finite(value, false)),
                            new Range(ExtendedType.finite(value, false), ExtendedType.Infinity.POSITIVE)));
                    case LESS_THAN -> new Ranges(List.of(
                            new Range(ExtendedType.Infinity.NEGATIVE, ExtendedType.finite(value, false))));
                    case LESS_EQUALS -> new Ranges(List.of(
                            new Range(ExtendedType.Infinity.NEGATIVE, ExtendedType.finite(value, true))));
                    case GREATER_THAN -> new Ranges(List.of(
                            new Range(ExtendedType.finite(value, false), ExtendedType.Infinity.POSITIVE)));
                    case GREATER_EQUALS -> new Ranges(List.of(
                            new Range(ExtendedType.finite(value, true), ExtendedType.Infinity.POSITIVE)));
                    case LIKE -> new Ranges(List.of(Range.unbound));
                };
            }
        };
    }

    /**
     * The complement of this range set: every key that no range covers.
     *
     * <p>Each range is flipped into the gap before it, with inclusivity toggled
     * at the shared endpoints, so {@code not()} of the empty set is the unbound
     * range and {@code not()} of the unbound range is empty.</p>
     */
    public Ranges not() {
        List<Range> complement = new ArrayList<>();
        ExtendedType<?> start = ExtendedType.Infinity.NEGATIVE;

        for (Range range : ranges) {
            ExtendedType<?> end = flip(range.start());
            if (isNonEmpty(start, end)) {
                complement.add(new Range(start, end));
            }
            start = flip(range.end());
        }

        if (isNonEmpty(start, ExtendedType.Infinity.POSITIVE)) {
            complement.add(new Range(start, ExtendedType.Infinity.POSITIVE));
        }
        return new Ranges(complement);
    }

    /**
     * True only when {@code condition} is an exact constraint on the key column:
     * it mentions the key column and nothing else, using operators that ranges
     * can represent. {@code LIKE} is excluded because it cannot be expressed as
     * a key range, so complementing it would be wrong.
     */
    private static boolean keyOnly(Condition condition, String keyColumn) {
        return switch (condition) {
            case Condition.Boolean ignored -> true;
            case Condition.Comparison comparison -> comparison.column().equals(keyColumn)
                    && comparison.op() != ComparisonOperation.LIKE;
            case Condition.And and -> keyOnly(and.left(), keyColumn) && keyOnly(and.right(), keyColumn);
            case Condition.Or or -> keyOnly(or.left(), keyColumn) && keyOnly(or.right(), keyColumn);
            case Condition.Not not -> keyOnly(not.condition(), keyColumn);
        };
    }

    /**
     * True when this set shares at least one key with {@code range}.
     *
     * <p>Used by the tree cursor to decide whether a subtree can hold a
     * matching key at all, without materialising the intersection.</p>
     */
    public boolean intersects(Range range) {
        for (Range candidate : ranges) {
            if (!candidate.intersect(range).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /** Mirrors a bound's inclusivity so a range endpoint becomes a gap endpoint. */
    private static ExtendedType<?> flip(ExtendedType<?> bound) {
        return bound instanceof ExtendedType.Finite<?> finite
                ? finite.withInclusive(!finite.isInclusive())
                : bound;
    }

    /** True when the interval between {@code start} and {@code end} holds a key. */
    private static boolean isNonEmpty(ExtendedType<?> start, ExtendedType<?> end) {
        int c = start.compareTo(end);
        return c < 0 || (c == 0 && start.isInclusive() && end.isInclusive());
    }

    /**
     * Merges two sorted, disjoint range sets into one, merging any ranges that
     * overlap or touch.
     */
    public Ranges union(Ranges other) {
        List<Range> merged = new ArrayList<>();
        int i = 0;
        int j = 0;
        while (i < ranges.size() && j < other.ranges().size()) {
            if (ranges.get(i).start().compareTo(other.ranges().get(j).start()) <= 0) {
                appendMerged(merged, ranges.get(i++));
            } else {
                appendMerged(merged, other.ranges().get(j++));
            }
        }
        while (i < ranges.size()) {
            appendMerged(merged, ranges.get(i++));
        }
        while (j < other.ranges().size()) {
            appendMerged(merged, other.ranges().get(j++));
        }
        return new Ranges(merged);
    }

    private static void appendMerged(List<Range> merged, Range next) {
        if (!merged.isEmpty() && merged.getLast().contiguousWith(next)) {
            Range last = merged.removeLast();
            merged.add(last.union(next));
        } else {
            merged.add(next);
        }
    }

    /**
     * Intersects two sorted, disjoint range sets, yielding only the keys both
     * contain.
     */
    public Ranges intersect(Ranges other) {
        List<Range> result = new ArrayList<>();
        int i = 0;
        int j = 0;
        while (i < ranges.size() && j < other.ranges().size()) {
            Range a = ranges.get(i);
            Range b = other.ranges().get(j);

            // Add the intersection
            Range overlap = a.intersect(b);
            if (!overlap.isEmpty()) {
                result.add(overlap);
            }

            // Keep the longer of A or B, iterate the shorter one.
            // The longer range of A or B may intersect with the next one 
            int c = a.end().compareTo(b.end());
            if (c < 0) {
                i++;
            } else if (c > 0) {
                j++;
            } else {
                i++;
                j++;
            }
        }
        return new Ranges(result);
    }
}