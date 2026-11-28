package org.nanodb.internal.pager.v2.io;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.zip.CRC32;

/**
 * Append-only redo log of page byte-range diffs.
 *
 * <p>It is only written by {@link PageIO#commit()}, so every complete record is a
 * committed transaction. The records are variable length consisting of the following fields:</p>
 *
 * <pre>
 * u32 pagesCount
 * pages[] variable length page diffs
 * u32 crc32       over txn, pageId, diffsLen and every diff entry
 * </pre>
 * 
 * Each page consists of the following items:
 * <pre>
 * u32 pageCount
 * boolean fullPage
 * u32 diffsCount
 * diffs[] variable length page diffs
 * where diffs are repeated: u32 offset u32 length bytes[] value
 * </pre>
 *
 * <p>The CRC covers the transaction, page id and lengths too, not just the page
 * bytes, so a zero-filled tail cannot parse as a valid record.</p>
 */
public class WalWriter implements AutoCloseable {
    /** totalLen + txn + pageId + diffsLen + crc. */
    private static final int HEADER_SIZE =
            Integer.BYTES + Long.BYTES + 2 * Integer.BYTES + Integer.BYTES;

    private final FileChannel file;

    public WalWriter(Path path) throws IOException {
        file = FileChannel.open(path,
                StandardOpenOption.CREATE,
                StandardOpenOption.READ,
                StandardOpenOption.WRITE);
        file.position(file.size());
    }

    /**
     * Appends one page's merged diff ranges. The bytes are read straight from
     * {@code page}, so no {@code byte[]} copy is made.
     */
    public void append(long txn, int pageId, ByteBuffer page, List<int[]> ranges) throws IOException {
        int diffsLen = 0;
        for (int[] range : ranges) {
            diffsLen += 2 * Integer.BYTES + (range[1] - range[0]);
        }

        ByteBuffer header = ByteBuffer.allocate(HEADER_SIZE);
        header.putInt(HEADER_SIZE + diffsLen);
        header.putLong(txn);
        header.putInt(pageId);
        header.putInt(diffsLen);
        header.putInt(0);                                        // crc placeholder
        header.flip();

        CRC32 crc = new CRC32();
        crc.update(header.duplicate()
                .position(Integer.BYTES)
                .limit(HEADER_SIZE - Integer.BYTES));
        for (int[] range : ranges) {
            int len = range[1] - range[0];
            crc.update(diffHeader(range[0], len));
            crc.update(page.slice(range[0], len));
        }
        header.putInt(HEADER_SIZE - Integer.BYTES, (int) crc.getValue());

        writeFully(header);
        for (int[] range : ranges) {
            int len = range[1] - range[0];
            writeFully(diffHeader(range[0], len));
            writeFully(page.slice(range[0], len));
        }
    }

    /** Makes every record appended so far durable. */
    public void force() throws IOException {
        file.force(false);
    }

    @Override
    public void close() throws IOException {
        file.close();
    }

    private static ByteBuffer diffHeader(int offset, int len) {
        return ByteBuffer.allocate(2 * Integer.BYTES).putInt(offset).putInt(len).flip();
    }

    private void writeFully(ByteBuffer data) throws IOException {
        while (data.hasRemaining()) {
            file.write(data);
        }
    }
}
