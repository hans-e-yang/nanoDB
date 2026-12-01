package org.nanodb.internal.pager.v2;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nanodb.internal.pager.v2.io.PageIO;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class PagerHeaderTest {

    @Test
    public void writesAndReadsPageSize(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("header.ndb");

        try (PageIO pager = new PageIO(file.toString(), 8192)) {
            assertEquals(8192, pager.getHeader().getPageSize());
        }

        // The stored page size wins over the constructor default.
        try (PageIO reopened = new PageIO(file.toString(), 4096)) {
            assertEquals(8192, reopened.getHeader().getPageSize());
        }
    }

    @Test
    public void rejectsShortFile(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("short.ndb");
        Files.write(file, new byte[32]);

        assertThrows(IOException.class, () -> new PageIO(file.toString(), 4096));
    }

    @Test
    public void rejectsBadMagic(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("bad-magic.ndb");
        Files.write(file, new byte[PageHeader.HEADER_SIZE]);

        assertThrows(IOException.class, () -> new PageIO(file.toString(), 4096));
    }
}
