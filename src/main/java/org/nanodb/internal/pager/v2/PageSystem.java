package org.nanodb.internal.pager.v2;

import java.io.IOException;

import org.nanodb.internal.pager.exceptions.InvalidPageIdException;
import org.nanodb.internal.pager.exceptions.PageDataTooLargeException;
import org.nanodb.internal.pager.exceptions.PagePositionOutOfBoundsException;
import org.nanodb.internal.pager.v2.io.PageIO;

/**
 * Pager service: thin coordination of {@link PageIO}, {@link PageHeader},
 * and allocation. All file access belongs to {@link PageIO}.
 *
 * <p>Writes land in the page's in-memory buffer. {@link PageIO#commit()} records
 * the accumulated byte-range diffs in the WAL; {@link PageIO#sync()} writes the
 * full pages back to the data file.</p>
 */
public class PageSystem {
    private final PageIO reader;
    private final PagerAllocator alloc;
    private PageHeader header;
    private int pageSize;

    public PageSystem(String filePath, int pageSize) throws IOException {
        PageIO tmpreader = null;
        try {
            tmpreader = new PageIO(filePath, pageSize);
            header = tmpreader.getHeader();
            this.pageSize = header.getPageSize();
            alloc = new PagerAllocator(tmpreader);
            reader = tmpreader;
        } catch (IOException | RuntimeException e) {
            try {
                if (tmpreader != null) tmpreader.close();
            } catch (IOException ignored) {
                // the original failure is what matters
            }
            throw e;
        }
    }

    boolean isLoaded(int id) {
        return reader.isLoaded(id);
    }

    PagerAllocator allocator() {
        return alloc;
    }

    public byte[] getPage(int id) throws InvalidPageIdException {
        return readPage(id).getData();
    }

    /** Calls underlying PagerIO readpage {@link PageIO#readPage(int)} */
    public Page readPage(int id) throws InvalidPageIdException {
        if (id < 0) throw new InvalidPageIdException("Page IDs cannot be negative.");

        return reader.readPage(id);
    }

    public int createNewPage() {
        return alloc.createPage();
    }

    public void deletePage(int id) throws InvalidPageIdException {
        alloc.deletePage(id);
    }

    public void updatePage(int id, int startPosition, byte[] data)
            throws InvalidPageIdException, PagePositionOutOfBoundsException, PageDataTooLargeException {
        if (startPosition < 0 || startPosition >= pageSize) {
            throw new PagePositionOutOfBoundsException("StartPosition is outside of page bounds.");
        }
        if ((long) startPosition + data.length > pageSize) {
            throw new PageDataTooLargeException("Data given writes over the page end.");
        }

        readPage(id).seek(startPosition).writeBytes(data);
    }

    public void updatePage(Page page) {
        reader.markDirty(page);
    }

    public int getInitialPageId() {
        return alloc.getInitialPageId();
    }

    public void commit() throws IOException {
        reader.commit();
    }

    public void close() throws IOException {
        try {
            reader.commit();
            reader.sync();
        } finally {
            reader.close();
        }
    }
}
