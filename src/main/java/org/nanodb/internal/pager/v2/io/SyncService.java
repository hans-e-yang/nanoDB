package org.nanodb.internal.pager.v2.io;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.List;

import org.nanodb.internal.pager.exceptions.PagerIOException;
import org.nanodb.internal.pager.v2.Page;
import org.nanodb.internal.pager.v2.PageHeader;
import org.nanodb.utils.NioUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Syncs current changes into the underlying DB file.
 * Writes dirty pages to the data file through the doublewrite file, then moves
 * them to the clean cache and truncates the WAL.
 */
public class SyncService {
    private static final Logger LOG = LoggerFactory.getLogger(SyncService.class);

    private final FileChannel file;
    private final int pageSize;
    private final DoubleWrite doubleWrite;
    private final WalWriter walWriter;
    private final PageCache cache;

    public SyncService(FileChannel file, int pageSize, DoubleWrite doubleWrite,
                       WalWriter walWriter, PageCache cache) {
        this.file = file;
        this.pageSize = pageSize;
        this.doubleWrite = doubleWrite;
        this.walWriter = walWriter;
        this.cache = cache;
    }

    /** 
     * Syncs all dirty pages in memory into disk.
     * The dirty pages are the most recent version of the page, 
     * meanwhile the WAL holds the transaction logs of differences from the page in the db with the current version.
     */ 
    public void sync() {
        if (!cache.hasDirty()) {
            LOG.trace("Sync skipped: no dirty pages");
            return;
        }

        int pageCount = cache.dirtyPages().size();
        LOG.debug("Syncing {} dirty page(s) through doublewrite", pageCount);

        try {
            // Persist the WAL and write the doublewrite
            walWriter.force();
            doubleWrite.write(cache.dirtyPages());

            // Write all the pages into disk
            for (Page page : cache.dirtyPages()) {
                ByteBuffer pageData = page.getBuffer().duplicate().clear();
                NioUtil.writeFully(file, pageData, pageOffset(page.getId()));
            }
            file.force(true);

            LOG.debug("Data file forced; clearing WAL and doublewrite");
            clearJournal();
        } catch (IOException e) {
            throw new PagerIOException("Failed to sync pages", e);
        }

        cache.dirtyToClean();
        LOG.debug("Sync complete ({} page(s))", pageCount);
    }

    void clearJournal() throws IOException {
        LOG.trace("Clearing doublewrite and truncating WAL");
        doubleWrite.write(List.of());
        walWriter.truncate();
    }

    private long pageOffset(int id) {
        return (long) PageHeader.HEADER_SIZE + (long) id * pageSize;
    }
}
