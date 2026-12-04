package org.nanodb.system;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nanodb.internal.condition.ComparisonOperation;
import org.nanodb.internal.condition.Condition;
import org.nanodb.orm.BaseModel;
import org.nanodb.orm.NanoDb;
import org.nanodb.orm.Table;
import org.nanodb.orm.annotations.MaximumLength;
import org.nanodb.orm.annotations.PrimaryKey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * System tests proving that {@link NanoDb#transaction} and
 * {@link NanoDb#runTransaction} are atomic: every write in the block either
 * commits together or rolls back together.
 */
@DisplayName("Transaction System Tests")
public class TransactionSystemTest {

    @TempDir
    Path tempDir;

    public static class Account extends BaseModel {
        @PrimaryKey
        public int id;
        @MaximumLength(50)
        public String owner;
        public int balance;
    }

    static class BankDb extends NanoDb {
        public Table<Account> accounts;

        BankDb(String filename) throws Exception {
            super(filename);
        }
    }

    private static Condition id(int id) {
        return new Condition.Comparison("id", ComparisonOperation.EQUAL, id);
    }

    private static Account account(int id, String owner, int balance) {
        Account account = new Account();
        account.id = id;
        account.owner = owner;
        account.balance = balance;
        return account;
    }

    private static int balanceOf(BankDb db, int id) {
        return db.accounts.select(id(id), 1).get(0).balance;
    }

    @Test
    @DisplayName("A failing transaction rolls back every write, including after reopen")
    void rollsBackAllWritesOnFailure() throws Exception {
        String dbFile = tempDir.resolve("rollback.db").toString();

        try (BankDb db = new BankDb(dbFile)) {
            db.accounts.insert(List.of(
                    account(1, "alice", 100),
                    account(2, "bob", 100)));

            RuntimeException failure = assertThrows(RuntimeException.class, () ->
                    db.runTransaction(tx -> {
                        // Debit Alice, insert Carol, then fail before the commit.
                        db.accounts.update(id(1), a -> {
                            a.balance -= 40;
                            return a;
                        }, 1);
                        db.accounts.insert(account(3, "carol", 50));
                        throw new RuntimeException("simulated failure");
                    }));

            assertEquals("simulated failure", failure.getMessage());

            // Nothing from the failed transaction is visible.
            assertEquals(100, balanceOf(db, 1), "Alice's debit must be rolled back");
            assertTrue(db.accounts.select(id(3), 1).isEmpty(), "Carol must not exist");
            assertEquals(2, db.accounts.selectAll().size());

            // Writes before the transaction are untouched.
            assertEquals(100, balanceOf(db, 2));
        }

        // Reopen to prove the rollback is durable, not just in memory.
        try (BankDb reopened = new BankDb(dbFile)) {
            assertEquals(100, balanceOf(reopened, 1));
            assertEquals(100, balanceOf(reopened, 2));
            assertTrue(reopened.accounts.select(id(3), 1).isEmpty());
            assertEquals(2, reopened.accounts.selectAll().size());
        }
    }

    @Test
    @DisplayName("A successful transaction commits every write, including after reopen")
    void commitsAllWritesOnSuccess() throws Exception {
        String dbFile = tempDir.resolve("commit.db").toString();

        try (BankDb db = new BankDb(dbFile)) {
            db.accounts.insert(List.of(
                    account(1, "alice", 100),
                    account(2, "bob", 100)));

            db.runTransaction(tx -> {
                db.accounts.update(id(1), a -> {
                    a.balance -= 25;
                    return a;
                }, 1);
                db.accounts.update(id(2), a -> {
                    a.balance += 25;
                    return a;
                }, 1);
                db.accounts.insert(account(3, "carol", 0));
            });

            assertEquals(75, balanceOf(db, 1));
            assertEquals(125, balanceOf(db, 2));
            assertEquals(0, balanceOf(db, 3));
            assertEquals(3, db.accounts.selectAll().size());
        }

        try (BankDb reopened = new BankDb(dbFile)) {
            assertEquals(75, balanceOf(reopened, 1));
            assertEquals(125, balanceOf(reopened, 2));
            assertEquals(0, balanceOf(reopened, 3));
        }
    }

    @Test
    @DisplayName("Nested transactions share the outer transaction's rollback")
    void nestedTransactionJoinsOuterRollback() throws Exception {
        String dbFile = tempDir.resolve("nested.db").toString();

        try (BankDb db = new BankDb(dbFile)) {
            db.accounts.insert(account(1, "alice", 100));

            assertThrows(RuntimeException.class, () ->
                    db.runTransaction(tx -> {
                        db.accounts.insert(account(2, "bob", 100));

                        // The inner commit is only a depth decrement.
                        db.runTransaction(inner ->
                                db.accounts.insert(account(3, "carol", 100)));

                        throw new RuntimeException("outer failure");
                    }));

            // Both the direct and the nested insert are gone.
            assertTrue(db.accounts.select(id(2), 1).isEmpty(),
                    "outer insert must be rolled back");
            assertTrue(db.accounts.select(id(3), 1).isEmpty(),
                    "nested insert must be rolled back with the outer transaction");
            assertEquals(1, db.accounts.selectAll().size());
        }
    }

    @Test
    @DisplayName("A transaction sees its own writes and can return a value")
    void transactionReturnsValueAndSeesOwnWrites() throws Exception {
        String dbFile = tempDir.resolve("return.db").toString();

        try (BankDb db = new BankDb(dbFile)) {
            db.accounts.insert(account(1, "alice", 100));

            int countInside = db.transaction(tx -> {
                db.accounts.insert(account(2, "bob", 100));
                db.accounts.update(id(1), a -> {
                    a.balance += 50;
                    return a;
                }, 1);

                // Read-your-writes: uncommitted changes are visible inside.
                assertEquals(150, balanceOf(db, 1));
                return db.accounts.selectAll().size();
            });

            assertEquals(2, countInside);
            assertEquals(150, balanceOf(db, 1));
            assertEquals(2, db.accounts.selectAll().size());
        }
    }
}
