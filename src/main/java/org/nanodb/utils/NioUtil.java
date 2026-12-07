package org.nanodb.utils;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;

/**
 * Positional {@link FileChannel} I/O that keeps going until the whole buffer is transferred.
 *
 * <p>{@link FileChannel#read(ByteBuffer, long)} and {@link FileChannel#write(ByteBuffer, long)}
 * may transfer fewer bytes than requested, so a single call is not enough for fixed-size records.</p>
 */
public final class NioUtil {

    private NioUtil() {
    }

    /** Reads exactly {@code buffer.remaining()} bytes into {@code buffer}, starting at {@code position}. */
    public static void readFully(FileChannel channel, ByteBuffer buffer, long position) throws IOException {
        long pos = position;
        while (buffer.hasRemaining()) {
            int read = channel.read(buffer, pos);
            if (read < 0) {
                throw new EOFException("Reached end of file at " + pos + " while reading " + buffer.remaining() + " more bytes");
            }
            if (read == 0) {
                // A blocking FileChannel should make progress here. Treat a
                // zero-byte read as a hard failure instead of spinning forever.
                throw new IOException("No progress reading at position " + pos
                        + "; " + buffer.remaining() + " byte(s) still required");
            }
            pos += read;
        }
    }

    /** Reads exactly {@code size} bytes into {@code buffer}, starting at {@code position}. */
    public static ByteBuffer readFully(FileChannel channel, long position, int size) throws IOException {
        var buffer = ByteBuffer.allocate(size);
        readFully(channel, buffer, position);
        return buffer;
    }

    public static ByteBuffer readFully(FileChannel channel, int size) throws IOException {
        return readFully(channel, 0, size);
    }

    /** Writes all of {@code buffer} at {@code position}. */
    public static void writeFully(FileChannel channel, ByteBuffer buffer, long position) throws IOException {
        long pos = position;
        while (buffer.hasRemaining()) {
            int written = channel.write(buffer, pos);
            if (written == 0) {
                // FileChannel.write may return zero by contract. A blocking
                // file channel that keeps doing so would hang this loop.
                throw new IOException("No progress writing at position " + pos
                        + "; " + buffer.remaining() + " byte(s) still pending");
            }
            pos += written;
        }
    }
}
