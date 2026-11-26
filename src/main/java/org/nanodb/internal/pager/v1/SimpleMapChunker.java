package org.nanodb.internal.pager.v1;

import java.util.HashMap;
import java.util.Map;

import org.nanodb.internal.pager.exceptions.PageDataTooLargeException;
import org.nanodb.internal.pager.exceptions.PagePositionOutOfBoundsException;
import org.nanodb.internal.pager.Pager;
import org.nanodb.internal.pager.exceptions.InvalidPageIdException;

public class SimpleMapChunker extends Pager {
    private final Map<Integer, byte[]> chunks = new HashMap<>();
    private int nextId = 0;

    public SimpleMapChunker(int chunkSize) {
        super(chunkSize);
    }

    @Override
    public byte[] getPage(int id) throws InvalidPageIdException {
        if (!chunks.containsKey(id)) {
            throw new InvalidPageIdException("Chunk ID doesn't exist or is deleted");
        }
        return chunks.get(id);
    }

    @Override
    public int getInitialPageId() {
        return 0;
    }

    @Override
    public byte[] getInitialPage() {
        if (nextId == getInitialPageId()) {
            createNewPage();
        }
        return getPage(getInitialPageId()); // This will return the initial chunk's data
    }

    @Override
    public int createNewPage() {
        chunks.put(nextId, new byte[pageSize]); // Create an empty chunk
        return nextId++;
    }

    @Override
    public void deletePage(int id) throws InvalidPageIdException {
        if (!chunks.containsKey(id)) {
            throw new InvalidPageIdException("Chunk ID doesn't exist or is deleted");
        }
        chunks.remove(id); // Delete the chunk
    }

    @Override
    public void updatePage(int id, int startPosition, byte[] data)
            throws InvalidPageIdException, PagePositionOutOfBoundsException, PageDataTooLargeException {
        if (!chunks.containsKey(id)) {
            throw new InvalidPageIdException("Chunk ID doesn't exist or is deleted");
        }
        byte[] chunk = chunks.get(id);
        if (startPosition < 0 || startPosition > chunk.length) {
            throw new PagePositionOutOfBoundsException("Start position is outside of chunk bounds: " );
        }
        if (startPosition + data.length > chunk.length) {
            throw new PageDataTooLargeException("Data given writes over the chunk end");
        }
        System.arraycopy(data, 0, chunk, startPosition, data.length); // Update the chunk data
    }
}
