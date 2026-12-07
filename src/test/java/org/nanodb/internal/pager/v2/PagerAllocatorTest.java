package org.nanodb.internal.pager.v2;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nanodb.internal.pager.exceptions.InvalidPageIdException;
import org.nanodb.internal.pager.v2.io.PageIO;
import org.nanodb.internal.primitives.Int32Type;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
    public void isAllocatedTracksTheBitmap(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("alloc-track.ndb").toString(), 4096)) {
            pager.begin();
            PageAllocator alloc = new PageAllocator(pager);

            assertTrue(alloc.isAllocated(0), "page 0 is the bitmap itself");
            assertTrue(alloc.isAllocated(1), "page 1 is the reserved initial page");
            assertFalse(alloc.isAllocated(-1));
            assertFalse(alloc.isAllocated(1_000_000), "no bitmap covers this range");

            int id = alloc.createPage().getId();
            assertTrue(alloc.isAllocated(id));

            alloc.deletePage(id);
            assertFalse(alloc.isAllocated(id));

            pager.commit();
        }
    }

    @Test
    public void deletedPageReadThrowsAndRollbackRestoresIt(@TempDir Path dir) throws Exception {
        Int32Type int32 = new Int32Type();

        try (PageIO pager = new PageIO(dir.resolve("alloc-delete.ndb").toString(), 4096)) {
            pager.begin();
            int id = pager.createPage().getId();
            pager.readPage(id).seek(0).write(int32, 42);
            pager.commit();
            pager.sync();

            pager.begin();
            pager.deletePage(id);
            assertThrows(InvalidPageIdException.class, () -> pager.readPage(id),
                    "a freed page must not be readable");
            pager.rollback();

            assertEquals(42, pager.readPage(id).seek(0).read(int32),
                    "rollback restores the page and its contents");
        }
    }

    @Test
    public void dirtyPageSurvivesDeleteRollback(@TempDir Path dir) throws Exception {
        Int32Type int32 = new Int32Type();

        try (PageIO pager = new PageIO(dir.resolve("alloc-delete-dirty.ndb").toString(), 4096)) {
            pager.begin();
            int id = pager.createPage().getId();
            pager.readPage(id).seek(0).write(int32, 7);
            pager.commit(); // dirty on purpose: not synced to the data file

            pager.begin();
            pager.deletePage(id);
            assertThrows(InvalidPageIdException.class, () -> pager.readPage(id));
            pager.rollback();

            assertEquals(7, pager.readPage(id).seek(0).read(int32),
                    "dirty pages stay cached so a delete rollback can restore them");
        }
    }

    @Test
    public void unallocatedPageReadThrows(@TempDir Path dir) throws Exception {
        try (PageIO pager = new PageIO(dir.resolve("alloc-unallocated.ndb").toString(), 4096)) {
            assertThrows(InvalidPageIdException.class, () -> pager.readPage(999),
                    "unallocated page ids must not be readable");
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
