package org.nanodb.internal.pager;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nanodb.internal.pager.v2.PagerHeader;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import static org.junit.jupiter.api.Assertions.*;

public class PagerHeaderTest {

    @Test
    public void writesAndReadsPageSize(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("header.ndb");
        try (FileChannel channel = FileChannel.open(file,
                StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            PagerHeader.create(8192).writeTo(channel);
            assertEquals(8192, PagerHeader.read(channel).getPageSize());
        }
    }

    @Test
    public void rejectsShortFile(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("short.ndb");
        try (FileChannel channel = FileChannel.open(file,
                StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            assertThrows(IOException.class, () -> PagerHeader.read(channel));
        }
    }

    @Test
    public void rejectsBadMagic(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("bad-magic.ndb");
        try (FileChannel channel = FileChannel.open(file,
                StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            channel.write(ByteBuffer.allocate(64), 0);
            assertThrows(IOException.class, () -> PagerHeader.read(channel));
        }
    }
}
