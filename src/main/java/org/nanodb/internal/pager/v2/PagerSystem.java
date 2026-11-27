package org.nanodb.internal.pager.v2;

import java.io.IOException;
import java.nio.ByteBuffer;

import org.nanodb.internal.pager.Page;
import org.nanodb.internal.pager.Pager;
import org.nanodb.internal.pager.exceptions.InvalidPageIdException;
import org.nanodb.internal.pager.exceptions.PageDataTooLargeException;
import org.nanodb.internal.pager.exceptions.PagePositionOutOfBoundsException;
import org.nanodb.internal.pager.exceptions.PagerIOException;
import org.nanodb.internal.pager.v2.io.PageIO;

/**
 * Pager service: thin coordination of {@link PageIO}, {@link PagerHeader},
 * and allocation. All file access belongs to {@link PageIO}.
 *
 * <p>Writes land in the page's in-memory buffer. {@link PageIO#commit()} records
 * the accumulated byte-range diffs in the WAL; {@link PageIO#sync()} writes the
 * full pages back to the data file.</p>
 */
public class PagerSystem extends Pager {
    private final PageIO reader;
    private final PagerAllocator alloc;
    private PagerHeader header;

    public PagerSystem(String filePath, int pageSize) throws IOException {
        super(pageSize);

        reader = new PageIO(filePath);
        try {
            // Link the headers with the page reader
            ByteBuffer headerBytes = reader.readHeader();
            if (headerBytes == null) {
                header = new PagerHeader(pageSize);
                reader.writeHeader(header.toBuffer());
            } else {
                header = PagerHeader.fromBytes(headerBytes);
            }

            // Sets page size from header as source of truth
            this.pageSize = header.getPageSize();
            reader.setPageSize(this.pageSize);
            alloc = new PagerAllocator(this);
        } catch (IOException | RuntimeException e) {
            try {
                reader.close();
            } catch (IOException ignored) {
                // the original failure is what matters
            }
            throw e;
        }
    }

    boolean hasPage(int id) {
        try {
            return reader.hasPage(id);
        } catch (IOException e) {
            throw new PagerIOException("Failed to check page " + id, e);
        }
    }

    boolean isLoaded(int id) {
        return reader.isLoaded(id);
    }

    /** Creates an in-memory zero page and marks it dirty so it reaches the data file on sync. */
    Page newPage(int id) {
        Page page = new Page(id, ByteBuffer.allocate(pageSize), reader);
        reader.markDirty(page);
        return page;
    }

    Page readOrCreatePage(int id) {
        if (reader.isLoaded(id) || hasPage(id)) {
            return readPage(id);
        }
        return newPage(id);
    }

    PagerAllocator allocator() {
        return alloc;
    }

    @Override
    public byte[] getPage(int id) throws InvalidPageIdException {
        return readPage(id).getData();
    }

    @Override
    public Page readPage(int id) throws InvalidPageIdException {
        if (id < 0) throw new InvalidPageIdException("Page IDs cannot be negative.");

        try {
            return reader.readPage(id);
        } catch (IOException e) {
            throw new PagerIOException("Failed to read page " + id, e);
        }
    }

    @Override
    public int createNewPage() {
        return alloc.createPage();
    }

    @Override
    public void deletePage(int id) throws InvalidPageIdException {
        alloc.deletePage(id);
    }

    @Override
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

    @Override
    public void updatePage(Page page) {
        reader.markDirty(page);
    }

    @Override
    public int getInitialPageId() {
        return alloc.getInitialPageId();
    }

    @Override
    public void commit() throws IOException {
        reader.commit();
    }

    @Override
    public void close() throws IOException {
        try {
            reader.commit();
            reader.sync();
        } finally {
            reader.close();
        }
    }
}
