package org.nanodb.internal.table.BPlusTreeTable.node;

import java.nio.ByteBuffer;

import org.nanodb.internal.pager.v2.api.Page;
import org.nanodb.internal.primitives.DataType;
import org.nanodb.internal.primitives.Int32Type;
import org.nanodb.internal.primitives.StructType;

/**
 * A B+tree node viewed over a single {@link Page}.
 *
 * <p>This is the shared half of the node: the on-disk header, the key-column
 * resolution, and the binary search that both kinds perform. The two layouts
 * diverge after the header, so each kind is its own subclass —
 * {@link LeafNode} stores whole rows, {@link InternalNode} stores separator
 * keys and child pointers.</p>
 *
 * <h2>Shared header (16 bytes)</h2>
 * <pre>
 * offset  0   u8    kind        1 = leaf, 2 = internal
 * offset  1   u8    reserved    (always 0)
 * offset  2   u16   count       number of entries
 * offset  4   u32   reserved    (always 0; formerly the leaf sibling link)
 * offset  8   u32   firstChild  internal only: page id of child[0]
 * offset 12   u32   reserved    (always 0)
 * </pre>
 *
 * <p>Entries are fixed-stride because every {@link DataType} in this schema has
 * a fixed {@code byteSize()}; see the subclasses for the exact packing. The key
 * is a single column, identified by name and resolved once against
 * {@code rowType}.</p>
 */
public abstract class BTreeNode {
    public static final byte KIND_LEAF = 1;
    public static final byte KIND_INTERNAL = 2;

    public static final int KIND_OFFSET = 0;
    public static final int RESERVED_OFFSET = 1;
    public static final int COUNT_OFFSET = 2;
    /** Reserved: formerly the leaf sibling pointer. Always 0. */
    public static final int RESERVED_4_OFFSET = 4;
    public static final int FIRST_CHILD_OFFSET = 8;
    public static final int HEADER_SIZE = 16;

    /**
     * Result of a split: the separator key that divides the two halves and the
     * page id of the new right sibling.
     */
    public record Split(Object key, int rightPageId) {}

    private static final Int32Type INT32 = new Int32Type();

    protected final Page page;
    protected final StructType rowType;
    protected final String keyColumn;
    protected final DataType<Object> keyType;
    protected final int keyOffset;
    protected final int rowSize;
    protected final int keySize;

    protected BTreeNode(Page page, StructType rowType, String keyColumn) {
        this.page = page;
        this.rowType = rowType;
        this.keyColumn = keyColumn;
        this.rowSize = rowType.byteSize();

        var keyFieldType = rowType.getFieldType(keyColumn);
        var keyFieldOffset = rowType.getFieldOffset(keyColumn);
        if (keyFieldType.isEmpty()) {
            throw new IllegalArgumentException("Key column not in row schema: " + keyColumn);
        }

        this.keyType = (DataType<Object>) keyFieldType.get();
        this.keyOffset = keyFieldOffset.get();
        this.keySize = keyType.byteSize();
    }

    /** Reads the node's kind from the page and returns the matching subclass. */
    public static BTreeNode open(Page page, StructType rowType, String keyColumn) {
        byte kind = page.getBuffer().get(KIND_OFFSET);
        if (kind == KIND_LEAF) {
            return new LeafNode(page, rowType, keyColumn);
        }
        if (kind == KIND_INTERNAL) {
            return new InternalNode(page, rowType, keyColumn);
        }
        throw new IllegalStateException("Uninitialized or unknown node kind: " + kind);
    }

    public abstract boolean isLeaf();

    /** The page id this node lives on (used when writing child pointers). */
    public int pageId() {
        return page.getId();
    }

    // ── Header (shared) ─────────────────────────────────────────────────────

    public int count() {
        return page.getBuffer().getShort(COUNT_OFFSET);
    }

    public void setCount(int count) {
        if (count < 0 || count > Short.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid node count: " + count);
        }
        page.writeBytes(COUNT_OFFSET, toBytes((short) count));
    }

    protected void initializeHeader(byte kind) {
        page.writeBytes(KIND_OFFSET, new byte[]{kind});
        page.writeBytes(RESERVED_OFFSET, new byte[]{0});
        writeInt(COUNT_OFFSET, 0);
        writeInt(RESERVED_4_OFFSET, 0);
        writeInt(FIRST_CHILD_OFFSET, 0);
    }

    // ── Keys and search (shared) ────────────────────────────────────────────

    /** Reads the raw key stored at {@code slot}, without range handling. */
    public abstract Object keyAt(int slot);

    /** Number of entries that fit in this node according to its kind. */
    public abstract int capacity();

    /**
     * Compares two keys from this tree's key domain.
     *
     * <p>The key type is erased at this layer, so the comparison goes through
     * {@link Comparable}. Insert uses this to sort a batch before placing it;
     * both keys always come from the same key column.</p>
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    public static int compareKeys(Object left, Object right) {
        return ((Comparable) left).compareTo(right);
    }

    // ── Byte helpers (absolute, undo-tracked) ───────────────────────────────

    protected int readInt(int offset) {
        return page.getBuffer().getInt(offset);
    }

    protected void writeInt(int offset, int value) {
        page.writeBytes(offset, INT32.toBytes(value));
    }

    protected static byte[] toBytes(short value) {
        return ByteBuffer.allocate(Short.BYTES).putShort(value).array();
    }
}
