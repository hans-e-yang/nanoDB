package org.nanodb.internal.pager.v2.io;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import org.nanodb.internal.pager.v2.Page;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Holds the pager's page cache: committed-but-not-synced dirty pages and
 * clean pages, evicted LRU when full.
 */
public class PageCache {
    private static final Logger LOG = LoggerFactory.getLogger(PageCache.class);

    private static final int MAX_CLEAN_PAGES = 1024;

    private final Map<Integer, Page> dirtyPages = new HashMap<>();

    private final Map<Integer, Page> cleanPages = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Integer, Page> eldest) {
            return size() > MAX_CLEAN_PAGES;
        }
    };

    public Page get(int id) {
        Page page = cleanPages.get(id);
        return page != null ? page : dirtyPages.get(id);
    }

    public void putClean(Page page) {
        LOG.trace("Caching clean page {}", page.getId());
        cleanPages.put(page.getId(), page);
    }

    public void markDirty(Page page) {
        LOG.trace("Marking page {} dirty", page.getId());
        cleanPages.remove(page.getId());
        dirtyPages.put(page.getId(), page);
    }

    public boolean hasDirty() {
        return !dirtyPages.isEmpty();
    }

    public Collection<Page> dirtyPages() {
        return dirtyPages.values();
    }

    /** Moves every synced dirty page into the clean cache. */
    public void dirtyToClean() {
        LOG.debug("Moving {} synced page(s) from dirty to clean cache", dirtyPages.size());
        for (Page page : dirtyPages.values()) {
            cleanPages.put(page.getId(), page);
        }
        dirtyPages.clear();
    }

    /**
     * Drops a clean page so the next read rebuilds it from the data file.
     * Dirty pages are kept: they may still be needed if a delete rolls back.
     */
    public void evictClean(int id) {
        cleanPages.remove(id);
    }

    /** Drops pages from both caches so the next read rebuilds them from the data file. */
    public void evictAll(Collection<Integer> ids) {
        LOG.debug("Evicting {} page(s) from cache", ids.size());
        for (int id : ids) {
            cleanPages.remove(id);
            dirtyPages.remove(id);
        }
    }
}
