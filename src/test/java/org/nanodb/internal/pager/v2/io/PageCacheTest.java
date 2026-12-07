package org.nanodb.internal.pager.v2.io;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.nanodb.internal.pager.v2.Page;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

public class PageCacheTest {

    @Test
    public void evictCleanRemovesOnlyCleanPages() {
        PageCache cache = new PageCache();
        Page clean = new Page(1, new byte[16], null, false);
        Page dirty = new Page(2, new byte[16], null, false);

        cache.putClean(clean);
        cache.markDirty(dirty);

        cache.evictClean(1);
        assertNull(cache.get(1));

        cache.evictClean(2);
        assertSame(dirty, cache.get(2), "dirty pages stay available for rollback");
    }

    @Test
    public void evictAllRemovesCleanAndDirtyPages() {
        PageCache cache = new PageCache();
        Page clean = new Page(1, new byte[16], null, false);
        Page dirty = new Page(2, new byte[16], null, false);

        cache.putClean(clean);
        cache.markDirty(dirty);

        cache.evictAll(List.of(1, 2));
        assertNull(cache.get(1));
        assertNull(cache.get(2));
    }
}
