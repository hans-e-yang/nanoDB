package org.nanodb.utils;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import static org.junit.jupiter.api.Assertions.*;

public class NioUtilTest {

    @Test
    public void writeThenReadAtPosition(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("nio-util.bin");
        try (FileChannel channel = FileChannel.open(file,
                StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE)) {

            NioUtil.writeFully(channel, ByteBuffer.wrap("hello".getBytes()), 0);
            NioUtil.writeFully(channel, ByteBuffer.wrap("world".getBytes()), 5);

            ByteBuffer buffer = ByteBuffer.allocate(5);
            NioUtil.readFully(channel, buffer, 5);
            assertEquals("world", new String(buffer.array()));

            buffer.clear();
            NioUtil.readFully(channel, buffer, 0);
            assertEquals("hello", new String(buffer.array()));
        }
    }

    @Test
    public void readPastEndThrows(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("nio-util-eof.bin");
        try (FileChannel channel = FileChannel.open(file,
                StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            NioUtil.writeFully(channel, ByteBuffer.wrap(new byte[]{1, 2, 3}), 0);

            assertThrows(EOFException.class,
                    () -> NioUtil.readFully(channel, ByteBuffer.allocate(4), 0));
        }
    }
}
