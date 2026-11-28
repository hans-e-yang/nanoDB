package org.nanodb.internal.pager;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.nanodb.internal.pager.exceptions.PageDataTooLargeException;
import org.nanodb.internal.pager.exceptions.PagePositionOutOfBoundsException;
import org.nanodb.internal.pager.v1.Pager;
import org.nanodb.internal.pager.v1.Page;
import org.nanodb.internal.pager.exceptions.InvalidPageIdException;
import org.nanodb.internal.primitives.Int32Type;

import java.nio.charset.StandardCharsets;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

public abstract class PagerTest {
    protected Pager pager;

    protected abstract Pager createPager(int chunkSize);
    private final int chunkSize = 4096;

    @BeforeEach
    public void setUp() {
        this.pager = createPager(chunkSize);
    }

    // Any teardown necessary for individual implementations
    @AfterEach
    public void tearDown() {}

    @Test
    public void testCreateNewChunk() {
        // Should not throw.
        int chunkId = pager.createNewPage();
        pager.getPage(chunkId);
    }

    @Test
    public void testGetInitialChunk() {
        byte[] initialChunk = pager.getInitialPage();
        assertNotNull(initialChunk);
    }

    @Test
    public void testGetChunk() throws InvalidPageIdException {
        int chunkId = pager.createNewPage();
        byte[] chunkData = pager.getPage(chunkId);
        assertNotNull(chunkData);
        assertEquals(chunkSize, chunkData.length);
    }

    @Test
    public void testGetChunkInvalidId() {
        assertThrows(InvalidPageIdException.class, () -> {
            pager.getPage(999); // Non-existing ID
        });
    }

    @Test
    public void testDeleteChunk() throws InvalidPageIdException {
        int chunkId = pager.createNewPage();
        pager.deletePage(chunkId); // Should not throw an exception
        assertThrows(InvalidPageIdException.class, () -> {
            pager.getPage(chunkId); // Now it should throw an exception
        });
    }

    @Test
    public void testUpdateChunk() throws InvalidPageIdException, PagePositionOutOfBoundsException, PageDataTooLargeException {
        int chunkId = pager.createNewPage();
        byte[] data = new byte[this.chunkSize];
        new Random().nextBytes(data);
        pager.updatePage(chunkId, 0, data); // Should not throw an exception
        byte[] chunkData = pager.getPage(chunkId);
        assertArrayEquals(data, chunkData);
    }

    @Test
    public void testUpdateChunkInvalidId() {
        assertThrows(InvalidPageIdException.class, () -> {
            pager.updatePage(999, 0, new byte[]{1, 2}); // Non-existing ID
        });
    }

    @Test
    public void testUpdateChunkPositionOutOfBounds() throws InvalidPageIdException {
        int chunkId = pager.createNewPage();
        assertThrows(PagePositionOutOfBoundsException.class, () -> {
            pager.updatePage(chunkId, chunkSize+1, new byte[]{1}); // Start position is out of bounds
        });
    }

    @Test
    public void testUpdateChunkDataTooLarge() throws InvalidPageIdException {
        int chunkId = pager.createNewPage();
        pager.updatePage(chunkId, 0, new byte[10]); // Create a chunk with size 10
        assertThrows(PageDataTooLargeException.class, () -> {
            pager.updatePage(chunkId, 5, new byte[chunkSize+1]); // Data exceeds chunk size
        });
    }

    @Test
    public void testPageWrapperReadWrite() {
        int chunkId = pager.createNewPage();
        Page page = pager.readPage(chunkId);
        page.seek(0)
                .write(new Int32Type(), 11)
                .write(new Int32Type(), 22);
        pager.updatePage(page);

        Page readBack = pager.readPage(chunkId);
        assertEquals(11, readBack.read(new Int32Type()).intValue());
        assertEquals(22, readBack.read(new Int32Type()).intValue());
    }

    @Test
    public void testWriteAndRead() {
        int chunkId = pager.createNewPage();
        String message = "Hello World!";
        pager.updatePage(chunkId, 0, message.getBytes(StandardCharsets.US_ASCII));

        byte[] chunk = pager.getPage(chunkId);
        String newMessage = new String(chunk, 0, message.length(), StandardCharsets.US_ASCII);

        assertEquals(message, newMessage);
    }

}
