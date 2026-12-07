package org.nanodb.internal.pager.v2;

import java.util.ArrayList;
import java.util.List;

import org.nanodb.internal.pager.exceptions.InvalidPageIdException;
import org.nanodb.internal.pager.v2.io.PageIO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Bitmap-backed page allocator. The bitmap lives in page 0 and in every
 * {@code pageSize * 8}th page after it. Bit 0 of each bitmap page is the bitmap
 * page itself, so page 0 is always allocated.
 */
public class PageAllocator {
    private static final Logger LOG = LoggerFactory.getLogger(PageAllocator.class);

    private final PageIO pager;
    private final int pagesPerBitmap;
    private final int initialPageId = 1;
    private final List<Page> bitmaps = new ArrayList<>();

    /** Loads all bitmaps until the page doesn't exist in disk */
    private void loadBitmaps() {
        for (int bitmapId = 0; ; bitmapId += pagesPerBitmap) {
            Page page = pager.readPageIfAllocated(bitmapId);

            // Bit 0 of a bitmap page marks the bitmap page itself. It is still
            // needed during bootstrap, when the allocator check is bypassed.
            if (page == null || !page.readBit(0)) {
                break;
            }
            bitmaps.add(page);
        }
    }

    public PageAllocator(PageIO pager) {
        this.pager = pager;
        this.pagesPerBitmap = pager.getHeader().getPageSize() * 8;

        // Load all existing bitmaps
        loadBitmaps();
        LOG.debug("Loaded {} allocation bitmap page(s) ({} pages per bitmap)",
                bitmaps.size(), pagesPerBitmap);

        // No bitmap page was loaded, so this is a new file. createPage()
        // initializes page 0 as the first bitmap and reserves page 1.
        if (bitmaps.isEmpty()) {
            LOG.debug("Creating initial allocation bitmap");
            createPage();
        }
    }

    public int getInitialPageId() {
        return initialPageId;
    }

    /** True when {@code pageId} is marked allocated in the bitmap. */
    public boolean isAllocated(int pageId) {
        if (pageId < 0) {
            return false;
        }

        int chunkStart = (pageId / pagesPerBitmap) * pagesPerBitmap;
        int index = chunkStart / pagesPerBitmap;
        if (index >= bitmaps.size()) {
            return false;
        }

        int bit = pageId - chunkStart;
        return bitmaps.get(index).readBit(bit);
    }

    /** Snapshot of the part of allocator state that page undo does not cover. */
    public int bitmapCount() {
        return bitmaps.size();
    }

    /** Drops bitmap pages added after the snapshot, e.g. when a transaction rolls back. */
    public void restoreBitmapCount(int count) {
        if (count < 0 || count > bitmaps.size()) {
            throw new IllegalArgumentException("Invalid bitmap count: " + count);
        }
        bitmaps.subList(count, bitmaps.size()).clear();
    }


    public Page createPage() {
        int chunkStart = 0;
        for (Page bitmap : bitmaps) {
            for (int bit = 0; bit < pagesPerBitmap; bit++) {
                if (!bitmap.readBit(bit)) {
                    bitmap.writeBit(bit, true);
                    int pageId = chunkStart + bit;
                    LOG.trace("Allocated page {} from bitmap at {}", pageId, chunkStart);
                    return pager.readPage(pageId);
                }
            }
            chunkStart += pagesPerBitmap;
        }

        // Every loaded bitmap is full, so this page becomes the next bitmap page.
        // It is not allocated yet, so it cannot go through readPage(); ask the
        // pager for a blank virtual page instead of constructing one here.
        LOG.debug("Allocation bitmaps full; creating bitmap page at {}", chunkStart);
        Page bitmap = pager.createBlankPage(chunkStart);
        bitmap.writeBit(0, true);
        bitmap.writeBit(1, true);
        bitmaps.add(bitmap);

        // Return the next page
        return pager.readPage(chunkStart + 1);
    }

    /**
     * Deletes page by toggling the bitmap. If page is not allocated, it is a noop.
     * @param pageId - Page id to delete
     * @throws InvalidPageIdException - Throws if the pageId is a bitmap ID
     */
    public void deletePage(int pageId) throws InvalidPageIdException {
        if (pageId < 0) {
            throw new InvalidPageIdException("Page IDs cannot be negative.");
        }

        int chunkStart = (pageId / pagesPerBitmap) * pagesPerBitmap;
        int bit = pageId - chunkStart;

        if (bit == 0) {
            throw new InvalidPageIdException("Page " + pageId + " is a bitmap page.");
        }

        int index = chunkStart / pagesPerBitmap;
        if (index >= bitmaps.size()) {
            LOG.trace("Page {} was never allocated; delete is a no-op", pageId);
            return; // no bitmap for this range, so the page was never allocated
        }

        Page bitmap = bitmaps.get(index);
        if (bitmap.readBit(bit)) {
            bitmap.writeBit(bit, false);
            LOG.trace("Deleted page {}", pageId);
        } else {
            LOG.trace("Page {} was already free", pageId);
        }
    }
}
