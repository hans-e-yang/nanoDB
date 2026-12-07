package org.nanodb.internal.pager.v2.io;

import java.io.IOException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.zip.CRC32;

import org.nanodb.internal.pager.v2.Page;
import org.nanodb.utils.NioUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Append-only redo log of page byte-range diffs.
 *
 * <p>One call to {@link #append(Collection)} writes one transaction record.</p>
 *
 * <p>The record is built in one reusable direct buffer and written with a
 * single {@link FileChannel#write(ByteBuffer)}. The buffer grows when a
 * transaction does not fit, so large transactions still produce one write.</p>
 *
 * <p>Record layout, big-endian:</p>
 *
 * <pre>
 * u32 pagesCount
 * pages[]:
 *   u32 pageId
 *   u8  isVirtual
 *   u32 diffsCount
 *   diffs[]:
 *     u32 offset
 *     u32 length
 *     u8[length] value
 * u32 crc32       over pagesCount and every page/diff entry
 * </pre>
 *
 * <p>New pages are zero-filled in memory by {@link PageIO}, so virtual pages
 * use the same diff format as every other page.</p>
 *
 * <p>{@link #read()} maps the WAL and parses it into {@link WalLog} objects; it
 * stops at the first missing CRC or CRC mismatch, so a torn tail is ignored.</p>
 */
public class WalWriter implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(WalWriter.class);

    private static final int INITIAL_BUFFER_SIZE = 64 * 1024;

    private final Path path;
    private final FileChannel file;
    
    // Buffer-vector allocated directly to OS for faster writes
    private ByteBuffer buffer = ByteBuffer.allocateDirect(INITIAL_BUFFER_SIZE);

    public WalWriter(Path path) throws IOException {
        this.path = path;
        file = FileChannel.open(path,
                StandardOpenOption.CREATE,
                StandardOpenOption.READ,
                StandardOpenOption.WRITE);
        LOG.debug("Opened WAL {} ({} bytes)", path, file.size());
    }

    /** Appends one transaction record containing every page diff. */
    public void append(Collection<Page> pages) throws IOException {
        long recordStart = file.size();
        buffer.clear();

        LOG.debug("Appending WAL record: {} page(s) at offset {}", pages.size(), recordStart);

        // Start the WAL log writing process
        try {
            
            // Page Size
            putInt(pages.size());

            for (Page page : pages) {
                // Each page consists of: ID - DiffCount - Diffs
                List<int[]> ranges = page.mergedPending();

                LOG.trace("WAL page {}: {} diff(s), virtual={}",
                        page.getId(), ranges.size(), page.isVirtual());

                putInt(page.getId());
                putByte((byte) (page.isVirtual() ? 1 : 0));
                putInt(ranges.size());

                for (int[] range : ranges) {
                    // Diff consists of: Offset - Length - bytes
                    int offset = range[0];
                    int length = range[1] - range[0];

                    putInt(offset);
                    putInt(length);
                    putBytes(page.getBuffer(), offset, length);
                }
            }

            putInt(computeCrc());
            buffer.flip();
            int recordSize = buffer.remaining();
            NioUtil.writeFully(file, buffer, recordStart);
            LOG.debug("Wrote {} byte(s) to WAL at offset {}", recordSize, recordStart);
        } catch (IOException | RuntimeException e) {
            LOG.warn("Failed to append WAL record at offset {}; truncating", recordStart, e);
            try {
                file.truncate(recordStart);
            } catch (IOException truncateFailure) {
                e.addSuppressed(truncateFailure);
            }
            throw e;
        } finally {
            buffer.clear();
        }
    }

    /** Makes the WAL durable. PageIO decides when to call this. */
    public void force() throws IOException {
        LOG.trace("Forcing WAL {}", path);
        file.force(true);
    }

    /** Current WAL size in bytes. */
    public long size() throws IOException {
        return file.size();
    }

    /** Drops every WAL record. Safe only after the data file is durable. */
    public void truncate() throws IOException {
        long size = file.size();
        file.truncate(0);
        file.position(0);
        LOG.debug("Truncated WAL {} ({} bytes)", path, size);
    }

    /**
     * Parses every complete transaction, stopping at the first broken one.
     * Recovery-only: the WAL is mapped and read once, not on the write path.
     */
    public List<WalLog> read() throws IOException {
        long size = file.size();
        if (size == 0) {
            LOG.debug("WAL {} is empty", path);
            return List.of();
        }

        // shortcut: the WAL must fit in one mapped region; segment it once it can exceed 2 GB.
        ByteBuffer data = file.map(FileChannel.MapMode.READ_ONLY, 0, size);
        List<WalLog> logs = new ArrayList<>();

        while (data.hasRemaining()) {
            ByteBuffer view = data.duplicate();
            WalLog log = readLog(view);
            if (log == null) {
                LOG.debug("Stopped WAL replay at offset {} (incomplete or bad CRC)", data.position());
                break;
            }
            data.position(view.position());
            logs.add(log);
        }

        LOG.debug("Read {} WAL record(s) from {} bytes at {}", logs.size(), size, path);
        return logs;
    }

    /** Returns null when the record is incomplete or its CRC does not match. */
    private static WalLog readLog(ByteBuffer view) {
        int recordStart = view.position();

        try {
            int pagesCount = view.getInt();
            if (pagesCount < 0 || pagesCount > view.remaining() / 9) {
                return null;
            }

            List<WalPage> pages = new ArrayList<>(pagesCount);

            for (int i = 0; i < pagesCount; i++) {
                int pageId = view.getInt();
                boolean isVirtual = view.get() != 0;
                int diffsCount = view.getInt();
                if (diffsCount < 0 || diffsCount > view.remaining() / 8) {
                    return null;
                }

                List<WalDiff> diffs = new ArrayList<>(diffsCount);

                for (int j = 0; j < diffsCount; j++) {
                    int offset = view.getInt();
                    int length = view.getInt();
                    if (length < 0 || length > view.remaining()) {
                        return null;
                    }

                    byte[] value = new byte[length];
                    view.get(value);
                    diffs.add(new WalDiff(offset, value));
                }

                pages.add(new WalPage(pageId, isVirtual, diffs));
            }

            int crcPosition = view.position();
            int storedCrc = view.getInt();

            CRC32 crc = new CRC32();
            crc.update(view.duplicate().position(recordStart).limit(crcPosition));
            if ((int) crc.getValue() != storedCrc) {
                return null;
            }

            return new WalLog(pages);
        } catch (BufferUnderflowException | IllegalArgumentException e) {
            return null;
        }
    }

    private int computeCrc() {
        CRC32 crc = new CRC32();
        ByteBuffer view = buffer.duplicate();
        view.flip();
        crc.update(view);
        return (int) crc.getValue();
    }

    private void putInt(int value) {
        ensureCapacity(Integer.BYTES);
        buffer.putInt(value);
    }

    private void putByte(byte value) {
        ensureCapacity(1);
        buffer.put(value);
    }

    private void putBytes(ByteBuffer source, int offset, int length) {
        ensureCapacity(length);

        if (source.hasArray()) {
            buffer.put(source.array(), source.arrayOffset() + offset, length);
        } else {
            ByteBuffer slice = source.duplicate();
            slice.position(offset).limit(offset + length);
            buffer.put(slice);
        }
    }

    private void ensureCapacity(int extra) {
        if (buffer.remaining() >= extra) {
            return;
        }

        long needed = (long) buffer.position() + extra;
        if (needed > Integer.MAX_VALUE) {
            throw new IllegalStateException("WAL transaction too large");
        }

        int capacity = buffer.capacity();
        while (capacity < needed) {
            capacity = capacity > Integer.MAX_VALUE / 2 ? Integer.MAX_VALUE : capacity * 2;
        }

        ByteBuffer grown = ByteBuffer.allocateDirect(capacity);
        buffer.flip();
        grown.put(buffer);
        buffer = grown;
    }

    @Override
    public void close() throws IOException {
        LOG.debug("Closing WAL {}", path);
        file.close();
    }

    public record WalLog(List<WalPage> pages) {
    }

    public record WalPage(int id, boolean isVirtual, List<WalDiff> diffs) {
    }

    public record WalDiff(int offset, byte[] data) {
    }
}
