package org.nanodb.internal.pager.v2.io;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.Collection;

import org.nanodb.DbSettings;
import org.nanodb.internal.exception.NanoDBException;
import org.nanodb.internal.pager.exceptions.InvalidPageIdException;
import org.nanodb.internal.pager.exceptions.PagerIOException;
import org.nanodb.internal.pager.v2.PageAllocator;
import org.nanodb.internal.pager.v2.PageHeader;
import org.nanodb.internal.pager.v2.Transaction;
import org.nanodb.internal.pager.v2.api.PageRecorder;
import org.nanodb.internal.pager.v2.api.Pager;
import org.nanodb.internal.pager.v2.Page;
import org.nanodb.utils.Closeables;
import org.nanodb.utils.NioUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Thin connector between the file, page cache, WAL, allocator and transactions.
 *
 * <p>{@link PageCache} owns the clean/dirty page sets, {@link SyncService} owns
 * the doublewrite/sync path, and {@link RecoveryService} rebuilds the data file
 * on open. PageIO wires them together, exposes the {@link Pager} API, and 
 * handles transactions (although {@link Transaction} holds the pending pages and transaction depth state).</p>
 */
public class PageIO implements Pager, PageRecorder {
    private static final Logger LOG = LoggerFactory.getLogger(PageIO.class);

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

    private final DbSettings settings;

    private PageAllocator allocator;

    /** The one active transaction, or null when writes go straight to this pager. */
    private Transaction transaction = new Transaction();
    /** Allocator bitmap count when the root transaction began. Tbh this should also better be in transaction. */
    private int allocatorBitmapCount;

    private int pageSize;

    public PageIO(String filePath) throws IOException {
        this(filePath, 4096);
    }

    public PageIO(String filePath, int pageSize) throws IOException {
        this(filePath, pageSize, DbSettings.DEFAULT_SETTINGS);
    }

    public PageIO(String filePath, int pageSize, DbSettings settings) throws IOException {
        FileChannel openedFile = null;
        WalWriter openedWal = null;
        this.settings = settings;

        LOG.info("Opening pager {} (pageSize={} bytes, fullDurability={})",
                filePath, pageSize, settings.fullDurability());

        try {
            openedFile = openLockedFile(filePath);
            file = openedFile;

            initializeHeader(pageSize);
            this.pageSize = header.getPageSize();

            DoubleWrite doubleWrite = new DoubleWrite(Paths.get(filePath + ".dblwr"), this.pageSize);
            openedWal = new WalWriter(Paths.get(filePath + ".wal"));
            walWriter = openedWal;

            syncService = new SyncService(file, this.pageSize, doubleWrite, walWriter, cache);
            recoveryService = new RecoveryService(file, this.pageSize, doubleWrite, walWriter, syncService, cache);

            updateFileSize();
            recoveryService.recover();
            updateFileSize();

            // Allocation loads the bitmap pages, so it must run after recovery.
            // Place it in a transaction so its bitmap writes are WAL-logged
            // and have a clean undo baseline.
            transaction(x -> this.allocator = new PageAllocator(this));

            LOG.info("Pager {} ready: data file is {} bytes", filePath, fileSize);
        } catch (IOException | RuntimeException e) {
            LOG.debug("Failed to open pager {}", filePath, e);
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
            LOG.debug("New database file; writing header with pageSize={}", pageSize);
            header = new PageHeader(pageSize);
            writeHeader(header);
        } else {
            header = PageHeader.fromBytes(headerBytes);
            LOG.debug("Read existing header: pageSize={}", header.getPageSize());
        }
    }

    public PageHeader getHeader() { return header; }

    /** Caches file.size in order not to call OS every time */
    public void updateFileSize() throws IOException {
        fileSize = file.size();
    }


    // =======================
    // Main Functions
    // =======================

    /**
     * Marks page as edited in the current transaction
     * @param page - Page
     */
    public void onWrite(org.nanodb.internal.pager.v2.api.Page page) {
        if (!transaction.isOngoing()) {
            throw new NanoDBException("Transaction must be on to write to disk!");
        }
        LOG.trace("Page {} marked as written", page.getId());
        transaction.markPage((Page) page);
    }

    /** Reads a single page in the database.  <br>
     * A page generally comes from the file itself, but in certain cases it might be derived from another source: <br>
     *  - if the page is written in the current transaction, but not yet persisted into WAL <br>
     *  - if the page has been written to (dirty): It will be read from the dirty page memory cache <br>
     *  - if the page doesn't exist (out of file): An in-memory page will be returned but db file will remain unchanged until a commit and sync is applied <br>
    */
    @Override
    public Page readPage(int id) {
        Page page = readPageIfAllocated(id);
        if (page == null) {
            throw new InvalidPageIdException("Page " + id + " is not allocated");
        }
        return page;
    }

