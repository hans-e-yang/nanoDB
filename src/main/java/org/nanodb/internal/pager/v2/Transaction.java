package org.nanodb.internal.pager.v2;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Stores pending pages and acts as storage for the current transaction.
 * The transaction is a flat transaction, nested begins cause depth to increase and every commit decreases depth.
 * When depth is 0, commit all transactions at once (basically equal to the outermost transaction).
 * A rollback will rollback the outermost transaction into the initial state.
 */
public class Transaction {
    private static final Logger LOG = LoggerFactory.getLogger(Transaction.class);

    private final Map<Integer, Page> pendingSet = new HashMap<>();

    private int depth = 0;

    public boolean isOngoing() {
        return depth > 0;
    }

    /** Current nesting depth; 0 means no active transaction. */
    public int depth() {
        return depth;
    }

    public Transaction begin() {
        depth++;
        LOG.trace("Transaction begin (depth={})", depth);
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
        if (depth == 0) return false; // No ongoing transactions mean no commits
        if (depth >= 1) { depth--; }
        LOG.trace("Transaction commit (depth={}, pending={})", depth, pendingSet.size());
        return depth == 0;
    }

    public void rollback() {
        LOG.debug("Rolling back {} pending page(s)", pendingSet.size());
        for (Page page : getAllPendingPages()) {
            page.undo();
        }
        end();
    }

    public void end() {
        pendingSet.clear();
        depth = 0;
    }
}
