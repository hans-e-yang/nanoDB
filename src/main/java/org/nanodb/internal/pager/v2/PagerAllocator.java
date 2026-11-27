package org.nanodb.internal.pager.v2;

import org.nanodb.internal.pager.Page;
import org.nanodb.internal.pager.exceptions.InvalidPageIdException;

/**
 * Bitmap-backed page allocator. The bitmap lives in page 0 and in every
 * {@code pageSize * 8}th page after it. Bit 0 of each bitmap page is the bitmap
 * page itself, so page 0 is always allocated.
 */
public class PagerAllocator {
    private final PagerSystem pager;
    private final int pagesPerBitmap;
    private final int initialPageId;

    public PagerAllocator(PagerSystem pager) {
        this.pager = pager;
        this.pagesPerBitmap = pager.getPageSize() * 8;

        if (!exists(0)) {
            pager.newPage(0).writeBit(0, true);
        }

        initialPageId = 1;
        if (!pager.readPage(0).readBit(1)) {
            createPage();
        }
    }

    public int getInitialPageId() {
        return initialPageId;
    }

    public int createPage() {
        for (int chunkStart = 0; ; chunkStart += pagesPerBitmap) {
            if (!exists(chunkStart)) {
                Page bitmap = pager.newPage(chunkStart);
                bitmap.writeBit(0, true);
                bitmap.writeBit(1, true);
                pager.newPage(chunkStart + 1);
                return chunkStart + 1;
            }

            Page bitmap = pager.readPage(chunkStart);
            for (int bit = 0; bit < pagesPerBitmap; bit++) {
                if (!bitmap.readBit(bit)) {
                    bitmap.writeBit(bit, true);
                    int pageId = chunkStart + bit;
                    pager.newPage(pageId);
                    return pageId;
                }
            }
        }
    }

    public void deletePage(int pageId) throws InvalidPageIdException {
        int chunkStart = (pageId / pagesPerBitmap) * pagesPerBitmap;
        int bit = pageId - chunkStart;

        if (bit == 0) {
            throw new InvalidPageIdException("Page " + pageId + " is a bitmap page.");
        }
        if (!exists(chunkStart)) {
            throw new InvalidPageIdException("Page " + pageId + " does not exist.");
        }

        Page bitmap = pager.readPage(chunkStart);
        if (!bitmap.readBit(bit)) {
            throw new InvalidPageIdException("Page " + pageId + " is not allocated.");
        }
        bitmap.writeBit(bit, false);
    }

    public boolean isAllocated(int pageId) {
        if (pageId < 0) {
            return false;
        }
        int chunkStart = (pageId / pagesPerBitmap) * pagesPerBitmap;
        if (!exists(chunkStart)) {
            return false;
        }
        return pager.readPage(chunkStart).readBit(pageId - chunkStart);
    }

    private boolean exists(int pageId) {
        return pager.isLoaded(pageId) || pager.hasPage(pageId);
    }
}
