package org.nanodb.internal.pager.v2.io;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.List;
import java.util.Map;

import org.nanodb.internal.pager.exceptions.PagerIOException;
import org.nanodb.internal.pager.v2.Page;
import org.nanodb.internal.pager.v2.PageHeader;
import org.nanodb.utils.NioUtil;

/**
 * Writes dirty pages to the data file through the doublewrite file, then moves
 * them to the clean cache and truncates the WAL.
 */
public class SyncService {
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

    public void sync() {
        if (!cache.hasDirty()) {
            return;
        }

        try {
            walWriter.force();
            doubleWrite.write(cache.dirtyPages());

            for (Page page : cache.dirtyPages()) {
                ByteBuffer pageData = page.getBuffer().duplicate().clear();
                pageData.limit(pageSize);
                NioUtil.writeFully(file, pageData, pageOffset(page.getId()));
            }
            file.force(true);

            doubleWrite.write(List.of());
            walWriter.truncate();
        } catch (IOException e) {
            throw new PagerIOException("Failed to sync pages", e);
        }

        for (Page page : cache.dirtyPages()) {
            page.commit();
        }
        cache.dirtyToClean();
    }

    Map<Integer, Page> readDoubleWrite() throws IOException {
        return doubleWrite.read();
    }

    void clearJournal() throws IOException {
        doubleWrite.write(List.of());
        walWriter.truncate();
    }

    private long pageOffset(int id) {
        return (long) PageHeader.HEADER_SIZE + (long) id * pageSize;
    }
}
