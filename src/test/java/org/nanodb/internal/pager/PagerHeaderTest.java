package org.nanodb.internal.pager;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nanodb.internal.pager.v2.PagerHeader;
import org.nanodb.internal.pager.v2.io.PageIO;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

public class PagerHeaderTest {

    @Test
    public void writesAndReadsPageSize(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("header.ndb");
        PageIO reader = new PageIO(file.toString());
        try {
            assertNull(reader.readHeader());

            reader.writeHeader(new PagerHeader(8192).toBuffer());

            assertEquals(8192, PagerHeader.fromBytes(reader.readHeader()).getPageSize());
        } finally {
            reader.close();
        }
    }

    @Test
    public void rejectsShortFile(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("short.ndb");
        Files.write(file, new byte[32]);

        PageIO reader = new PageIO(file.toString());
        try {
            assertThrows(IOException.class, reader::readHeader);
        } finally {
            reader.close();
        }
    }

    @Test
    public void rejectsBadMagic(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("bad-magic.ndb");
        Files.write(file, new byte[PagerHeader.HEADER_SIZE]);

        PageIO reader = new PageIO(file.toString());
        try {
            assertThrows(IOException.class, () -> PagerHeader.fromBytes(reader.readHeader()));
        } finally {
            reader.close();
        }
    }
}
