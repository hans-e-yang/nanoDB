package org.nanodb.internal.pager.v2;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nanodb.internal.pager.v2.Page;
import org.nanodb.internal.primitives.Int32Type;
import org.nanodb.utils.NioUtil;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class PageTest {

    @Test
    public void readsAndWritesThroughByteBuffer() {
        ByteBuffer buffer = ByteBuffer.allocate(16);
        Page page = new Page(1, buffer, null, false);

        page.write(new Int32Type(), 42);
        assertEquals(4, page.getPosition());

        page.seek(0);
        assertEquals(42, page.read(new Int32Type()).intValue());
    }

    @Test
    public void rejectsDirectBuffer() {
        assertThrows(IllegalArgumentException.class,
                () -> new Page(1, ByteBuffer.allocateDirect(16), null, false));
    }

    @Test
    public void duplicateWriteDoesNotMovePageCursor(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("page.bin");
        try (FileChannel channel = FileChannel.open(file,
                StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            Page page = new Page(3, ByteBuffer.allocate(64), null, false);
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

    @Test
    public void mergedDirtySortsJoinsAndDeduplicatesRanges() {
        Page page = new Page(1, ByteBuffer.allocate(64), null, false);

        page.writeBytes(20, new byte[8]);   // [20, 28)
        page.writeBytes(0, new byte[4]);    // [0, 4)
        page.writeBytes(24, new byte[8]);   // [24, 32) overlaps
        page.writeBytes(4, new byte[4]);    // [4, 8) adjacent to [0, 4)
        page.writeByte(31, (byte) 1);       // [31, 32) inside [24, 32)

        List<int[]> ranges = page.mergedPending();
        assertEquals(2, ranges.size());
        assertArrayEquals(new int[]{0, 8}, ranges.get(0));
        assertArrayEquals(new int[]{20, 32}, ranges.get(1));

        page.commit();
        assertTrue(page.mergedPending().isEmpty());
        assertEquals(0, page.getPosition()); // merging must not move the cursor
    }

    @Test
    public void mergedDirtyIsEmptyWithoutWrites() {
        Page page = new Page(1, ByteBuffer.allocate(16), null, false);
        assertTrue(page.mergedPending().isEmpty());
    }

    @Test
    public void absoluteReadDoesNotMoveTheCursor() {
        Page page = new Page(1, ByteBuffer.allocate(16), null, false);
        page.write(new Int32Type(), 7); // bytes [0, 4)
        page.write(new Int32Type(), 9); // bytes [4, 8)
        page.seek(16);                  // cursor at the end, remaining() == 0

        // Repeated absolute reads must not depend on, or move, the cursor.
        for (int i = 0; i < 1000; i++) {
            assertEquals(7, page.read(new Int32Type(), 0).intValue());
            assertEquals(9, page.read(new Int32Type(), 4).intValue());
        }
        assertEquals(16, page.getPosition());
    }

    @Test
    public void absoluteReadRejectsOffsetsPastTheEnd() {
        Page page = new Page(1, ByteBuffer.allocate(8), null, false);

        assertThrows(IllegalArgumentException.class, () -> page.read(new Int32Type(), 5));
        assertThrows(IllegalArgumentException.class, () -> page.read(new Int32Type(), -1));
    }

    @Test
    public void moveBytesShiftsLeftAndIsUndoable() {
        Page page = new Page(1, ByteBuffer.allocate(16), null, false);
        page.writeBytes(0, new byte[]{1, 2, 3, 4, 5, 6, 7, 8});
        page.commit();

        // Copy [4, 8) onto [0, 4): a left shift over overlapping bytes.
        page.moveBytes(4, 0, 4);
        assertArrayEquals(new byte[]{5, 6, 7, 8, 5, 6, 7, 8},
                Arrays.copyOf(page.getData(), 8));

        // Only the destination range is dirty, and revert restores it.
        List<int[]> ranges = page.mergedPending();
        assertEquals(1, ranges.size());
        assertArrayEquals(new int[]{0, 4}, ranges.get(0));

        page.revert();
        assertArrayEquals(new byte[]{1, 2, 3, 4, 5, 6, 7, 8},
                Arrays.copyOf(page.getData(), 8));
    }

    @Test
    public void moveBytesHandlesRightOverlappingMove() {
        Page page = new Page(1, ByteBuffer.allocate(16), null, false);
        page.writeBytes(0, new byte[]{1, 2, 3, 4, 5, 6, 7, 8});

        // memmove semantics: [0, 6) -> [2, 8) must not overwrite the source.
        page.moveBytes(0, 2, 6);
        assertArrayEquals(new byte[]{1, 2, 1, 2, 3, 4, 5, 6},
                Arrays.copyOf(page.getData(), 8));
    }

    @Test
    public void moveBytesRejectsRangesPastTheEnd() {
        Page page = new Page(1, ByteBuffer.allocate(8), null, false);

        assertThrows(IllegalArgumentException.class, () -> page.moveBytes(4, 0, 8));
        assertThrows(IllegalArgumentException.class, () -> page.moveBytes(0, 4, 8));
        assertThrows(IllegalArgumentException.class, () -> page.moveBytes(-1, 0, 2));
        assertThrows(IllegalArgumentException.class, () -> page.moveBytes(0, 0, -1));
    }
}
