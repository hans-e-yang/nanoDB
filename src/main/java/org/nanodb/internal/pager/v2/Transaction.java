package org.nanodb.internal.pager.v2;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/**
 * Stores pending pages and acts as storage for the current transaction
 */
public class Transaction {
    private final Map<Integer, Page> pendingSet = new HashMap<>();

    private int depth = 0;

    public boolean isOngoing() {
        return depth > 0;
    }

    public Transaction begin() {
        depth++;
        return this;
    }

    public Page getPage(int id) { return pendingSet.get(id); }
    public Collection<Page> getAllPendingPages() { return pendingSet.values(); }

    public void markPage(Page page) {
        if (depth > 0) {
            pendingSet.put(page.getId(), page);
        }
    }

    /**    
     * Commits the transaction by reducing the depth. 
     * returns True if the pager should persist results into WAL
     * @see org.nanodb.internal.pager.v2.api.Pager#commit()
     */
    public boolean commit() {
        if (depth > 1) { depth--; }
        return depth == 0;
    }

    public void rollback() {
        for (Page page : getAllPendingPages()) {
            page.undo();
        }
        pendingSet.clear();
        depth = 0;
    }
}
