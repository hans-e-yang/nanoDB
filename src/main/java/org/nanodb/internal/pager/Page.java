package org.nanodb.internal.pager;

import java.nio.ByteBuffer;

import org.nanodb.internal.primitives.DataType;

/**
 * One page's bytes plus a read/write cursor. Writes go into the page's own buffer;
 * {@link Pager#updatePage(Page)} stores it. When doing channel I/O on the page,
 * use {@link #getBuffer()}.duplicate() so the file operation does not move the cursor.
 */
public class Page {
    private final int id;
    private final ByteBuffer buffer;

    public Page(int id, byte[] data) {
        this(id, ByteBuffer.wrap(data));
    }

    public Page(int id, ByteBuffer buffer) {
        if (!buffer.hasArray()) {
            throw new IllegalArgumentException("Page requires an array-backed buffer");
        }
        this.id = id;
        this.buffer = buffer;
        this.buffer.position(0);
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
        if (!buffer.hasArray()) {
            throw new UnsupportedOperationException("Page " + id + " is not backed by an array");
        }
        return buffer.array();
    }

    public int getPosition() {
        return buffer.position();
    }

    public Page seek(int position) {
        buffer.position(position);
        return this;
    }

    public <T> T read(DataType<T> type) {
        int size = type.byteSize();
        if (buffer.remaining() < size) {
            throw new IllegalArgumentException("Reading " + size + " bytes past the end of page " + id);
        }

        T value = type.fromBytes(buffer, buffer.position());
        buffer.position(buffer.position() + size);
        return value;
    }

    /**
     * Writes exactly {@code type.byteSize()} bytes. Values that serialize shorter
     * (fixed-size byte fields, short lists) are zero-padded so the next write starts
     * at the expected offset.
     */
    public <T> Page write(DataType<T> type, T value) {
        int size = type.byteSize();
        if (buffer.remaining() < size) {
            throw new IllegalArgumentException("Writing " + size + " bytes past the end of page " + id);
        }

        type.writeBytes(buffer, buffer.position(), value);
        buffer.position(buffer.position() + size);
        return this;
    }
}
