package org.nanodb.internal.pager.v2.io;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.Collection;

import org.nanodb.internal.exception.NanoDBException;
import org.nanodb.internal.pager.exceptions.InvalidPageIdException;
import org.nanodb.internal.pager.exceptions.PagerIOException;
import org.nanodb.internal.pager.v2.Page;
import org.nanodb.internal.pager.v2.PageAllocator;
import org.nanodb.internal.pager.v2.PageHeader;
import org.nanodb.internal.pager.v2.Transaction;
import org.nanodb.internal.pager.v2.api.Pager;
import org.nanodb.utils.Closeables;
import org.nanodb.utils.NioUtil;

/**
 * Thin connector between the file, page cache, WAL, allocator and transactions.
 *
 * <p>{@link PageCache} owns the clean/dirty page sets, {@link SyncService} owns
 * the doublewrite/sync path, and {@link RecoveryService} rebuilds the data file
 * on open. PageIO only wires them together and exposes the {@link Pager} API.</p>
 */
public class PageIO implements Pager {
    private static final long MAX_WAL_SIZE = 16L * 1024 * 1024;

    /** underlying .db file */
    private final FileChannel file;
    private long fileSize;

    // PageHeader
    private PageHeader header;

    /** WAL log manager */
    private final WalWriter walWriter;

    private final PageCache cache = new PageCache();
    private final SyncService syncService;
    private final RecoveryService recoveryService;

    private PageAllocator allocator;

    /** The one active transaction, or null when writes go straight to this pager. */
    private Transaction activeTransaction;

    /** Allocator bitmap count when the root transaction began. */
    private int allocatorBitmapCount;

    private int pageSize;

    public PageIO(String filePath) throws IOException {
        this(filePath, 4096);
    }

    public PageIO(String filePath, int pageSize) throws IOException {
        FileChannel openedFile = null;
        WalWriter openedWal = null;

        try {
            openedFile = openLockedFile(filePath);
            file = openedFile;

            initializeHeader(pageSize);
            this.pageSize = header.getPageSize();

            DoubleWrite doubleWrite = new DoubleWrite(Paths.get(filePath + ".dblwr"), this.pageSize);
            openedWal = new WalWriter(Paths.get(filePath + ".wal"));
            walWriter = openedWal;

            syncService = new SyncService(file, this.pageSize, doubleWrite, walWriter, cache);
            recoveryService = new RecoveryService(file, this.pageSize, walWriter, syncService, cache);

            updateFileSize();
            recoveryService.recover();
            updateFileSize();

            // Allocation loads the bitmap pages, so it must run after recovery.
            this.allocator = new PageAllocator(this);
        } catch (IOException | RuntimeException e) {
            Closeables.closeAll(e, openedWal, openedFile);
            throw e;
        }
    }

    /** Opens the data file and takes the startup file lock. */
    private static FileChannel openLockedFile(String filePath) throws IOException {
        FileChannel opened = FileChannel.open(
                Paths.get(filePath),
                StandardOpenOption.CREATE,
                StandardOpenOption.READ,
                StandardOpenOption.WRITE
        );

        try {
            // The lock lives as long as the channel; close() releases it.
            if (opened.tryLock() == null) {
                throw new PagerIOException("Database is already open: " + filePath);
            }
        } catch (OverlappingFileLockException e) {
            Closeables.closeAll(e, opened);
            throw new PagerIOException("Database is already open: " + filePath, e);
        } catch (IOException | RuntimeException e) {
            Closeables.closeAll(e, opened);
            throw e;
        }

        return opened;
    }

    /** Reads an existing header, or creates the header for a new file. */
    private void initializeHeader(int pageSize) throws IOException {
        ByteBuffer headerBytes = readHeader();
        if (headerBytes == null) {
            header = new PageHeader(pageSize);
            writeHeader(header);
        } else {
            header = PageHeader.fromBytes(headerBytes);
        }
    }

    public PageHeader getHeader() { return header; }

    /** Caches file.size in order not to call OS every time */
    public void updateFileSize() throws IOException {
        fileSize = file.size();
    }

