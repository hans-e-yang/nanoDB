package org.nanodb.internal.pager.v2;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;

import org.nanodb.internal.primitives.BytesType;
import org.nanodb.internal.primitives.Int32Type;

/**
 * Fixed-size on-disk header for {@link PagerSystem}: magic, version, page size, then zero-filled reserve.
 * The stored page size wins over the constructor argument when the file already exists.
 *
 * <p>This class only converts between bytes and header fields; {@link PageIO}
 * owns the actual file I/O so header changes can go through WAL/doublewrite.</p>
 */
public class PagerHeader {
    static final byte[] MAGIC = {'N', 'A', 'N', 'O', 'D', 'B', 0, 0};
    static final int VERSION = 1;
    public static final int HEADER_SIZE = 4096;

    private static final BytesType MAGIC_TYPE = new BytesType(MAGIC.length);
    private static final Int32Type INT32 = new Int32Type();
    private static final byte[] RESERVED = new byte[HEADER_SIZE - MAGIC.length - 2 * Integer.BYTES];
    private static final BytesType RESERVED_TYPE = new BytesType(RESERVED.length);

    private final int pageSize;

    public PagerHeader(int pageSize) {
        if (pageSize < 4096) {
            throw new IllegalArgumentException("pageSize must be at least 4096");
        }
        this.pageSize = pageSize;
    }

    /** Parses and validates header bytes read by {@link PageIO#readHeader()}. */
    public static PagerHeader fromBytes(ByteBuffer bytes) throws IOException {
        if (bytes.limit() < HEADER_SIZE) {
            throw new IOException("Truncated NanoDB header: " + bytes.limit() + " bytes");
        }

        byte[] magic = MAGIC_TYPE.fromBytes(bytes, 0);
        int version = INT32.fromBytes(bytes, MAGIC.length);
        int pageSize = INT32.fromBytes(bytes, MAGIC.length + Integer.BYTES);

        if (!Arrays.equals(MAGIC, magic)) {
            throw new IOException("Not a NanoDB file: bad magic");
        }
        if (version != VERSION) {
            throw new IOException("Unsupported NanoDB file version " + version + ", expected " + VERSION);
        }
        if (pageSize < 4096) {
            throw new IOException("Corrupt NanoDB header: pageSize " + pageSize);
        }

        return new PagerHeader(pageSize);
    }

    public ByteBuffer toBuffer() {
        ByteBuffer buffer = ByteBuffer.allocate(HEADER_SIZE);
        MAGIC_TYPE.writeBytes(buffer, 0, MAGIC);
        INT32.writeBytes(buffer, MAGIC.length, VERSION);
        INT32.writeBytes(buffer, MAGIC.length + Integer.BYTES, pageSize);
        RESERVED_TYPE.writeBytes(buffer, MAGIC.length + 2 * Integer.BYTES, RESERVED);
        return buffer;
    }

    public int getPageSize() {
        return pageSize;
    }
}
