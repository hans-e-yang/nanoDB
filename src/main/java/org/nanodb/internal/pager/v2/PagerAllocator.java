package org.nanodb.internal.pager.v2;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.nanodb.internal.pager.exceptions.InvalidPageIdException;
import org.nanodb.internal.pager.v2.io.PageIO;

/**
 * Bitmap-backed page allocator. The bitmap lives in page 0 and in every
 * {@code pageSize * 8}th page after it. Bit 0 of each bitmap page is the bitmap
 * page itself, so page 0 is always allocated.
 */
public class PagerAllocator {
    private final PageIO pager;
    private final int pagesPerBitmap;
    private final int initialPageId;
    private final List<Page> bitmaps = new ArrayList<>();

    /** Loads all bitmaps until the page doesn't exist in disk */
    private void loadBitmaps() {
        var bitmapId = 0;
        for (var page = pager.readPage(bitmapId); page.readBit(0); bitmapId += pagesPerBitmap) {
            bitmaps.add(page);
        }
    }

    public PagerAllocator(PageIO pager) {
        this.pager = pager;
        this.pagesPerBitmap = pager.getHeader().getPageSize() * 8;

        loadBitmaps();
        pager.readPage(0);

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

    /**
     * Deletes page by toggling the bitmap. If page is not allocated, it is a noop.
     * @param pageId - Page id to delete
     * @throws InvalidPageIdException - Throws if the pageId is a bitmap ID
     */
    public void deletePage(int pageId) throws InvalidPageIdException {
        int chunkStart = (pageId / pagesPerBitmap) * pagesPerBitmap;
        int bit = pageId - chunkStart;

        if (bit == 0) {
            throw new InvalidPageIdException("Page " + pageId + " is a bitmap page.");
        }

        Page bitmap = pager.readPage(chunkStart);
        if (bitmap.readBit(bit)) bitmap.writeBit(bit, false);
    }
}
