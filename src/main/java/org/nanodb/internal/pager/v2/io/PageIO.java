package org.nanodb.internal.pager.v2.io;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.nanodb.internal.pager.Page;
import org.nanodb.internal.pager.v2.PagerHeader;
import org.nanodb.utils.NioUtil;

/**
 * Performs the actual file I/O for {@link org.nanodb.internal.pager.v2.PagerSystem}.
 *
 * <p>Writes land in the in-memory page buffer. {@link #commit()} appends each
 * page's merged byte-range diff to the WAL and forces it; {@link #sync()} later
 * writes the full pages to the data file. The WAL is always forced before any
 * data page is written, so recovery can redo a committed transaction.</p>
 */
public class PageIO implements AutoCloseable {
    /** underlying .db file */
    private final FileChannel file;

    /** WAL log manager */
    private final WalWriter walWriter;

    /** In-memory dirty pages cache: pages whose changes are not on disk yet. */
    private final Map<Integer, Page> dirtyPages = new HashMap<>();

    /**
     * Next WAL transaction id. Not persisted yet: recovery/truncation is not
     * implemented, so ids restart at 0 when the pager is reopened.
     */
    private long nextTxn = 0;

    private int pageSize;

    public PageIO(String filePath) throws IOException {
        file = FileChannel.open(
                Paths.get(filePath),
                StandardOpenOption.CREATE,
                StandardOpenOption.READ,
                StandardOpenOption.WRITE
        );
        walWriter = new WalWriter(Paths.get(filePath + ".wal"));
    }

    /** Returns the raw header bytes, or {@code null} when the file is new. */
    public ByteBuffer readHeader() throws IOException {
        long size = file.size();
        if (size == 0) {
            return null;
        }
        if (size < PagerHeader.HEADER_SIZE) {
            throw new IOException("Truncated NanoDB file: " + size + " bytes is smaller than the header");
        }

        ByteBuffer buffer = ByteBuffer.allocate(PagerHeader.HEADER_SIZE);
        NioUtil.readFully(file, buffer, 0);
        return buffer;
    }

    /** Writes the header through the same path as page writes. */
    public void writeHeader(ByteBuffer header) throws IOException {
        if (header.capacity() < PagerHeader.HEADER_SIZE) {
            throw new IllegalArgumentException("Header must be " + PagerHeader.HEADER_SIZE + " bytes");
        }

        ByteBuffer out = header.duplicate();
        out.position(0);
        out.limit(PagerHeader.HEADER_SIZE);
        write(0, out);
        file.force(true); // the header has no WAL record; make it durable before pages reference it
    }

    public void setPageSize(int pageSize) {
        if (pageSize < 4096) {
            throw new IllegalArgumentException("pageSize must be at least 4096");
        }
        this.pageSize = pageSize;
    }

    public Page readPage(int id) throws IOException {
        // Read the in memory page if exists (dirty page)
        Page dirty = dirtyPages.get(id);
        if (dirty != null) {
            return dirty.seek(0);
        }

        // Otherwise read from the file directly
        requirePageSize();
        return new Page(id, NioUtil.readFully(file, pageOffset(id), pageSize), this);
    }

    public void markDirty(Page page) {
        dirtyPages.put(page.getId(), page);
    }

    public boolean isLoaded(int id) {
        return dirtyPages.containsKey(id);
    }

    public void clearDirty(int id) {
        dirtyPages.remove(id);
    }

    /**
     * Appends every page's unlogged diff ranges to the WAL and forces it.
     *
     * <p>No data page is written here: the pages stay in {@link #dirtyPages}
     * until {@link #sync()}. Ranges are cleared only after the force succeeds, so
     * a failed WAL write can simply be retried.</p>
     */
    public void commit() throws IOException {
        long txn = ++nextTxn;
        boolean wrote = false;
        for (Page page : dirtyPages.values()) {
            List<int[]> ranges = page.mergedDirty();
            if (ranges.isEmpty()) {
                continue;
            }
            walWriter.append(txn, page.getId(), page.getBuffer(), ranges);
            wrote = true;
        }
        if (!wrote) {
            return;
        }

        walWriter.force();
        for (Page page : dirtyPages.values()) {
            page.clearDirty();
        }
    }

    /**
     * Writes every cached page in full and forces the data file. Call only
     * between transactions: writing a page that still belongs to an open
     * transaction would persist uncommitted bytes.
     */
    public void sync() throws IOException {
        for (Page page : dirtyPages.values()) {
            write(pageOffset(page.getId()), page.getBuffer().duplicate().clear());
        }
        file.force(true);
        dirtyPages.clear();
    }

    public void writePage(int id, byte[] data) throws IOException {
        writePage(id, 0, data);
    }

    public void writePage(int id, int startPosition, byte[] data) throws IOException {
        requirePageSize();
        if (startPosition < 0 || (long) startPosition + data.length > pageSize) {
            throw new IllegalArgumentException("Write outside page " + id);
        }
        write(pageOffset(id) + startPosition, data);
    }

    public void clearPage(int id) throws IOException {
        requirePageSize();
        write(pageOffset(id), new byte[pageSize]);
    }

    public boolean hasPage(int id) throws IOException {
        requirePageSize();
        return file.size() >= pageOffset(id) + pageSize;
    }

    @Override
    public void close() throws IOException {
        try {
            file.close();
        } finally {
            walWriter.close();
        }
    }

    private long pageOffset(int id) {
        return (long) PagerHeader.HEADER_SIZE + (long) id * pageSize;
    }

    private void requirePageSize() {
        if (pageSize == 0) {
            throw new IllegalStateException("pageSize has not been configured");
        }
    }

    private void write(long offset, byte[] data) throws IOException {
        write(offset, ByteBuffer.wrap(data));
    }

    private void write(long offset, ByteBuffer data) throws IOException {
        NioUtil.writeFully(file, data, offset);
    }
}
