package org.nanodb.system;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.nanodb.DbSettings;
import org.nanodb.orm.BaseModel;
import org.nanodb.orm.NanoDb;
import org.nanodb.orm.Table;
import org.nanodb.orm.annotations.MaximumLength;
import org.nanodb.orm.annotations.PrimaryKey;
import org.nanodb.testutil.CrashSnapshot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end durability tests.
 *
 * <p>A "crash" is simulated by copying the database, WAL and doublewrite files
 * at a chosen moment, before {@link NanoDb#close()} can sync anything, and then
 * reopening the copies. This exercises the same recovery path as a real process
 * crash without needing to kill a JVM but does not simulate power crash since 
 * fsync still runs.</p>
 */
@DisplayName("Durability E2E Tests")
class DurabilitySystemTest {

    /** Force the WAL at commit so a committed transaction is actually durable. */
    private static final DbSettings DURABLE = new DbSettings(true, false);

    @TempDir
    Path tempDir;

    public static class Item extends BaseModel {
        @PrimaryKey
        public int id;

        @MaximumLength(50)
        public String name;
    }

    static class DurableDb extends NanoDb {
        public Table<Item> items;

        DurableDb(String filename, DbSettings settings) throws Exception {
            super(filename, settings);
        }
    }

    private static Item item(int id, String name) {
        Item item = new Item();
        item.id = id;
        item.name = name;
        return item;
    }

    private static List<Integer> ids(List<Item> items) {
        return items.stream().map(item -> item.id).sorted().toList();
    }

    @Test
    @Timeout(30)
    @DisplayName("Committed transaction survives a crash before sync")
    void committedTransactionSurvivesCrashBeforeSync() throws Exception {
        Path dbFile = tempDir.resolve("committed.db");
        Path crashed;

        try (DurableDb db = new DurableDb(dbFile.toString(), DURABLE)) {
            db.items.insert(item(1, "one"));
            db.runTransaction(tx -> {
                db.items.insert(item(2, "two"));
                db.items.insert(item(3, "three"));
            });

            // Copy before close(): close() would sync the data file and truncate
            // the WAL, hiding whether the commit itself was durable.
            crashed = CrashSnapshot.snapshot(tempDir, "committed.db");
        }

        try (DurableDb recovered = new DurableDb(crashed.toString(), DURABLE)) {
            assertEquals(List.of(1, 2, 3), ids(recovered.items.selectAll()),
                    "every committed row must be recovered from the WAL");
        }
    }

    @Test
    @Timeout(30)
    @DisplayName("Uncommitted transaction is not visible after a crash")
    void uncommittedTransactionIsNotVisibleAfterCrash() throws Exception {
        Path dbFile = tempDir.resolve("uncommitted.db");
        Path[] crashed = new Path[1];

        try (DurableDb db = new DurableDb(dbFile.toString(), DURABLE)) {
            db.items.insert(item(1, "one"));

            assertThrows(RuntimeException.class, () ->
                    db.runTransaction(tx -> {
                        db.items.insert(item(2, "two"));

                        // Snapshot while the outer transaction is still open and
                        // nothing has been written to the WAL.
                        try {
                            crashed[0] = CrashSnapshot.snapshot(tempDir, "uncommitted.db");
                        } catch (IOException e) {
                            throw new UncheckedIOException(e);
                        }

                        throw new RuntimeException("simulated crash before commit");
                    }));
        }

        try (DurableDb recovered = new DurableDb(crashed[0].toString(), DURABLE)) {
            assertEquals(List.of(1), ids(recovered.items.selectAll()),
                    "the open transaction must not be recovered");
        }
    }

    @Test
    @Timeout(30)
    @DisplayName("Torn WAL tail drops only the last transaction")
    void tornWalTailDropsOnlyTheLastTransaction() throws Exception {
        Path dbFile = tempDir.resolve("torn-wal.db");
        Path crashed;

        try (DurableDb db = new DurableDb(dbFile.toString(), DURABLE)) {
            db.items.insert(item(1, "one"));
            db.runTransaction(tx -> db.items.insert(item(2, "two")));
            crashed = CrashSnapshot.snapshot(tempDir, "torn-wal.db");
        }

        Path wal = Path.of(crashed + ".wal");
        assertTrue(Files.exists(wal), "the test needs a WAL to tear");
        long size = Files.size(wal);
        assertTrue(size > 0, "the WAL must contain at least one record");

        // Break only the final record's CRC/length.
        try (FileChannel channel = FileChannel.open(wal, StandardOpenOption.WRITE)) {
            channel.truncate(size - 1);
        }

        try (DurableDb recovered = new DurableDb(crashed.toString(), DURABLE)) {
            assertEquals(List.of(1), ids(recovered.items.selectAll()),
                    "earlier WAL records survive; the torn tail is ignored");
        }
    }

    @Test
    @Timeout(30)
    @DisplayName("Rolled-back transaction is not visible after reopen")
    void rolledBackTransactionIsNotVisibleAfterReopen() throws Exception {
        Path dbFile = tempDir.resolve("rolled-back.db");

        try (DurableDb db = new DurableDb(dbFile.toString(), DURABLE)) {
            db.items.insert(item(1, "one"));

            assertThrows(RuntimeException.class, () ->
                    db.runTransaction(tx -> {
                        db.items.insert(item(2, "two"));
                        throw new RuntimeException("abort");
                    }));
        }

        try (DurableDb reopened = new DurableDb(dbFile.toString(), DURABLE)) {
            assertEquals(List.of(1), ids(reopened.items.selectAll()),
                    "a rolled-back transaction must leave no trace after reopen");
        }
    }
}
