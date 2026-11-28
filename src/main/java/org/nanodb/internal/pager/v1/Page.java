package org.nanodb.internal.pager.v1;

import java.nio.ByteBuffer;

import org.nanodb.internal.primitives.DataType;

/**
 * Simple page used by the v1 pagers: raw bytes plus a read/write cursor.
 *
 * <p>Unlike {@code v2.Page} this has no dirty tracking, WAL writer or virtual
 * page support. The v1 pager writes the whole page back explicitly.</p>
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

    /** Reads using the DataType object. */
    public <T> T read(DataType<T> type) {
        int size = type.byteSize();
        if (buffer.remaining() < size) {
            throw new IllegalArgumentException("Reading " + size + " bytes past the end of page " + id);
        }

        T value = type.fromBytes(buffer, buffer.position());
        buffer.position(buffer.position() + size);
        return value;
    }

    public <T> Page write(DataType<T> type, T value) {
        int size = type.byteSize();
        if (buffer.remaining() < size) {
            throw new IllegalArgumentException("Writing " + size + " bytes past the end of page " + id);
        }

        int offset = buffer.position();
        type.writeBytes(buffer, offset, value);
        buffer.position(offset + size);
        return this;
    }
}