    /**
     * Records the page as a dirty page. <br>
     * If page caching later exists, need to remove the page from the cache too 
     * @param page - Page
     */
    public void markPending(Page page) {
        if (activeTransaction != null) {
            activeTransaction.markPending(page);
            return;
        }

        cache.markDirty(page);
    }

    /** Registers a transaction pager, or resumes it after a commit. */
    public void beginTransaction(Transaction transaction) {
        if (activeTransaction != null && activeTransaction != transaction) {
            throw new IllegalStateException("Another transaction is already open");
        }
        activeTransaction = transaction;
        allocatorBitmapCount = allocator.bitmapCount();
    }

    public void endTransaction(Transaction transaction) {
        if (activeTransaction == transaction) {
            activeTransaction = null;
        }
    }

    // =======================
    // Main Functions
    // =======================
    /** Reads a single page in the database.  <br>
     * A page generally comes from the file itself, but in certain cases it might be derived from another source: <br>
     *  - if the page has been written to (dirty): It will be read from the dirty page memory cache <br>
     *  - if the page doesn't exist (out of file): An in-memory page will be returned but db file will remain unchanged until a commit and sync is applied <br>
    */
    @Override
    public Page readPage(int id) {
        Page cached = cache.get(id);
        if (cached != null) {
            return cached.seek(0);
        }

        // Pages past the file end are zero-filled and only become durable on sync.
        if (pageOffset(id) >= fileSize) {
            return new Page(id, ByteBuffer.allocate(pageSize), this, true);
        }

        Page page = new Page(id, _readPage(id), this, false);
        cache.putClean(page);
        return page;
    }


    @Override
    public Page createPage() {
        return allocator.createPage();
    }

    @Override
    public void deletePage(int id) throws InvalidPageIdException {
        allocator.deletePage(id);
    }

    @Override
    public int getInitialPageId() {
        return allocator.getInitialPageId();
    }

    @Override
    public int getPageSize() {
        return pageSize;
    }

    @Override
    public Transaction begin() {
        if (activeTransaction == null) {
            new Transaction(this);
        }
        return activeTransaction;
    }

    /** Commits through the active transaction; there is nothing to commit otherwise. */
    @Override
    public void commit() {
        if (activeTransaction != null) {
            activeTransaction.commit();
        }
    }

    /** Commits only the transaction's pending pages, leaving unrelated dirty pages alone. */
    public void commit(Collection<Page> pendingPages) {
        if (pendingPages.isEmpty()) {
            return;
        }

        boolean checkpoint;
        try {
            walWriter.append(pendingPages);
            checkpoint = walWriter.size() >= MAX_WAL_SIZE;
        } catch (IOException e) {
            throw new PagerIOException("Failed to commit WAL", e);
        }

        for (Page page : pendingPages) {
            page.commit();
            cache.markDirty(page);
        }

        if (checkpoint) {
            syncInternal();
        }
    }

    /** Reverts the transaction's pages and drops bitmap pages it added. */
    public void rollback(Collection<Page> pendingPages) {
        for (Page page : pendingPages) {
            page.revert();
        }
        allocator.restoreBitmapCount(allocatorBitmapCount);
    }

    @Override
    public void rollback() {
        if (activeTransaction != null) {
            activeTransaction.rollback();
        }
    }

    /**
     * Writes every cached page in full and forces the data file. Call only
     * between transactions: writing a page that still belongs to an open
     * transaction would persist uncommitted bytes.
     *
     * <p>The dirty pages are first written as full images to a doublewrite file
     * and forced. Only then are they written to their real locations, so a torn
     * data page can be recovered from the doublewrite copy. The doublewrite file
     * is cleared after the data file is forced.</p>
     */
    @Override
    public void sync() {
        if (activeTransaction != null) {
            throw new IllegalStateException("Cannot sync while a transaction is open");
        }
        syncInternal();
    }

    private void syncInternal() {
        syncService.sync();

        try {
            updateFileSize();
        } catch (IOException e) {
            throw new PagerIOException("Failed to update file size", e);
        }
    }

    @Override
    public void close() {
        if (activeTransaction != null) {rollback();}
        sync();
        IOException failure = null;
        failure = Closeables.close(file, failure);
        failure = Closeables.close(walWriter, failure);

        if (failure != null) {
            throw new PagerIOException("Failed to close pager", failure);
        }
    }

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

}
