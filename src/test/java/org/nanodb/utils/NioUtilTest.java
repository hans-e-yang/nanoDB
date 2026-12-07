package org.nanodb.utils;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.ReadableByteChannel;
import java.nio.channels.WritableByteChannel;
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

    @Test
    public void writeFailsInsteadOfSpinningWhenChannelMakesNoProgress() {
        ZeroProgressFileChannel channel = new ZeroProgressFileChannel();

        IOException error = assertThrows(IOException.class,
                () -> NioUtil.writeFully(channel, ByteBuffer.wrap(new byte[]{1}), 0));

        assertTrue(error.getMessage().contains("No progress writing"));
    }

    @Test
    public void readFailsInsteadOfSpinningWhenChannelMakesNoProgress() {
        ZeroProgressFileChannel channel = new ZeroProgressFileChannel();

        IOException error = assertThrows(IOException.class,
                () -> NioUtil.readFully(channel, ByteBuffer.allocate(1), 0));

        assertTrue(error.getMessage().contains("No progress reading"));
    }

    /**
     * Always reports a zero-byte transfer for positional I/O. If caller code
     * loops without checking progress it eventually fails here instead of
     * hanging the test suite.
     */
    private static final class ZeroProgressFileChannel extends FileChannel {
        private int calls;

        private int noProgress() {
            if (++calls > 3) {
                throw new AssertionError("caller kept retrying after zero-byte progress");
            }
            return 0;
        }

        @Override
        public int read(ByteBuffer dst) {
            return noProgress();
        }

        @Override
        public long read(ByteBuffer[] dsts, int offset, int length) {
            return noProgress();
        }

        @Override
        public int write(ByteBuffer src) {
            return noProgress();
        }

        @Override
        public long write(ByteBuffer[] srcs, int offset, int length) {
            return noProgress();
        }

        @Override
        public long position() {
            throw new UnsupportedOperationException();
        }

        @Override
        public FileChannel position(long newPosition) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long size() {
            throw new UnsupportedOperationException();
        }

        @Override
        public FileChannel truncate(long size) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void force(boolean metaData) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long transferTo(long position, long count, WritableByteChannel target) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long transferFrom(ReadableByteChannel src, long position, long count) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int read(ByteBuffer dst, long position) {
            return noProgress();
        }

        @Override
        public int write(ByteBuffer src, long position) {
            return noProgress();
        }

        @Override
        public MappedByteBuffer map(MapMode mode, long position, long size) {
            throw new UnsupportedOperationException();
        }

        @Override
        public FileLock lock(long position, long size, boolean shared) {
            throw new UnsupportedOperationException();
        }

        @Override
        public FileLock tryLock(long position, long size, boolean shared) {
            throw new UnsupportedOperationException();
        }

        @Override
        protected void implCloseChannel() {
            // Nothing to release in the stub.
        }
    }
}
