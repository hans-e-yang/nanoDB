package org.nanodb.internal.chunker;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.nanodb.internal.pager.v1.Pager;
import org.nanodb.internal.pager.v2.NioFilePager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.*;

// Separate file from FileChunkerTest so the two suites do not share state
public class NioFileChunkerTest extends ChunkerTest {
    private static String testfile = "test-nio.ndb";
    private int chunkSize;
    private static int maxChunks = 4096;

    @Override
    protected Pager createChunker(int chunkSize) {
        try {
            this.chunkSize = chunkSize;
            return new NioFilePager(testfile, chunkSize, maxChunks);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @AfterEach
    @Override
    public void tearDown() {
        super.tearDown();
        try {
            ((NioFilePager)this.chunker).close();
            Files.deleteIfExists(Paths.get(testfile));
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    public void testLoadExistingBitmap() {
        try {
            int chunkId = chunker.createNewPage();
            String message = "Hello World!";
            chunker.updatePage(chunkId, 0, message.getBytes(StandardCharsets.US_ASCII));

            ((NioFilePager)chunker).close();

            this.chunker = new NioFilePager(testfile, chunkSize, maxChunks);
            byte[] chunk = chunker.getPage(chunkId);
            String newMessage = new String(chunk, 0, message.length(), StandardCharsets.US_ASCII);

            assertEquals(message, newMessage);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    public void testExistingFileGeometryWinsOverConstructorArguments() throws IOException {
        int chunkId;
        NioFilePager first = new NioFilePager("test-nio-geometry.ndb", 8192, 1024);
        try {
            chunkId = first.createNewPage();
            first.updatePage(chunkId, 0, "geometry".getBytes(StandardCharsets.US_ASCII));
            assertEquals(8192, first.getPageSize());
            assertEquals(1024, first.getMaxChunks());
        } finally {
            first.close();
        }

        NioFilePager reopened = new NioFilePager("test-nio-geometry.ndb", 4096, 4096);
        try {
            // The file's header, not the arguments, decides the geometry
            assertEquals(8192, reopened.getPageSize());
            assertEquals(1024, reopened.getMaxChunks());
            assertEquals("geometry", new String(reopened.getPage(chunkId), 0, 8, StandardCharsets.US_ASCII));
        } finally {
            reopened.close();
            Files.deleteIfExists(Paths.get("test-nio-geometry.ndb"));
        }
    }

    @Test
    public void testRejectsFileWithBadMagic() throws IOException {
        Path file = Paths.get("test-nio-badmagic.ndb");
        Files.write(file, new byte[4096]);
        try {
            assertThrows(IOException.class, () -> new NioFilePager(file.toString(), 4096, 4096));
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    public void testRejectsTruncatedFile() throws IOException {
        Path file = Paths.get("test-nio-truncated.ndb");
        NioFilePager chunker = new NioFilePager(file.toString(), 4096, 4096);
        chunker.close();

        Files.write(file, new byte[32]); // shorter than the 64-byte header
        try {
            assertThrows(IOException.class, () -> new NioFilePager(file.toString(), 4096, 4096));
        } finally {
            Files.deleteIfExists(file);
        }
    }
}
