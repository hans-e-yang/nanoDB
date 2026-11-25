package org.nanodb.internal.chunker;

import org.nanodb.internal.primitives.BytesType;
import org.nanodb.internal.primitives.DataType;
import org.nanodb.internal.primitives.Int32Type;
import org.nanodb.internal.primitives.StructType;
import org.nanodb.utils.Pair;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Fixed-size on-disk header for {@link NioFileChunker}.
 *
 * <p>The layout is declared once as a {@link StructType} and serialized with the
 * same machinery the tables use, so reading and writing cannot drift apart.
 * Chunks begin at {@link #dataStart()} of each header instance, which keeps the
 * bitmap opaque and the chunk offsets derived only from stored values.</p>
 */
final class NioFileHeader {
    static final byte[] MAGIC = {'N', 'A', 'N', 'O', 'D', 'B', 0, 0};
    static final int VERSION = 1;
    static final int HEADER_SIZE = 64;

    private static final byte[] RESERVED = new byte[HEADER_SIZE - MAGIC.length - 4 * Integer.BYTES];

    private static final String MAGIC_FIELD = "magic";
    private static final String VERSION_FIELD = "version";
    private static final String CHUNK_SIZE_FIELD = "chunkSize";
    private static final String MAX_CHUNKS_FIELD = "maxChunks";
    private static final String BITMAP_BYTES_FIELD = "bitmapBytes";
    private static final String RESERVED_FIELD = "reserved";

    static final StructType SCHEMA;

    static {
        List<Pair<String, DataType<?>>> fields = new ArrayList<>();
        fields.add(new Pair<>(MAGIC_FIELD, new BytesType(MAGIC.length)));
        fields.add(new Pair<>(VERSION_FIELD, new Int32Type()));
        fields.add(new Pair<>(CHUNK_SIZE_FIELD, new Int32Type()));
        fields.add(new Pair<>(MAX_CHUNKS_FIELD, new Int32Type()));
        fields.add(new Pair<>(BITMAP_BYTES_FIELD, new Int32Type()));
        fields.add(new Pair<>(RESERVED_FIELD, new BytesType(RESERVED.length)));
        SCHEMA = new StructType(fields);

        // Every chunk offset is derived from HEADER_SIZE; a schema edit that
        // changes the size would silently shift all existing data.
        if (SCHEMA.byteSize() != HEADER_SIZE) {
            throw new IllegalStateException("Header schema is " + SCHEMA.byteSize() + " bytes, expected " + HEADER_SIZE);
        }
    }

    final byte[] magic;
    final int version;
    final int chunkSize;
    final int maxChunks;
    final int bitmapBytes;
    final byte[] reserved;

    private NioFileHeader(byte[] magic, int version, int chunkSize, int maxChunks, int bitmapBytes, byte[] reserved) {
        this.magic = magic;
        this.version = version;
        this.chunkSize = chunkSize;
        this.maxChunks = maxChunks;
        this.bitmapBytes = bitmapBytes;
        this.reserved = reserved;
    }

    static NioFileHeader create(int chunkSize, int maxChunks) {
        if (maxChunks <= 0) throw new IllegalArgumentException("maxChunks must be positive");
        return new NioFileHeader(MAGIC.clone(), VERSION, chunkSize, maxChunks, bitmapBytesFor(maxChunks), RESERVED.clone());
    }

    static NioFileHeader fromBytes(byte[] bytes) {
        Map<String, Object> row = SCHEMA.fromBytes(bytes, 0);
        return new NioFileHeader(
                (byte[]) row.get(MAGIC_FIELD),
                (Integer) row.get(VERSION_FIELD),
                (Integer) row.get(CHUNK_SIZE_FIELD),
                (Integer) row.get(MAX_CHUNKS_FIELD),
                (Integer) row.get(BITMAP_BYTES_FIELD),
                (byte[]) row.get(RESERVED_FIELD)
        );
    }

    byte[] toBytes() {
        Map<String, Object> row = new HashMap<>();
        row.put(MAGIC_FIELD, magic);
        row.put(VERSION_FIELD, version);
        row.put(CHUNK_SIZE_FIELD, chunkSize);
        row.put(MAX_CHUNKS_FIELD, maxChunks);
        row.put(BITMAP_BYTES_FIELD, bitmapBytes);
        row.put(RESERVED_FIELD, reserved);
        return SCHEMA.toBytes(row);
    }

    /** First byte of the first chunk: header followed by the bitmap. */
    int dataStart() {
        return HEADER_SIZE + bitmapBytes;
    }

    /** Bitmap size for the given chunk count, padded so chunk offsets stay 8-byte aligned. */
    static int bitmapBytesFor(int maxChunks) {
        int bytesForBits = Math.ceilDiv(maxChunks, 8);          // 1 bit per chunk
        int paddedTo8 = Math.ceilDiv(bytesForBits, 8) * 8;      // keep chunk offsets 8-byte aligned
        return paddedTo8;
    }

    void validate() throws IOException {
        if (!Arrays.equals(MAGIC, magic)) {
            throw new IOException("Not a NanoDB file: bad magic");
        }
        if (version != VERSION) {
            throw new IOException("Unsupported NanoDB file version " + version + ", expected " + VERSION);
        }
        if (chunkSize < 4096) {
            throw new IOException("Corrupt NanoDB header: chunkSize " + chunkSize);
        }
        if (maxChunks <= 0) {
            throw new IOException("Corrupt NanoDB header: maxChunks " + maxChunks);
        }
        if (bitmapBytes != bitmapBytesFor(maxChunks)) {
            throw new IOException("Corrupt NanoDB header: bitmapBytes " + bitmapBytes
                    + ", expected " + bitmapBytesFor(maxChunks) + " for maxChunks " + maxChunks);
        }
    }
}
