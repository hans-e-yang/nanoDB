package org.nanodb.internal.pager.v2.io;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.HashMap;
import java.util.Map;

import org.nanodb.internal.pager.v2.Page;
import org.nanodb.internal.pager.v2.PageHeader;
import org.nanodb.utils.NioUtil;

/**
 * Rebuilds the data file on open: doublewrite images first, then committed WAL
 * records on top. The result is written back before normal paging starts.
 */
public class RecoveryService {
    private final FileChannel file;
    private final int pageSize;
    private final WalWriter walWriter;
    private final SyncService syncService;
    private final PageCache cache;

    public RecoveryService(FileChannel file, int pageSize, WalWriter walWriter,
                           SyncService syncService, PageCache cache) {
        this.file = file;
        this.pageSize = pageSize;
        this.walWriter = walWriter;
        this.syncService = syncService;
        this.cache = cache;
    }

    public void recover() throws IOException {
        Map<Integer, Page> doublewritePages = syncService.readDoubleWrite();
        boolean hasDoubleWrite = !doublewritePages.isEmpty();
        Map<Integer, Page> recovered = new HashMap<>(doublewritePages);

        for (WalWriter.WalLog log : walWriter.read()) {
            for (WalWriter.WalPage walPage : log.pages()) {
                Page page = recovered.get(walPage.id());
                if (page == null) {
                    page = walPage.isVirtual()
                            ? new Page(walPage.id(), ByteBuffer.allocate(pageSize), null, true)
                            : readPage(walPage.id());
                    recovered.put(walPage.id(), page);
                }

                for (WalWriter.WalDiff diff : walPage.diffs()) {
                    page.writeBytes(diff.offset(), diff.data());
                }
            }
        }

        if (hasDoubleWrite) {
            for (Page page : recovered.values()) {
                NioUtil.writeFully(file, ByteBuffer.wrap(page.getData()), pageOffset(page.getId()));
            }
            file.force(true);
            syncService.clearJournal();
        } else if (!recovered.isEmpty()) {
            for (Page page : recovered.values()) {
                cache.markDirty(page);
            }
            syncService.sync();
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