    /**
     * Reads a page, or returns {@code null} when the id has not been created.
     * Internal scans such as bitmap loading use this instead of catching
     * {@link InvalidPageIdException} as control flow.
     */
    public Page readPageIfAllocated(int id) {
        // The allocator is null on setup and reading its own bitmap
        // pages, so that scan must bypass the allocation check.
        if (allocator != null && !allocator.isAllocated(id)) {
            LOG.trace("Page {} is unallocated", id);
            return null;
        }

        Page cached = transaction.getPage(id);
        if (cached == null) {cached = cache.get(id);}
        if (cached != null) {
            LOG.trace("Page {} served from cache", id);
            return cached.seek(0);
        }

        // Pages past the file end are zero-filled and only become durable on sync.
        if (pageOffset(id) >= fileSize) {
            LOG.trace("Page {} past end of file; returning a virtual zero-filled page", id);
            return createBlankPage(id);
        }

        LOG.trace("Page {} read from data file", id);
        Page page = new Page(id, _readPage(id), this, false);
        cache.putClean(page);
        return page;
    }

    /**
     * Returns a zero-filled virtual page that is not yet in the cache. The
     * allocator uses this for a bitmap page before its own bit is set.
     */
    public Page createBlankPage(int id) {
        return new Page(id, ByteBuffer.allocate(pageSize), this, true);
    }


    @Override
    public Page createPage() {
        Page page = allocator.createPage();
        LOG.trace("Created page {}", page.getId());
        return page;
    }

    @Override
    public void deletePage(int id) throws InvalidPageIdException {
        LOG.trace("Deleting page {}", id);
        allocator.deletePage(id);

        // A freed page must not keep being served from the clean cache. Dirty
        // pages stay cached because a rolled-back delete still needs them.
        cache.evictClean(id);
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
    public Pager begin() {
        if (!transaction.isOngoing()) {
            // The allocator is still bootstrapping during construction.
            allocatorBitmapCount = allocator == null ? 0 : allocator.bitmapCount();
        }
        transaction.begin();
        LOG.trace("Transaction began (depth={})", transaction.depth());
        return this;
    }

    /** Commits through the active transaction; there is nothing to commit otherwise. */
    @Override
    public void commit() {
        if (transaction.commit()) {
            LOG.debug("Committing outer transaction");
            commit(transaction.getAllPendingPages());
            transaction.end();
        } else {
            LOG.trace("Transaction depth decreased (depth={})", transaction.depth());
        }
    }

    /** Commits only the transaction's pending pages, leaving unrelated dirty pages alone. */
    public void commit(Collection<Page> pendingPages) {
        if (pendingPages.isEmpty()) {
            LOG.trace("Commit has no pending pages");
            return;
        }

        LOG.debug("Appending {} page(s) to WAL", pendingPages.size());

        boolean checkpoint;
        try {
            walWriter.append(pendingPages);
            if (settings.fullDurability()) {
                LOG.trace("Forcing WAL for full durability");
                walWriter.force();
            }
            checkpoint = walWriter.size() >= MAX_WAL_SIZE;
        } catch (IOException e) {
            throw new PagerIOException("Failed to commit WAL", e);
        }

        // after transactions are already persisted in WAL, no need for undolist in pages anymore
        for (Page page : pendingPages) {
            page.commit();
            cache.markDirty(page);
        }


        if (checkpoint) {
            LOG.debug("WAL reached {} bytes; checkpointing", MAX_WAL_SIZE);
            syncInternal();
        }
    }

    @Override
    public void rollback() {
        if (!transaction.isOngoing()) {
            return;
        }

        LOG.debug("Rolling back transaction; {} pending page(s)",
                transaction.getAllPendingPages().size());
        transaction.rollback();
        // The bitmap list lives in memory, so drop any bitmap pages the
        // transaction added after this snapshot.
        if (allocator != null) {
            allocator.restoreBitmapCount(allocatorBitmapCount);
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
        if (transaction.isOngoing()) {
            throw new IllegalStateException("Cannot sync while a transaction is open");
        }
        syncInternal();
    }

    private void syncInternal() {
        LOG.debug("Syncing pager");
        syncService.sync();

        try {
            updateFileSize();
        } catch (IOException e) {
            throw new PagerIOException("Failed to update file size", e);
        }
    }

    @Override
    public void close() {
        LOG.info("Closing pager");
        if (transaction.isOngoing()) {rollback();}
        sync();
        IOException failure = null;
        failure = Closeables.close(file, failure);
        failure = Closeables.close(walWriter, failure);

        if (failure != null) {
            throw new PagerIOException("Failed to close pager", failure);
        }
        LOG.debug("Pager closed");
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
