package org.nanodb.internal.pager.v2;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.nanodb.internal.pager.v2.api.PageRecorder;
import org.nanodb.internal.primitives.DataType;

/**
 * One page's bytes plus a read/write cursor.
 *
 * <p>Every write first records the bytes it is about to overwrite. Those undo
 * entries are the source of both rollback and the WAL diff ranges: {@link
 * #mergedPending()} joins them into sorted, disjoint, non-adjacent ranges.
 * {@link #commit()} is called once the WAL write is durable, so the next commit
 * logs only new changes.</p>
 */
public class Page implements org.nanodb.internal.pager.v2.api.Page {
    private final int id;
    private final ByteBuffer buffer;
    private final PageRecorder writer;
    private boolean isVirtual;

    /** Before-images of written ranges; also the source of the WAL diff ranges. */
    private final List<Undo> undo = new ArrayList<>();

    public Page(int id, byte[] data, PageRecorder writer, boolean isVirtual) {
        this(id, ByteBuffer.wrap(data), writer, isVirtual);
    }

    public Page(int id, ByteBuffer buffer, PageRecorder writer, boolean isVirtual) {
        if (!buffer.hasArray()) {
            throw new IllegalArgumentException("Page requires an array-backed buffer");
        }
        this.id = id;
        this.buffer = buffer;
        this.buffer.position(0);
        this.writer = writer;
        this.isVirtual = isVirtual;
    }

    public int getId() {
        return id;
    }

    /** The backing buffer. Duplicate it before handing it to a channel. */
    public ByteBuffer getBuffer() {
        return buffer;
    }

    public boolean isVirtual() { return this.isVirtual; }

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

    // Various read operations
    /**
     * Reads using the DataType object at an absolute {@code offset}.
     *
     * <p>This is not a cursor read: it must neither depend on nor move
     * {@link #getPosition()}, so the same page can be read repeatedly at fixed
     * offsets.</p>
     */
    public <T> T read(DataType<T> type, int offset) {
        int size = type.byteSize();
        if (offset < 0 || offset + size > buffer.limit()) {
            throw new IllegalArgumentException("Reading " + size + " bytes past the end of page " + id);
        }

        return type.fromBytes(buffer, offset);
    }

    /** Reads one bit using the same little-endian bit order as {@link org.nanodb.utils.Bits}. */
    public boolean readBit(int bitOffset) {
        int byteOffset = bitOffset >>> 3;
        int mask = 1 << (bitOffset & 7);
        return (buffer.get(byteOffset) & mask) != 0;
    }

    public <T> Page write(DataType<T> type, T value, int offset) {
        int size = type.byteSize();
        if (buffer.remaining() < size) {
            throw new IllegalArgumentException("Writing " + size + " bytes past the end of page " + id);
        }

        writeBytes(offset, type.toBytes(value));
        return this;
    }

    public <T> Page write(DataType<T> type, T value) {
        write(type, value, buffer.position());
        buffer.position(buffer.position() + type.byteSize());
        return this;
    }

    public Page writeBytes(int offset, byte[] data) {
        dirtied(offset, data.length);
        buffer.put(offset, data);
        return this;
    }

    /**
     * Copies {@code length} bytes from {@code srcOffset} to {@code destOffset},
     * like {@link System#arraycopy}. Overlapping ranges are handled correctly,
     * so this is safe for shifting a packed array left or right in place.
     *
     * <p>Only the destination range is mutated, so the undo image and the WAL
     * diff cover exactly {@code [destOffset, destOffset + length)}.</p>
     *
     * @throws IllegalArgumentException when either range falls outside the page
     */
    @Override
    public Page moveBytes(int srcOffset, int destOffset, int length) {
        if (length < 0) {
            throw new IllegalArgumentException("Negative move length: " + length);
        }
        if (length == 0) {
            return this;
        }
        if (srcOffset < 0 || srcOffset + length > buffer.limit()) {
            throw new IllegalArgumentException(
                    "Moving " + length + " bytes from offset " + srcOffset + " past the end of page " + id);
        }
        if (destOffset < 0 || destOffset + length > buffer.limit()) {
            throw new IllegalArgumentException(
                    "Moving " + length + " bytes to offset " + destOffset + " past the end of page " + id);
        }

        dirtied(destOffset, length);
        System.arraycopy(buffer.array(), buffer.arrayOffset() + srcOffset,
                buffer.array(), buffer.arrayOffset() + destOffset, length);
        return this;
    }

    public Page writeByte(int offset, byte value) {
        dirtied(offset, 1);
        buffer.put(offset, value);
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
    public boolean hasPending() {
        return !undo.isEmpty();
    }

    /** Joins the written ranges into sorted, disjoint, non-adjacent ranges for the WAL. */
    public List<int[]> mergedPending() {
        List<int[]> ranges = new ArrayList<>(undo.size());
        for (Undo entry : undo) {
            int start = entry.offset();
            ranges.add(new int[]{start, start + entry.bytes().length});
        }

        ranges.sort(Comparator.comparingInt((int[] r) -> r[0]));

        int write = 0;
        for (int read = 0; read < ranges.size(); read++) {
            int[] range = ranges.get(read);
            int[] last = write == 0 ? null : ranges.get(write - 1);
            if (last != null && range[0] <= last[1]) {
                last[1] = Math.max(last[1], range[1]);
            } else {
                ranges.set(write++, range);
            }
        }
        ranges.subList(write, ranges.size()).clear();
        return ranges;
    }

    /**
     * Marks the page non-virtual and forgets the undo images after their bytes
     * are recorded in the WAL.
     *
     * <p>Commit is the WAL boundary. The first record of a new page is flagged
     * virtual so recovery starts from zeros; every later record must be
     * incremental, so the page must stop being virtual here. Callers must
     * append the WAL record before calling this method, because the record
     * captures the page's virtual flag.</p>
     */
    public void commit() {
        isVirtual = false;
        undo.clear();
    }

    /** Restores every written range to its before-image, newest write first. */
    public void undo() {
        for (int i = undo.size() - 1; i >= 0; i--) {
            Undo entry = undo.get(i);
            buffer.put(entry.offset(), entry.bytes());
        }
        undo.clear();
    }

    private void dirtied(int offset, int length) {
        if (length <= 0) {
            return;
        }

        byte[] before = new byte[length];

        // Make sure write succeeds before appending undolist
        if (this.writer != null) writer.onWrite(this);
        buffer.get(offset, before);
        undo.add(new Undo(offset, before));

    }

    private record Undo(int offset, byte[] bytes) {
    }
}
