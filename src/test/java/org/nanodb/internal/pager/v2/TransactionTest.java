package org.nanodb.internal.pager.v2;

import java.nio.file.Path;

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
            assertEquals(allocated, pager.createPage().getId(), "allocation is reusable");
        }
    }

    @Test
    public void nestedCommitOnlyPublishesAtRoot(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("nested.ndb").toString(), 4096)) {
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
