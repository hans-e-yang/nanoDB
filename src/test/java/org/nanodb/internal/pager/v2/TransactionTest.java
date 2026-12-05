package org.nanodb.internal.pager.v2;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nanodb.internal.pager.v2.api.Pager;
import org.nanodb.internal.pager.v2.io.PageIO;
import org.nanodb.internal.primitives.Int32Type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class TransactionTest {
    private static final Int32Type INT32 = new Int32Type();

    private static int read(Pager pager, int id) {
        return pager.readPage(id).seek(0).read(INT32);
    }

    private static void write(Pager pager, int id, int value) {
        pager.readPage(id).seek(0).write(INT32, value);
    }

    @Test
    public void rollbackRestoresWritesAndAllocation(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("rollback.ndb").toString(), 4096)) {
            pager.begin();
            int id = pager.createPage().getId();
            write(pager, id, 10);
            pager.commit();
            pager.sync();

            Pager tx = pager.begin();
            write(tx, id, 20);
            int allocated = tx.createPage().getId();
            write(tx, allocated, 77);
            tx.rollback();

            assertEquals(10, read(pager, id));
            pager.begin();
            int reused = pager.createPage().getId();
            pager.commit();
            assertEquals(allocated, reused, "allocation is reusable");
        }
    }

    @Test
    public void nestedCommitOnlyPublishesAtRoot(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("nested.ndb").toString(), 4096)) {
            pager.begin();
            int id = pager.createPage().getId();
            write(pager, id, 10);
            pager.commit();
            pager.sync();

            Pager tx = pager.begin();
            write(tx, id, 20);
            tx.begin();
            write(tx, id, 30);
            tx.commit();
            assertEquals(30, read(tx, id));

            tx.rollback(); // collapses the whole transaction
            assertEquals(10, read(pager, id));

            tx = pager.begin();
            write(tx, id, 20);
            tx.begin();
            write(tx, id, 30);
            tx.commit();
            tx.commit();
            assertEquals(30, read(pager, id));
        }
    }

    @Test
    public void transactionCommitSurvivesReopenWithoutSync(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("wal.ndb");
        int id;

        try (PageIO pager = new PageIO(file.toString(), 4096)) {
            pager.begin();
            id = pager.createPage().getId();
            write(pager, id, 10);
            pager.commit();
            pager.sync();

            Pager tx = pager.begin();
            write(tx, id, 20);
            tx.commit();
            // no sync: the transaction WAL record must recover this
        }

        try (PageIO reopened = new PageIO(file.toString(), 4096)) {
            assertEquals(20, read(reopened, id));
        }
    }

    /**
     * Regression: a page becomes non-virtual at its first commit and must stay
     * that way.
     *
     * <p>Commit is the WAL boundary: it appends the page's record and clears
     * the undo baseline. The first record of a new page is flagged virtual so
     * recovery starts from zeros; every later record must be incremental, and
     * that only holds if the page stopped being virtual at the first commit.
     * If it stayed virtual, recovery would start from a zero page and lose
     * every byte the later WAL diff does not cover. The two writes use
     * different offsets so that a zero-based recovery is observably wrong.</p>
     *
     * <p>The sync here is only setup: it puts the first commit on disk and
     * truncates the WAL. The test then copies the data file and WAL before
     * {@link PageIO#close()} (which would sync) to simulate a crash.</p>
     */
    @Test
    @Tag("regression")
    public void recoveryKeepsCommittedBytesWhenLaterCommitReusesCachedPage(@TempDir Path dir) throws Exception {
        Path db = dir.resolve("stale-virtual.ndb");
        Path wal = dir.resolve("stale-virtual.ndb.wal");
        Path crashedDb = dir.resolve("crashed.ndb");
        Path crashedWal = dir.resolve("crashed.ndb.wal");
        int id;

        try (PageIO pager = new PageIO(db.toString(), 4096)) {
            Pager first = pager.begin();
            id = first.createPage().getId();
            var page = first.readPage(id);
            page.seek(0).write(INT32, 11);
            page.seek(4).write(INT32, 22);
            first.commit(); // page becomes non-virtual here
            pager.sync();   // setup: persist it and clear the WAL

            Pager second = pager.begin();
            second.readPage(id).seek(4).write(INT32, 33);
            second.commit(); // WAL only; no sync

            // Simulate a crash before close() flushes the page and drops the WAL.
            Files.copy(db, crashedDb, StandardCopyOption.REPLACE_EXISTING);
            Files.copy(wal, crashedWal, StandardCopyOption.REPLACE_EXISTING);
        }

        try (PageIO reopened = new PageIO(crashedDb.toString(), 4096)) {
            var recovered = reopened.readPage(id);
            assertEquals(11, recovered.seek(0).read(INT32),
                    "recovery must preserve bytes from the earlier commit");
            assertEquals(33, recovered.seek(4).read(INT32),
                    "recovery must apply the WAL diff from the later commit");
        }
    }

    /**
     * Regression: recovered pages must behave like any other page, so a write
     * in a later transaction has to be logged and survive the next reopen.
     *
     * <p>Recovery rebuilds pages from the WAL with no {@link PageRecorder}. If
     * those pages stay in the cache, later transaction writes never reach the
     * transaction's pending set, so they are neither WAL-logged nor marked
     * dirty and are dropped on close. This test writes after recovery,
     * commits, and reopens a second time.</p>
     */
    @Test
    @Tag("regression")
    public void writeAfterRecoverySurvivesReopen(@TempDir Path dir) throws Exception {
        Path db = dir.resolve("after-recovery.ndb");
        Path wal = dir.resolve("after-recovery.ndb.wal");
        Path crashedDb = dir.resolve("crashed-after-recovery.ndb");
        Path crashedWal = dir.resolve("crashed-after-recovery.ndb.wal");
        int id;

        try (PageIO pager = new PageIO(db.toString(), 4096)) {
            Pager first = pager.begin();
            id = first.createPage().getId();
            write(first, id, 11);
            first.commit();
            pager.sync();

            Pager second = pager.begin();
            write(second, id, 22);
            second.commit(); // WAL only; recovery rebuilds this page

            // Simulate a crash before close() flushes the page and drops the WAL.
            Files.copy(db, crashedDb, StandardCopyOption.REPLACE_EXISTING);
            Files.copy(wal, crashedWal, StandardCopyOption.REPLACE_EXISTING);
        }

        try (PageIO recovered = new PageIO(crashedDb.toString(), 4096)) {
            assertEquals(22, read(recovered, id), "setup: WAL replay must run");

            Pager tx = recovered.begin();
            write(tx, id, 33);
            tx.commit();
        }

        try (PageIO reopened = new PageIO(crashedDb.toString(), 4096)) {
            assertEquals(33, read(reopened, id),
                    "a write after recovery must be logged and survive reopen");
        }
    }

    /**
     * Regression: rolling back after recovery must restore the recovered
     * bytes, not the pre-crash page image.
     *
     * <p>When recovery pages are cached, their replay undo entries can leak
     * into a later transaction, so a rollback rewinds past the recovered state.
     * The page must instead be rebuilt from the durable file with a clean undo
     * baseline before later transactions touch it.</p>
     */
    @Test
    @Tag("regression")
    public void rollbackAfterRecoveryRestoresRecoveredBytes(@TempDir Path dir) throws Exception {
        Path db = dir.resolve("rollback-after-recovery.ndb");
        Path wal = dir.resolve("rollback-after-recovery.ndb.wal");
        Path crashedDb = dir.resolve("crashed-rollback-after-recovery.ndb");
        Path crashedWal = dir.resolve("crashed-rollback-after-recovery.ndb.wal");
        int id;

        try (PageIO pager = new PageIO(db.toString(), 4096)) {
            Pager first = pager.begin();
            id = first.createPage().getId();
            write(first, id, 11);
            first.commit();
            pager.sync();

            Pager second = pager.begin();
            write(second, id, 22);
            second.commit(); // WAL only; recovery rebuilds this page

            Files.copy(db, crashedDb, StandardCopyOption.REPLACE_EXISTING);
            Files.copy(wal, crashedWal, StandardCopyOption.REPLACE_EXISTING);
        }

        try (PageIO recovered = new PageIO(crashedDb.toString(), 4096)) {
            assertEquals(22, read(recovered, id), "setup: WAL replay must run");

            Pager tx = recovered.begin();
            write(tx, id, 33);
            tx.rollback();

            assertEquals(22, read(recovered, id),
                    "rollback must restore the recovered bytes");
        }
    }

    @Test
    public void syncIsRejectedWhileTransactionIsOpen(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("sync.ndb").toString(), 4096)) {
            Pager tx = pager.begin();

            assertThrows(IllegalStateException.class, tx::sync);
            assertThrows(IllegalStateException.class, pager::sync);

            tx.rollback();
            pager.sync();
        }
    }
}
