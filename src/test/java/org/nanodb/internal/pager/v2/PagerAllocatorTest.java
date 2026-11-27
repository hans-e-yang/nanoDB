package org.nanodb.internal.pager.v2;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

public class PagerAllocatorTest {

    @Test
    public void allocatesAndFreesPages(@TempDir Path dir) throws Exception {
        PagerSystem pager = new PagerSystem(dir.resolve("alloc.ndb").toString(), 4096);
        try {
            PagerAllocator alloc = pager.allocator();

            assertTrue(alloc.isAllocated(0)); // the bitmap page itself
            assertTrue(alloc.isAllocated(1)); // reserved initial page
            assertEquals(1, pager.getInitialPageId());

            int first = pager.createNewPage();
            assertEquals(2, first);
            assertTrue(alloc.isAllocated(first));

            int second = pager.createNewPage();
            assertEquals(3, second);

            pager.deletePage(first);
            assertFalse(alloc.isAllocated(first));
            assertEquals(first, pager.createNewPage()); // frees are reusable
        } finally {
            pager.close();
        }
    }

    @Test
    public void persistsAllocationAcrossReopen(@TempDir Path dir) throws Exception {
        String file = dir.resolve("alloc-reopen.ndb").toString();

        PagerSystem first = new PagerSystem(file, 4096);
        int page;
        try {
            page = first.createNewPage();
        } finally {
            first.close();
        }

        PagerSystem reopened = new PagerSystem(file, 4096);
        try {
            PagerAllocator alloc = reopened.allocator();
            assertTrue(alloc.isAllocated(0));
            assertTrue(alloc.isAllocated(1));
            assertTrue(alloc.isAllocated(page));
        } finally {
            reopened.close();
        }
    }
}
