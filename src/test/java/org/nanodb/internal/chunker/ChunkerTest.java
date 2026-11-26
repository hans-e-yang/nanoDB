package org.nanodb.internal.chunker;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.nanodb.internal.pager.Pager;
import org.nanodb.internal.pager.exceptions.ChunkDataTooLargeException;
import org.nanodb.internal.pager.exceptions.ChunkPositionOutOfBoundsException;
import org.nanodb.internal.pager.exceptions.InvalidChunkIdException;

import java.nio.charset.StandardCharsets;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

public abstract class ChunkerTest {
    protected Pager chunker;

    protected abstract Pager createChunker(int chunkSize);
    private final int chunkSize = 4096;

    @BeforeEach
    public void setUp() {
        this.chunker = createChunker(chunkSize);
    }

    // Any teardown necessary for individual implementations
    @AfterEach
    public void tearDown() {}

    @Test
    public void testCreateNewChunk() {
        // Should not throw.
        int chunkId = chunker.createNewPage();
        chunker.getPage(chunkId);
    }

    @Test
    public void testGetInitialChunk() {
        byte[] initialChunk = chunker.getInitialPage();
        assertNotNull(initialChunk);
    }

    @Test
    public void testGetChunk() throws InvalidChunkIdException {
        int chunkId = chunker.createNewPage();
        byte[] chunkData = chunker.getPage(chunkId);
        assertNotNull(chunkData);
        assertEquals(chunkSize, chunkData.length);
    }

    @Test
    public void testGetChunkInvalidId() {
        assertThrows(InvalidChunkIdException.class, () -> {
            chunker.getPage(999); // Non-existing ID
        });
    }

    @Test
    public void testDeleteChunk() throws InvalidChunkIdException {
        int chunkId = chunker.createNewPage();
        chunker.deletePage(chunkId); // Should not throw an exception
        assertThrows(InvalidChunkIdException.class, () -> {
            chunker.getPage(chunkId); // Now it should throw an exception
        });
    }

    @Test
    public void testUpdateChunk() throws InvalidChunkIdException, ChunkPositionOutOfBoundsException, ChunkDataTooLargeException {
        int chunkId = chunker.createNewPage();
        byte[] data = new byte[this.chunkSize];
        new Random().nextBytes(data);
        chunker.updatePage(chunkId, 0, data); // Should not throw an exception
        byte[] chunkData = chunker.getPage(chunkId);
        assertArrayEquals(data, chunkData);
    }

    @Test
    public void testUpdateChunkInvalidId() {
        assertThrows(InvalidChunkIdException.class, () -> {
            chunker.updatePage(999, 0, new byte[]{1, 2}); // Non-existing ID
        });
    }

    @Test
    public void testUpdateChunkPositionOutOfBounds() throws InvalidChunkIdException {
        int chunkId = chunker.createNewPage();
        assertThrows(ChunkPositionOutOfBoundsException.class, () -> {
            chunker.updatePage(chunkId, chunkSize+1, new byte[]{1}); // Start position is out of bounds
        });
    }

    @Test
    public void testUpdateChunkDataTooLarge() throws InvalidChunkIdException {
        int chunkId = chunker.createNewPage();
        chunker.updatePage(chunkId, 0, new byte[10]); // Create a chunk with size 10
        assertThrows(ChunkDataTooLargeException.class, () -> {
            chunker.updatePage(chunkId, 5, new byte[chunkSize+1]); // Data exceeds chunk size
        });
    }

    @Test
    public void testWriteAndRead() {
        int chunkId = chunker.createNewPage();
        String message = "Hello World!";
        chunker.updatePage(chunkId, 0, message.getBytes(StandardCharsets.US_ASCII));

        byte[] chunk = chunker.getPage(chunkId);
        String newMessage = new String(chunk, 0, message.length(), StandardCharsets.US_ASCII);

        assertEquals(message, newMessage);
    }

}
