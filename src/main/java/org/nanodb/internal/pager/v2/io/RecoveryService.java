package org.nanodb.internal.pager.v2.io;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.nanodb.internal.pager.v2.Page;
import org.nanodb.internal.pager.v2.PageHeader;
import org.nanodb.utils.NioUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Rebuilds the data file on open: doublewrite images first, then committed WAL
 * records on top. The result is written back before normal paging starts.
 */
public class RecoveryService {
    private static final Logger LOG = LoggerFactory.getLogger(RecoveryService.class);

    private final FileChannel file;
    private final int pageSize;
    private final WalWriter walWriter;
    private final DoubleWrite dbWrite;
    private final SyncService syncService;
    private final PageCache cache;

    public RecoveryService(FileChannel file, int pageSize, DoubleWrite dbWrite,
                            WalWriter walWriter, SyncService syncService, PageCache cache) {
        this.file = file;
        this.pageSize = pageSize;
        this.walWriter = walWriter;
        this.dbWrite = dbWrite;
        this.syncService = syncService;
        this.cache = cache;
    }

    // Recovers the DB state from the doublewrite and WAL files
    public void recover() throws IOException {
        Map<Integer, Page> recovered = new HashMap<>(dbWrite.read());
        boolean hasDoubleWrite = !recovered.isEmpty();

        List<WalWriter.WalLog> logs = walWriter.read();
        LOG.debug("Recovery start: {} doublewrite page(s), {} WAL record(s)",
                recovered.size(), logs.size());

        // Loop over the WAL logs and apply all the logs
        // Since applying all the logs to the newer Doublewrite page will be idempotent, rewriting to doublewrite page doesn't affect the data
        for (WalWriter.WalLog log : logs) {
            LOG.trace("Replaying WAL record with {} page(s)", log.pages().size());
            for (WalWriter.WalPage walPage : log.pages()) {
                Page page = recovered.get(walPage.id());

                if (page == null) {
                    // Virtual page optimization: new pages have a base value of all zeros
                    page = walPage.isVirtual()
                            ? new Page(walPage.id(), ByteBuffer.allocate(pageSize), null, true)
                            : readPage(walPage.id());
                    recovered.put(walPage.id(), page);

                }
                // Apply all the diffs into the page
                for (WalWriter.WalDiff diff : walPage.diffs()) {
                    page.writeBytes(diff.offset(), diff.data());
                }
            }
        }

        if (hasDoubleWrite) {
            // No need to rewrite doublewrite again if it has been persisted
            // Db is already protected from torn page 
            LOG.info("Recovered {} page(s) from doublewrite + WAL; rewriting data file",
                    recovered.size());
            for (Page page : recovered.values()) {
                NioUtil.writeFully(file, page.getBuffer().clear(), pageOffset(page.getId()));
            }
            file.force(true);
            syncService.clearJournal();
        } else if (!recovered.isEmpty()) {
            LOG.info("Replayed {} page(s) from WAL; syncing through the normal path",
                    recovered.size());
            // Otherwise, after we recreate the in-memory state, go through the normal sync path
            for (Page page : recovered.values()) {
                cache.markDirty(page);
            }
            syncService.sync();

            // The recovered pages were built without a PageRecorder and still
            // carry their replay undo. They are durable now, so drop them: the
            // next read rebuilds a normal cached page (recorder and undo
            // baseline included) from the data file.
            cache.evictAll(recovered.keySet());
        } else {
            LOG.debug("Recovery complete: no doublewrite or WAL data to replay");
        }
    }

    private Page readPage(int id) throws IOException {
        if (pageOffset(id) >= file.size()) {
            return new Page(id, ByteBuffer.allocate(pageSize), null, true);
        }
        return new Page(id, NioUtil.readFully(file, pageOffset(id), pageSize), null, false);
    }

    private long pageOffset(int id) {
        return (long) PageHeader.HEADER_SIZE + (long) id * pageSize;
    }
}
