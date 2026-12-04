package org.nanodb.internal.pager.v2;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nanodb.internal.pager.v2.io.PageIO;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class PagerAllocatorTest {

    @Test
    public void allocatesAndFreesPages(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("alloc.ndb").toString(), 4096)) {
            pager.begin();
            PageAllocator alloc = new PageAllocator(pager);

            assertTrue(pager.readPage(0).readBit(0)); // the bitmap page itself
            assertTrue(pager.readPage(0).readBit(1)); // reserved initial page
            assertEquals(1, alloc.getInitialPageId());

            int first = alloc.createPage().getId();
            assertEquals(2, first);
            assertTrue(pager.readPage(0).readBit(first));

            int second = alloc.createPage().getId();
            assertEquals(3, second);

            alloc.deletePage(first);
            assertFalse(pager.readPage(0).readBit(first));
            assertEquals(first, alloc.createPage().getId()); // frees are reusable
            pager.commit();
        }
    }

    @Test
    public void persistsAllocationAcrossReopen(@TempDir Path dir) throws Exception {
        String file = dir.resolve("alloc-reopen.ndb").toString();

        int page;
        try (PageIO pager = new PageIO(file, 4096)) {
            pager.begin();
            page = new PageAllocator(pager).createPage().getId();
            pager.commit();
            pager.sync();
        }

        try (PageIO reopened = new PageIO(file, 4096)) {
            assertTrue(reopened.readPage(0).readBit(0));
            assertTrue(reopened.readPage(0).readBit(1));
            assertTrue(reopened.readPage(0).readBit(page));
        }
    }
}
