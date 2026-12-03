package org.nanodb.internal.table.BPlusTreeTable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nanodb.internal.condition.ComparisonOperation;
import org.nanodb.internal.condition.Condition;
import org.nanodb.internal.pager.v2.api.Pager;
import org.nanodb.internal.table.BPlusTreeTable.node.InternalNode;
import org.nanodb.internal.table.BPlusTreeTable.node.LeafNode;
import org.nanodb.internal.table.BPlusTreeTable.node.LeafNodeCursor;
import org.nanodb.internal.table.BPlusTreeTable.primaryKey.ExtendedType;
import org.nanodb.internal.table.BPlusTreeTable.primaryKey.Range;
import org.nanodb.internal.table.BPlusTreeTable.primaryKey.Ranges;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.nanodb.internal.table.BPlusTreeTable.BTreeTestSupport.KEY_ID;
import static org.nanodb.internal.table.BPlusTreeTable.BTreeTestSupport.internal;
import static org.nanodb.internal.table.BPlusTreeTable.BTreeTestSupport.leaf;
import static org.nanodb.internal.table.BPlusTreeTable.BTreeTestSupport.rowType;
import static org.nanodb.internal.table.BPlusTreeTable.BTreeTestSupport.tableFor;

class BTreeCursorTest {

    /** Identifies each returned leaf by its lowest key. */
    private static List<Integer> drain(BTreeCursor cursor) {
        List<Integer> firstKeys = new ArrayList<>();
        while (cursor.hasNext()) {
            LeafNodeCursor leaf = cursor.next();
            firstKeys.add((Integer) leaf.next().get(KEY_ID));
        }
        return firstKeys;
    }

    private static Ranges unbound() {
        return new Ranges(List.of(Range.unbound));
    }

    private static Ranges point(int value) {
        return new Ranges(List.of(range(value, true, value, true)));
    }

    private static Ranges atLeast(int value) {
        return new Ranges(List.of(new Range(ExtendedType.finite(value, true), ExtendedType.Infinity.POSITIVE)));
    }

    private static Ranges below(int value) {
        return new Ranges(List.of(new Range(ExtendedType.Infinity.NEGATIVE, ExtendedType.finite(value, false))));
    }

    private static Ranges between(int start, boolean startInclusive, int end, boolean endInclusive) {
        return new Ranges(List.of(range(start, startInclusive, end, endInclusive)));
    }

    private static Range range(int start, boolean startInclusive, int end, boolean endInclusive) {
        return new Range(ExtendedType.finite(start, startInclusive), ExtendedType.finite(end, endInclusive));
    }

    /**
     * <pre>
     *              root
     *         ┌─────┴─────┐
     *        I1 (30)      I2
     *      ┌──┴──┐      ┌──┴──┐
     *     L1    L2     L3    L4
     *  {1,2} {10,20} {30,40} {50,60}
     * </pre>
     */
    private record Tree(LeafNode l1, LeafNode l2, LeafNode l3, LeafNode l4, InternalNode root) {
    }

    private static Tree tree(Pager pager) {
        LeafNode l1 = leaf(pager, 1, 2);
        LeafNode l2 = leaf(pager, 10, 20);
        LeafNode l3 = leaf(pager, 30, 40);
        LeafNode l4 = leaf(pager, 50, 60);

        InternalNode i1 = internal(pager, l1, 10, l2);
        InternalNode i2 = internal(pager, l3, 50, l4);
        InternalNode root = internal(pager, i1, 30, i2);
        return new Tree(l1, l2, l3, l4, root);
    }

    private static BTreeCursor cursor(Pager pager, Tree tree, Ranges ranges) {
        return new BTreeCursor(pager, rowType(), KEY_ID, tree.root(), ranges);
    }

    @Test
    void unboundVisitsEveryLeafLeftToRight(@TempDir Path dir) throws Exception {
        try (Pager pager = BTreeTestSupport.openPager(dir, "unbound.ndb")) {
            Tree tree = tree(pager);
            assertEquals(List.of(1, 10, 30, 50), drain(cursor(pager, tree, unbound())));
        }
    }

    @Test
    void pointPrunesToTheOneLeafThatCanHoldIt(@TempDir Path dir) throws Exception {
        try (Pager pager = BTreeTestSupport.openPager(dir, "point.ndb")) {
            Tree tree = tree(pager);
            assertEquals(List.of(10), drain(cursor(pager, tree, point(20))));
        }
    }

