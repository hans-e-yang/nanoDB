package org.nanodb.internal.pager.v2;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import org.nanodb.internal.pager.exceptions.InvalidPageIdException;
import org.nanodb.internal.pager.v2.api.Page;
import org.nanodb.internal.pager.v2.api.Pager;
import org.nanodb.internal.pager.v2.io.PageIO;

/**
 * Thin transaction view over {@link PageIO}. It only tracks nesting depth and
 * the pages written by this transaction; the pages themselves hold the undo
 * images. Only one instance is active at a time.
 */
public class Transaction implements Pager {
    private final PageIO pager;
    private final Map<Integer, org.nanodb.internal.pager.v2.Page> pendingSet = new HashMap<>();

    private int depth = 1;

    public Transaction(PageIO pager) {
        this.pager = pager;
        pager.beginTransaction(this);
    }

    @Override
    public Transaction begin() {
        if (depth == 0) {
            pager.beginTransaction(this);
        }
        depth++;
        return this;
    }

    @Override
    public Page readPage(int id) {
        return pager.readPage(id);
    }

    @Override
    public Page createPage() {
        return pager.createPage();
    }

    @Override
    public void deletePage(int id) throws InvalidPageIdException {
        pager.deletePage(id);
    }

    @Override
    public int getInitialPageId() {
        return pager.getInitialPageId();
    }

    @Override
    public int getPageSize() {
        return pager.getPageSize();
    }

    @Override
    public void commit() {
        if (depth > 1) {
            depth--;
            return;
        }
        if (depth == 0) {
            return;
        }

        pager.commit(pendingSet.values());
        pendingSet.clear();
        depth = 0;
        pager.endTransaction(this);
    }

    @Override
    public void rollback() {
        if (depth == 0) {
            return;
        }

        pager.rollback(pendingSet.values());
        pendingSet.clear();
        depth = 0;
        pager.endTransaction(this);
    }

    @Override
    public void sync() {
        if (depth > 0) {
            throw new IllegalStateException("Cannot sync while a transaction is open");
        }
        pager.sync();
    }

    @Override
    public void close() {
        rollback();
        pager.close();
    }

    /** Called by a page on its first write so the transaction records the page. */
    public void markPending(org.nanodb.internal.pager.v2.Page page) {
        pendingSet.put(page.getId(), page);
    }
}
