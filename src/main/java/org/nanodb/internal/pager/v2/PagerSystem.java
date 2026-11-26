package org.nanodb.internal.pager.v2;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.Map;

import org.nanodb.internal.pager.Page;
import org.nanodb.internal.pager.Pager;
import org.nanodb.internal.pager.exceptions.InvalidPageIdException;
import org.nanodb.internal.pager.exceptions.PageDataTooLargeException;
import org.nanodb.internal.pager.exceptions.PagePositionOutOfBoundsException;
import org.nanodb.internal.pager.exceptions.PagerIOException;
import org.nanodb.utils.NioUtil;

/**
 * Pager system v2: 
 */
public class PagerSystem extends Pager {
    private final FileChannel file;
    private PagerAllocator alloc;
    private PagerReader read;
    private PagerHeader header;

    private Map<Integer, Page> dirtyPages = new HashMap<>();

    
    public PagerSystem(String filePath, int pageSize) throws IOException {
        super(pageSize);

        file = FileChannel.open(
            Paths.get(filePath),
            StandardOpenOption.CREATE,
            StandardOpenOption.READ,
            StandardOpenOption.WRITE
        );

        header = PagerHeader.initialize(file, pageSize);
        this.pageSize = header.getPageSize();
    }

    private long toFileOffset(int id) {
        // Includes header and bitmap.
        return (long) PagerHeader.HEADER_SIZE + (long) id * pageSize;
    }

    private Page loadFromFile(int id) throws InvalidPageIdException {
        try {
            var buffer = NioUtil.readFully(file, toFileOffset(id), pageSize);
            return new Page(id, buffer);
        } catch (IOException e) {
            throw new PagerIOException("Failed to read page " + id, e);
        }
    }
    

    @Override
    public byte[] getPage(int id) throws InvalidPageIdException {
        return readPage(id).getData();
    }

    @Override
    public Page readPage(int id) throws InvalidPageIdException {
        if (id < 0) throw new InvalidPageIdException("Page IDs cannot be negative.");
        Page dirty = dirtyPages.get(id);
        if (dirty != null) {
            return dirty.seek(0);
        }

        return loadFromFile(id);
    }

    @Override
    public int createNewPage() {
        // TODO Auto-generated method stub
        throw new UnsupportedOperationException("Unimplemented method 'createNewPage'");
    }

    @Override
    public void deletePage(int id) throws InvalidPageIdException {
        // TODO Auto-generated method stub
        throw new UnsupportedOperationException("Unimplemented method 'deletePage'");
    }

    @Override
    public void updatePage(int id, int startPosition, byte[] data)
            throws InvalidPageIdException, PagePositionOutOfBoundsException, PageDataTooLargeException {
        // TODO Auto-generated method stub
        throw new UnsupportedOperationException("Unimplemented method 'updatePage'");
    }

    @Override
    public int getInitialPageId() {
        // TODO Auto-generated method stub
        throw new UnsupportedOperationException("Unimplemented method 'getInitialPageId'");
    }

    @Override
    public void close() throws IOException {
        file.close();
    }
}
