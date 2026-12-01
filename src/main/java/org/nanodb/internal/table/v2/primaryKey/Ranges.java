package org.nanodb.internal.table.v2.primaryKey;

import java.util.ArrayList;
import java.util.List;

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