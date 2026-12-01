package org.nanodb.internal.pager.v2.io;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nanodb.internal.pager.v2.Page;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class WalWriterTest {

    @Test
    public void appendsRecordsThatReadBackConsistently(@TempDir Path dir) throws IOException {
        Path wal = dir.resolve("test.wal");
        Page first = new Page(42, new byte[64], null, false);
        first.writeBytes(10, new byte[]{7, 8});
        Page second = new Page(43, new byte[64], null, false);
        second.writeBytes(0, new byte[]{1});

        try (WalWriter writer = new WalWriter(wal)) {
            writer.append(List.of(first));
            writer.append(List.of(second));
            writer.force();

            List<WalWriter.WalLog> logs = writer.read();
            assertEquals(2, logs.size());

            WalWriter.WalPage firstPage = logs.get(0).pages().get(0);
            assertEquals(42, firstPage.id());
            assertFalse(firstPage.isVirtual());
            assertEquals(1, firstPage.diffs().size());
            assertEquals(10, firstPage.diffs().get(0).offset());
            assertArrayEquals(new byte[]{7, 8}, firstPage.diffs().get(0).data());

            WalWriter.WalPage secondPage = logs.get(1).pages().get(0);
            assertEquals(43, secondPage.id());
            assertFalse(secondPage.isVirtual());
            assertEquals(1, secondPage.diffs().size());
            assertEquals(0, secondPage.diffs().get(0).offset());
            assertArrayEquals(new byte[]{1}, secondPage.diffs().get(0).data());
        }
    }

    @Test
    public void ignoresTornTail(@TempDir Path dir) throws IOException {
        Path wal = dir.resolve("torn.wal");
        Page page = new Page(7, new byte[16], null, false);
        page.writeBytes(0, new byte[]{1, 2, 3});

        try (WalWriter writer = new WalWriter(wal)) {
            writer.append(List.of(page));
        }

        try (FileChannel file = FileChannel.open(wal, StandardOpenOption.WRITE)) {
            file.truncate(file.size() - 1);
        }

        try (WalWriter reader = new WalWriter(wal)) {
            assertTrue(reader.read().isEmpty());
        }
    }
}
