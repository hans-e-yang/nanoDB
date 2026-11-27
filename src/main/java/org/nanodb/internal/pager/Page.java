package org.nanodb.internal.pager;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.nanodb.internal.pager.v2.io.PageIO;
import org.nanodb.internal.primitives.DataType;

/**
 * One page's bytes plus a read/write cursor.
 *
 * <p>Every write records the byte range it touched. {@link #mergedDirty()} turns
 * those ranges into sorted, disjoint, non-adjacent ranges; the WAL logs exactly
 * those ranges at commit. {@link #clearDirty()} is called once the WAL write is
 * durable, so the next commit logs only new changes.</p>
 */
public class Page {
    private final int id;
    private final ByteBuffer buffer;
    private final PageIO writer;

    /** {@code [start, end)} byte ranges touched since the last commit, in write order. */
    private final List<int[]> dirty = new ArrayList<>();

    /** A page that is not attached to a pager (v1 pager and tests). */
    public Page(int id, byte[] data) {
        this(id, ByteBuffer.wrap(data), null);
    }

    /** A page that is not attached to a pager (v1 pager and tests). */
    public Page(int id, ByteBuffer buffer) {
        this(id, buffer, null);
    }

    public Page(int id, byte[] data, PageIO writer) {
        this(id, ByteBuffer.wrap(data), writer);
    }

    public Page(int id, ByteBuffer buffer, PageIO writer) {
        if (!buffer.hasArray()) {
            throw new IllegalArgumentException("Page requires an array-backed buffer");
        }
        this.id = id;
        this.buffer = buffer;
        this.buffer.position(0);
        this.writer = writer;
    }

    public int getId() {
        return id;
    }

    /** The backing buffer. Duplicate it before handing it to a channel. */
    public ByteBuffer getBuffer() {
        return buffer;
    }

    /** Raw bytes. Only for array-backed pages; use {@link #getBuffer()} for direct buffers. */
    public byte[] getData() {
        return buffer.array();
    }

    public int getPosition() {
        return buffer.position();
    }

    public Page seek(int position) {
        buffer.position(position);
        return this;
    }

    // Various read operations
    /** Reads using the DataType object */
    public <T> T read(DataType<T> type) {
        int size = type.byteSize();
        if (buffer.remaining() < size) {
            throw new IllegalArgumentException("Reading " + size + " bytes past the end of page " + id);
        }

        T value = type.fromBytes(buffer, buffer.position());
        buffer.position(buffer.position() + size);
        return value;
    }

    /** Reads one bit using the same little-endian bit order as {@link org.nanodb.utils.Bits}. */
    public boolean readBit(int bitOffset) {
        int byteOffset = bitOffset >>> 3;
        int mask = 1 << (bitOffset & 7);
        return (buffer.get(byteOffset) & mask) != 0;
    }

    public <T> Page write(DataType<T> type, T value) {
        int size = type.byteSize();
        if (buffer.remaining() < size) {
            throw new IllegalArgumentException("Writing " + size + " bytes past the end of page " + id);
        }

        int offset = buffer.position();
        type.writeBytes(buffer, offset, value);
        buffer.position(offset + size);
        dirtied(offset, size);
        return this;
    }

    public Page writeBytes(byte[] data) {
        int offset = buffer.position();
        buffer.put(data);
        dirtied(offset, data.length);
        return this;
    }

    public Page writeBytes(int offset, byte[] data) {
        buffer.put(offset, data);
        dirtied(offset, data.length);
        return this;
    }

    public Page writeByte(int offset, byte value) {
        buffer.put(offset, value);
        dirtied(offset, 1);
        return this;
    }

    /** Writes one bit using the same little-endian bit order as {@link org.nanodb.utils.Bits}. */
    public Page writeBit(int bitOffset, boolean value) {
        int byteOffset = bitOffset >>> 3;
        int mask = 1 << (bitOffset & 7);
        byte current = buffer.get(byteOffset);
        byte updated = value ? (byte) (current | mask) : (byte) (current & ~mask);
        return writeByte(byteOffset, updated);
    }

    /** True while changes are not yet recorded in the WAL. */
    public boolean hasDirty() {
        return !dirty.isEmpty();
    }

    /**
     * Sorts the touched ranges in place and joins overlapping or adjacent ones.
     *
     * <p>Returns the page's own list: use it immediately, don't retain it across
     * writes, and don't call {@link #clearDirty()} on a view of it later.</p>
     */
    public List<int[]> mergedDirty() {
        dirty.sort(Comparator.comparingInt((int[] r) -> r[0]));

        int write = 0;
        for (int read = 0; read < dirty.size(); read++) {
            int[] range = dirty.get(read);
            int[] last = write == 0 ? null : dirty.get(write - 1);
            if (last != null && range[0] <= last[1]) {
                last[1] = Math.max(last[1], range[1]);
            } else {
                dirty.set(write++, range);
            }
        }
        dirty.subList(write, dirty.size()).clear();
        return dirty;
    }

    /** Forgets the ranges after their bytes are durable in the WAL. */
    public void clearDirty() {
        dirty.clear();
    }

    private void dirtied(int offset, int length) {
        if (length <= 0) {
            return;
        }
        if (dirty.isEmpty() && writer != null) {
            writer.markDirty(this);
        }
        dirty.add(new int[]{offset, offset + length});
    }
}
