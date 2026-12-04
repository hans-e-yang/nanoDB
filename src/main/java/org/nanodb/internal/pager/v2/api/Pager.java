package org.nanodb.internal.pager.v2.api;

import java.util.function.Consumer;
import java.util.function.Function;
import org.nanodb.internal.pager.exceptions.InvalidPageIdException;

/**
 * Minimal page-store contract used by components outside the pager: create,
 * read and delete pages, plus transaction/flush lifecycle.
 *
 * <p>I/O failures are unchecked: a failed commit/sync is fatal for the pager
 * instance and is handled by failing fast and recovering on restart.</p>
 */
public interface Pager extends AutoCloseable {
    Page readPage(int id);

    Page createPage();

    void deletePage(int id) throws InvalidPageIdException;

    int getInitialPageId();

    int getPageSize();

    /** Starts a transaction */
    Pager begin();

    void commit();

    /** Discards the active transaction. */
    void rollback();

    void sync();

    @Override 
    void close();

    default <T> T transaction(Function<Pager, T> f) {
        Pager tx = this.begin();

        try {
            T result = f.apply(tx);
            tx.commit();
            return result;
        } catch (Error | Exception e) {
            tx.rollback();
            throw e;
        }
    }

    default void runTransaction(Consumer<Pager> f) {
        Pager tx = this.begin();

        try {
            f.accept(tx);
            tx.commit();
        } catch (Error | Exception e) {
            tx.rollback();
            throw e;
        }
    }
}
