package org.nanodb.internal.pager.v2.io;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.CRC32;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class WalWriterTest {

    @Test
    public void appendsCrcProtectedRecordsSequentially(@TempDir Path dir) throws IOException {
        Path wal = dir.resolve("test.wal");
        ByteBuffer first = ByteBuffer.allocate(64);
        first.put(10, (byte) 7).put(11, (byte) 8);
        ByteBuffer second = ByteBuffer.allocate(64);
        second.put(0, (byte) 1);

        try (WalWriter writer = new WalWriter(wal)) {
            writer.append(42L, 3, first, List.of(new int[]{10, 12}));
            writer.append(43L, 4, second, List.of(new int[]{0, 1}));
            writer.force();
        }

        ByteBuffer records = ByteBuffer.wrap(Files.readAllBytes(wal));

        int firstLen = records.getInt(0);
        assertEquals(34, firstLen); // 24 byte header + 8 byte diff header + 2 bytes
        assertEquals(42L, records.getLong(4));
        assertEquals(3, records.getInt(12));
        assertEquals(10, records.getInt(16));
        assertEquals(records.getInt(20), crc(records, 0, firstLen));
        assertEquals(10, records.getInt(24));
        assertEquals(2, records.getInt(28));
        assertEquals(7, records.get(32));
        assertEquals(8, records.get(33));

        int secondStart = firstLen;
        int secondLen = records.getInt(secondStart);
        assertEquals(33, secondLen); // 24 byte header + 8 byte diff header + 1 byte
        assertEquals(43L, records.getLong(secondStart + 4));
        assertEquals(4, records.getInt(secondStart + 12));
        assertEquals(records.getInt(secondStart + 20), crc(records, secondStart, secondLen));
        assertEquals(1, records.get(secondStart + 24 + 8));
    }

    /** Recomputes a record CRC exactly as {@link WalWriter#append} does. */
    private static int crc(ByteBuffer records, int start, int totalLen) {
        CRC32 crc = new CRC32();
        crc.update(records.duplicate()
                .position(start + Integer.BYTES)
                .limit(start + 20));
        crc.update(records.duplicate()
                .position(start + 24)
                .limit(start + totalLen));
        return (int) crc.getValue();
    }
}
