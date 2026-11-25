package org.nanodb.internal.chunker;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;

// Separate file from FileChunkerTest so the two suites do not share state
public class NioFileChunkerTest extends ChunkerTest {
    private static String testfile = "test-nio.ndb";
    private int chunkSize;
    private static int maxChunks = 4096;

    @Override
    protected Chunker createChunker(int chunkSize) {
        try {
            this.chunkSize = chunkSize;
            return new NioFileChunker(testfile, chunkSize, maxChunks);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @AfterEach
    @Override
    public void tearDown() {
        super.tearDown();
        try {
            ((NioFileChunker)this.chunker).close();
            Files.deleteIfExists(Paths.get(testfile));
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    public void testLoadExistingBitmap() {
        try {
            int chunkId = chunker.createNewChunk();
            String message = "Hello World!";
            chunker.updateChunk(chunkId, 0, message.getBytes(StandardCharsets.US_ASCII));

            ((NioFileChunker)chunker).close();

            this.chunker = new NioFileChunker(testfile, chunkSize, maxChunks);
            byte[] chunk = chunker.getChunk(chunkId);
            String newMessage = new String(chunk, 0, message.length(), StandardCharsets.US_ASCII);

            assertEquals(message, newMessage);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}
