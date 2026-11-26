package org.nanodb.internal.pager.v2;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.Arrays;

import org.nanodb.internal.primitives.BytesType;
import org.nanodb.internal.primitives.Int32Type;
import org.nanodb.utils.NioUtil;
import org.nanodb.utils.Reader;
import org.nanodb.utils.Writer;

/**
 * Fixed-size on-disk header for {@link PagerSystem}: magic, version, page size, then zero-filled reserve.
 * The stored page size wins over the constructor argument when the file already exists.
 */
public class PagerHeader {
    static final byte[] MAGIC = {'N', 'A', 'N', 'O', 'D', 'B', 0, 0};
    static final int VERSION = 1;
    static final int HEADER_SIZE = 64;

    private static final BytesType MAGIC_TYPE = new BytesType(MAGIC.length);
    private static final Int32Type INT32 = new Int32Type();
    private static final byte[] RESERVED = new byte[HEADER_SIZE - MAGIC.length - 2 * Integer.BYTES];
    private static final BytesType RESERVED_TYPE = new BytesType(RESERVED.length);

    private final int pageSize;

    private PagerHeader(int pageSize) {
        this.pageSize = pageSize;
    }

    /** Header for a brand-new file. */
    public static PagerHeader create(int pageSize) {
        if (pageSize < 4096) {
            throw new IllegalArgumentException("pageSize must be at least 4096");
        }
        return new PagerHeader(pageSize);
    }

    /** Reads and validates the header at position 0. */
    public static PagerHeader read(FileChannel file) throws IOException {
        if (file.size() < HEADER_SIZE) {
            throw new IOException("Truncated NanoDB file: " + file.size() + " bytes is smaller than the header");
        }

        var buffer = ByteBuffer.allocate(HEADER_SIZE);
        NioUtil.readFully(file, buffer, 0);

        var reader = new Reader(buffer.array());
        byte[] magic = reader.read(MAGIC_TYPE);
        int version = reader.read(INT32);
        int pageSize = reader.read(INT32);

        if (!Arrays.equals(MAGIC, magic)) {
            throw new IOException("Not a NanoDB file: bad magic");
        }
        if (version != VERSION) {
            throw new IOException("Unsupported NanoDB file version " + version + ", expected " + VERSION);
        }

        return new PagerHeader(pageSize);
    }

    public int getPageSize() {
        return pageSize;
    }

    /** 
     * Initializes the header for the DB, reading from the current file if exists or creating a header otherwise
     * @param file
     * @param pageSize
     * @return
     * @throws IOException
     */
    public static PagerHeader initialize(FileChannel file, int pageSize) throws IOException {
        try {
            if (file.size() == 0) {
                var header = PagerHeader.create(pageSize);
                header.writeTo(file);
                return header;
            } else {
                return PagerHeader.read(file);
            }
        } catch (IOException | RuntimeException e) {
            try {
                file.close();
            } catch (IOException ignored) {
                // the original failure is what matters
            }
            throw e;
        }
    }


    /** Writes the header at position 0. */
    public void writeTo(FileChannel file) throws IOException {
        var writer = new Writer();
        writer.write(MAGIC_TYPE, MAGIC);
        writer.write(INT32, VERSION);
        writer.write(INT32, pageSize);
        writer.write(RESERVED_TYPE, RESERVED);

        NioUtil.writeFully(file, ByteBuffer.wrap(writer.array()), 0);
    }
}