    @Test
    void pointOnASeparatorGoesToTheRightChild(@TempDir Path dir) throws Exception {
        try (Pager pager = BTreeTestSupport.openPager(dir, "separator.ndb")) {
            Tree tree = tree(pager);
            // child[0] is strictly below 30, child[1] includes 30.
            assertEquals(List.of(30), drain(cursor(pager, tree, point(30))));
        }
    }

    @Test
    void halfOpenRangeStaysInsideOneLeaf(@TempDir Path dir) throws Exception {
        try (Pager pager = BTreeTestSupport.openPager(dir, "halfopen.ndb")) {
            Tree tree = tree(pager);
            assertEquals(List.of(10), drain(cursor(pager, tree, between(10, true, 30, false))));
        }
    }

    @Test
    void greaterOrEqualStartsAtTheMatchingSubtree(@TempDir Path dir) throws Exception {
        try (Pager pager = BTreeTestSupport.openPager(dir, "atleast.ndb")) {
            Tree tree = tree(pager);
            assertEquals(List.of(50), drain(cursor(pager, tree, atLeast(50))));
        }
    }

    @Test
    void lessThanStopsAtTheMatchingSubtree(@TempDir Path dir) throws Exception {
        try (Pager pager = BTreeTestSupport.openPager(dir, "below.ndb")) {
            Tree tree = tree(pager);
            assertEquals(List.of(1), drain(cursor(pager, tree, below(10))));
        }
    }

    @Test
    void multipleRangesVisitEachMatchingBranch(@TempDir Path dir) throws Exception {
        try (Pager pager = BTreeTestSupport.openPager(dir, "multi.ndb")) {
            Tree tree = tree(pager);
            Ranges ranges = new Ranges(List.of(
                    range(20, true, 20, true),
                    range(50, true, 50, true)));
            assertEquals(List.of(10, 50), drain(cursor(pager, tree, ranges)));
        }
    }

    @Test
    void emptyRequirementVisitsNothing(@TempDir Path dir) throws Exception {
        try (Pager pager = BTreeTestSupport.openPager(dir, "empty.ndb")) {
            Tree tree = tree(pager);
            assertEquals(List.of(), drain(cursor(pager, tree, new Ranges(List.of()))));
        }
    }

    @Test
    void aChildSpanIsClippedToItsParent(@TempDir Path dir) throws Exception {
        try (Pager pager = BTreeTestSupport.openPager(dir, "clip.ndb")) {
            Tree tree = tree(pager);

            // I1 is entered for 5. L2's raw range is [10, +inf), which contains
            // 35, but under I1 it must be clipped to [10, 30). Without clipping,
            // L2 would be a false positive.
            Ranges ranges = new Ranges(List.of(
                    range(5, true, 5, true),
                    range(35, true, 35, true)));

            assertEquals(List.of(1, 30), drain(cursor(pager, tree, ranges)));
        }
    }

    @Test
    void hasNextIsIdempotentAndNextThrowsAtTheEnd(@TempDir Path dir) throws Exception {
        try (Pager pager = BTreeTestSupport.openPager(dir, "contract.ndb")) {
            Tree tree = tree(pager);
            BTreeCursor cursor = cursor(pager, tree, unbound());

            // Repeated hasNext() must not consume the cached leaf.
            assertTrue(cursor.hasNext());
            assertTrue(cursor.hasNext());
            LeafNodeCursor first = cursor.next();
            assertEquals(1, first.next().get(KEY_ID));

            while (cursor.hasNext()) {
                cursor.next();
            }
            assertFalse(cursor.hasNext());
            assertThrows(NoSuchElementException.class, cursor::next);
        }
    }

    @Test
    void tableCursorUsesTheConditionToNarrow(@TempDir Path dir) throws Exception {
        try (Pager pager = BTreeTestSupport.openPager(dir, "table.ndb")) {
            Tree tree = tree(pager);
            BPlusTreeTable table = tableFor(pager, tree.root());

            Condition condition = new Condition.Comparison(KEY_ID, ComparisonOperation.EQUAL, 20);
            BTreeCursor cursor = table.cursor(condition);

            assertEquals(List.of(10), drain(cursor));
        }
    }
}
