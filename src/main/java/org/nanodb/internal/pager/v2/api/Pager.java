package org.nanodb.internal.pager.v2.api;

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

    /** Starts a transaction, or returns the active one. */
    Pager begin();

    void commit();

    /** Discards the active transaction. */
    void rollback();

    void sync();

    @Override
    void close();
}
