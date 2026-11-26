package org.nanodb.internal.pager;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nanodb.internal.primitives.Int32Type;
import org.nanodb.utils.NioUtil;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class PageTest {

    @Test
    public void readsAndWritesThroughByteBuffer() {
        ByteBuffer buffer = ByteBuffer.allocate(16);
        Page page = new Page(1, buffer);

        page.write(new Int32Type(), 42);
        assertEquals(4, page.getPosition());

        page.seek(0);
        assertEquals(42, page.read(new Int32Type()).intValue());
    }

    @Test
    public void worksWithDirectBuffer() {
        Page page = new Page(1, ByteBuffer.allocateDirect(16));

        page.write(new Int32Type(), 7);
        page.seek(0);

        assertEquals(7, page.read(new Int32Type()).intValue());
    }

    @Test
    public void duplicateWriteDoesNotMovePageCursor(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("page.bin");
        try (FileChannel channel = FileChannel.open(file,
                StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            Page page = new Page(3, ByteBuffer.allocate(64));
            page.write(new Int32Type(), 99);
            assertEquals(4, page.getPosition());

            ByteBuffer out = page.getBuffer().duplicate();
            out.clear();
            NioUtil.writeFully(channel, out, 0);

            assertEquals(4, page.getPosition()); // channel I/O used the duplicate
            page.seek(0);
            assertEquals(99, page.read(new Int32Type()).intValue());
        }
    }
}
