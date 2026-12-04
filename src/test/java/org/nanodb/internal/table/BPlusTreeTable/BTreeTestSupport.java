package org.nanodb.internal.table.BPlusTreeTable;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.nanodb.internal.pager.v2.api.Pager;
import org.nanodb.internal.primitives.Int32Type;
import org.nanodb.internal.primitives.StructType;
import org.nanodb.internal.primitives.VarCharType;
import org.nanodb.internal.table.BPlusTreeTable.node.BTreeNode;
import org.nanodb.internal.table.BPlusTreeTable.node.InternalNode;
import org.nanodb.internal.table.BPlusTreeTable.node.LeafNode;
import org.nanodb.testutil.TestPagers;
import org.nanodb.utils.Pair;

/**
 * Shared fixtures for the v2 B+tree tests: a two-column row type, leaves and
 * internal nodes built from key lists, and one ready-made four-leaf table.
 */
final class BTreeTestSupport {

    static final String KEY_ID = "id";
    static final String NAME = "name";

    private BTreeTestSupport() {
    }

    /**
     * Creates the page store a test runs against.
     *
     * <p>The declared type is {@link Pager}, so tests only depend on the pager
     * contract. This method currently returns a real {@link PageIO}; swapping
     * in an in-memory pager later is a change to this one method and nothing
     * else.</p>
     */
    static Pager openPager(Path dir, String filename) throws IOException {
        return TestPagers.open(dir, filename);
    }

    static StructType rowType() {
        return new StructType(List.of(
                new Pair<>(KEY_ID, new Int32Type()),
                new Pair<>(NAME, new VarCharType(8))));
    }

    static Map<String, Object> row(int id) {
        return Map.of(KEY_ID, id, NAME, "n" + id);
    }

    static LeafNode leaf(Pager pager, int... ids) {
        return pager.transaction(tx -> {
            LeafNode leaf = new LeafNode(tx.createPage(), rowType(), KEY_ID);
            leaf.initialize();
            for (int i = 0; i < ids.length; i++) {
                leaf.writeRow(i, row(ids[i]));
            }
            leaf.setCount(ids.length);
            return leaf;
        });
    }

    /**
     * Builds an internal node from {@code first} followed by alternating
     * separator keys and children: {@code internal(p, l1, 10, l2, 30, l3)}.
     */
    static InternalNode internal(Pager pager, BTreeNode first, Object... separatorsThenChildren) {
        return pager.transaction(tx -> {
            InternalNode node = new InternalNode(tx.createPage(), rowType(), KEY_ID);
            node.initialize();
            node.setFirstChild(first.pageId());
            int count = separatorsThenChildren.length / 2;
            for (int i = 0; i < count; i++) {
                int separator = (Integer) separatorsThenChildren[2 * i];
                BTreeNode child = (BTreeNode) separatorsThenChildren[2 * i + 1];
                node.writeSeparator(i, separator, child.pageId());
            }
            node.setCount(count);
            return node;
        });
    }

    /**
     * <pre>
     *                 root
     *            ┌─────┴─────┐
     *           I1 (20)      I2
     *         ┌──┴──┐      ┌──┴──┐
     *        L1    L2     L3    L4
     *     {1,2,3} {10,11,12} {20,21,22} {30,31,32}
     * </pre>
     */
    static BPlusTreeTable sampleTable(Pager pager) {
        LeafNode l1 = leaf(pager, 1, 2, 3);
        LeafNode l2 = leaf(pager, 10, 11, 12);
        LeafNode l3 = leaf(pager, 20, 21, 22);
        LeafNode l4 = leaf(pager, 30, 31, 32);

        InternalNode i1 = internal(pager, l1, 10, l2);
        InternalNode i2 = internal(pager, l3, 30, l4);
        InternalNode root = internal(pager, i1, 20, i2);

        return tableFor(pager, root);
    }

    /** Wraps {@code root} in a fresh table header page. */
    static BPlusTreeTable tableFor(Pager pager, BTreeNode root) {
        return pager.transaction(tx -> {
            var headerPage = tx.createPage();
            var header = new BPlusTreeHeader(headerPage);
            header.writeRootId(root.pageId());
            header.writeKeyColumn(KEY_ID);
            return new BPlusTreeTable(tx, rowType(), headerPage.getId());
        });
    }

    /** The live keys of a leaf, in slot order. */
    static List<Integer> keys(LeafNode node) {
        List<Integer> keys = new ArrayList<>();
        for (int i = 0; i < node.count(); i++) {
            keys.add((Integer) node.keyAt(i));
        }
        return keys;
    }

    static List<Integer> ids(List<Map<String, Object>> rows) {
        List<Integer> ids = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            ids.add((Integer) row.get(KEY_ID));
        }
        return ids;
    }

    static String nameOf(List<Map<String, Object>> rows, int id) {
        for (Map<String, Object> row : rows) {
            if (row.get(KEY_ID).equals(id)) {
                return (String) row.get(NAME);
            }
        }
        throw new AssertionError("No row with id " + id);
    }
}
