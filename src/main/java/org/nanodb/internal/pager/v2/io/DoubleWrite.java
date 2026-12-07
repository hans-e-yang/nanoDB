package org.nanodb.internal.pager.v2.io;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.CRC32;

import org.nanodb.internal.pager.v2.Page;
import org.nanodb.utils.NioUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Doublewrite service used by {@link PageIO#sync()}.
 *
 * <p>Dirty pages are written here as full images and forced before they are
 * written to their real locations, so a torn data-page write can be recovered
 * from these copies.</p>
 *
 * <p>Each slot is {@code u32 pageId} followed by one full page image. The file
 * ends with {@code u32 crc32} over every slot; {@link #read()} returns an empty
 * map when the length or CRC is invalid.</p>
 */
public class DoubleWrite {
    private static final Logger LOG = LoggerFactory.getLogger(DoubleWrite.class);

    private final Path path;
    private final int pageSize;
    private final int slotSize;

    public DoubleWrite(Path path, int pageSize) {
        this.path = path;
        this.pageSize = pageSize;
        this.slotSize = Integer.BYTES + pageSize;
    }

    /**
     * Writes full images of the given pages and forces them. An empty
     * collection clears the doublewrite file.
     */
    public void write(Collection<Page> pages) throws IOException {
        try (FileChannel file = FileChannel.open(path,
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING)) {

            if (pages.isEmpty()) {
                LOG.debug("Clearing doublewrite {}", path);
                file.force(true);
                return;
            }

            ByteBuffer slot = ByteBuffer.allocateDirect(slotSize);
            CRC32 crc = new CRC32();
            long position = 0;
            int written = 0;

            for (Page page : pages) {
                // Virtual pages are zero-filled in memory and do not replace an
                // existing on-disk page, so they cannot tear an old image.
                if (page.isVirtual()) {
                    continue;
                }

                slot.clear();
                slot.putInt(page.getId());
                slot.put(page.getData(), 0, pageSize);
                slot.flip();

                crc.update(slot.duplicate());
                NioUtil.writeFully(file, slot, position);
                position += slotSize;
                written++;
            }

            if (position == 0) {
                LOG.debug("No non-virtual pages to write to doublewrite {}", path);
                file.force(true);
                return;
            }

            ByteBuffer crcTrailer = ByteBuffer.allocate(Integer.BYTES);
            crcTrailer.putInt((int) crc.getValue());
            crcTrailer.flip();
            NioUtil.writeFully(file, crcTrailer, position);

            file.force(true);
            LOG.debug("Wrote {} page image(s) to doublewrite {}", written, path);
        }
    }

    /** Reads the doublewrite file into a page-id to page map. 
     * @return empty map if doublewrite is nonexistent or invalid, otherwise Map consisting of doublewrited pages 
     */
    public Map<Integer, Page> read() throws IOException {
        if (Files.notExists(path)) {
            LOG.debug("No doublewrite file at {}", path);
            return Map.of();
        }

        long size = Files.size(path);
        if (size == 0) {
            LOG.trace("Doublewrite {} is empty", path);
            return Map.of();
        }
        if (size < Integer.BYTES) {
            LOG.warn("Ignoring invalid doublewrite {}: {} bytes is smaller than the CRC trailer",
                    path, size);
            return Map.of();
        }

        long slotsSize = size - Integer.BYTES;
        if (slotsSize % slotSize != 0) {
            LOG.warn("Ignoring invalid doublewrite {}: {} slot bytes is not a multiple of {}",
                    path, slotsSize, slotSize);
            return Map.of();
        }

        Map<Integer, Page> pages = new HashMap<>();
        CRC32 crc = new CRC32();

        try (FileChannel file = FileChannel.open(path, StandardOpenOption.READ)) {
            long position = 0;

            while (position < slotsSize) {
                ByteBuffer slot = NioUtil.readFully(file, position, slotSize);

                ByteBuffer crcView = slot.duplicate();
                crcView.flip();
                crc.update(crcView);

                slot.flip();
                int pageId = slot.getInt();

                byte[] data = new byte[pageSize];
                slot.get(data);

                pages.put(pageId, new Page(pageId, data, null, false));
                position += slotSize;
            }

            ByteBuffer crcTrailer = NioUtil.readFully(file, slotsSize, Integer.BYTES).flip();
            if ((int) crc.getValue() != crcTrailer.getInt()) {
                LOG.warn("Ignoring doublewrite {}: CRC mismatch", path);
                return Map.of();
            }
        }

        LOG.debug("Read {} page image(s) from doublewrite {}", pages.size(), path);
        return pages;
    }
}
