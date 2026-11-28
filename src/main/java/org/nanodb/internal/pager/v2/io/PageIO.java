package org.nanodb.internal.pager.v2.io;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.nanodb.internal.exception.NanoDBException;
import org.nanodb.internal.pager.exceptions.PagerIOException;
import org.nanodb.internal.pager.v2.Page;
import org.nanodb.internal.pager.v2.PageHeader;
import org.nanodb.utils.NioUtil;

/**
 * Performs the actual file I/O for {@link org.nanodb.internal.pager.v2.PageSystem}.
 *
 * <p>Writes land in the in-memory page buffer. {@link #commit()} appends each
 * page's merged byte-range diff to the WAL and forces it; {@link #sync()} later
 * writes the full pages to the data file. The WAL is always forced before any
 * data page is written, so recovery can redo a committed transaction.</p>
 */
public class PageIO implements AutoCloseable {
    /** underlying .db file */
    private final FileChannel file;
    private long fileSize;

    // PageHeader
    private PageHeader header;

    /** WAL log manager */
    private final WalWriter walWriter;

    /** In-memory dirty pages cache: pages whose changes are not on disk yet. */
    private final Map<Integer, Page> dirtyPages = new HashMap<>();

    private int pageSize;

    /** Returns the raw header bytes, or {@code null} when the file is new. */
    private ByteBuffer readHeader() throws IOException {
        long size = file.size();
        if (size == 0) {
            return null;
        }
        if (size < PageHeader.HEADER_SIZE) {
            throw new IOException("Truncated NanoDB file: " + size + " bytes is smaller than the header");
        }

        ByteBuffer buffer = ByteBuffer.allocate(PageHeader.HEADER_SIZE);
        NioUtil.readFully(file, buffer, 0);
        return buffer;
    }

    /** Writes the header directly */
    private void writeHeader(PageHeader pageHeader) throws IOException {
        var header = pageHeader.toBuffer();
        if (header.capacity() < PageHeader.HEADER_SIZE) {
            throw new IllegalArgumentException("Header must be " + PageHeader.HEADER_SIZE + " bytes");
        }

        NioUtil.writeFully(file, header.rewind(), fileSize);
        file.force(true); // the header has no WAL record; make it durable before pages reference it
        updateFileSize();
    }


    /**
     * Reads the page from the db file, wrapping it around NanoDB runtime exception
     * @param id - id of a page
     * @return
     * @throws NanoDBException - thrown when catastrophic failure of db file read
     */
    private ByteBuffer _readPage(int id) throws NanoDBException {
        try {
            return NioUtil.readFully(file, pageOffset(id), pageSize);
        } catch (IOException e) {
            throw new PagerIOException("Failed to read page " + id, e);
        }
    }

    /**
     * Returns Actual Byte offset of the db file given the page id
     * @param id - page id
     * @return - File byte offset
     */
    private long pageOffset(int id) {
        return (long) PageHeader.HEADER_SIZE + (long) id * pageSize;
    }

    public PageIO(String filePath, int pageSize) throws IOException {
        file = FileChannel.open(
                Paths.get(filePath),
                StandardOpenOption.CREATE,
                StandardOpenOption.READ,
                StandardOpenOption.WRITE
        );

        // Initialize the header
        ByteBuffer headerBytes = readHeader();
        if (headerBytes == null) writeHeader(new PageHeader(pageSize));
        else header = PageHeader.fromBytes(headerBytes);

        // Sets page size from header as source of truth
        this.pageSize = header.getPageSize();
            
        walWriter = new WalWriter(Paths.get(filePath + ".wal"));
        updateFileSize();
    }

    public PageHeader getHeader() { return header; }

    /** Caches file.size in order not to call OS every time */
    public void updateFileSize() throws IOException {fileSize = file.size();}

    /**
     * Records the page as a dirty page. <br>
     * If page caching later exists, need to remove the page from the cache too 
     * @param page - Page
     */
    public void markDirty(Page page) { dirtyPages.put(page.getId(), page); }

    // =======================
    // Main Functions
    // =======================
    /** Reads a single page in the database.  <br>
     * A page generally comes from the file itself, but in certain cases it might be derived from another source: <br>
     *  - if the page has been written to (dirty): It will be read from the dirty page memory cache <br>
     *  - if the page doesn't exist (out of file): An in-memory page will be returned but db file will remain unchanged until a commit and sync is applied <br>
    */
    public Page readPage(int id) {
        // Read the in memory page if exists (dirty page)
        Page dirty = dirtyPages.get(id);
        if (dirty != null) {
            return dirty.seek(0);
        }

        // Create a temporary, in memory page if id extends beyond file size
        // This is useful for creating new pages
        var offset = pageOffset(id);
        if (offset >= fileSize) {
            return new Page(id, ByteBuffer.allocate(pageSize), this, true);
        }


        // Otherwise read from the file directly
        return new Page(id, _readPage(id), this, false);
    }


    /**
     * Appends every page's unlogged diff ranges to the WAL and forces it.
     * Since the system is single threaded, no concurrent transactions can happen.
     * This commit will therefore push all dirty pages into the WAL.
     *
     * <p>No data page is written here: the pages stay in {@link #dirtyPages}
     * until {@link #sync()}. Ranges are cleared only after the force succeeds, so
     * a failed WAL write can simply be retried.</p>
     */
    public void commit() throws IOException {
        // wal will contain a single transaction.
        // the wal log will then return a nice LOG object for disaster recoveryi 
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

        // Clean the page diffs since they are recorded in the WAL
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
        if (startPosition < 0 || (long) startPosition + data.length > pageSize) {
            throw new IllegalArgumentException("Write outside page " + id);
        }
        write(pageOffset(id) + startPosition, data);
    }

    public void clearPage(int id) throws IOException {
        write(pageOffset(id), new byte[pageSize]);
    }

    public boolean hasPage(int id) throws IOException {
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

}
