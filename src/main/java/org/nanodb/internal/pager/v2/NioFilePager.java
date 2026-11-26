package org.nanodb.internal.pager.v2;

import java.io.EOFException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.BitSet;

import org.nanodb.internal.pager.exceptions.PageDataTooLargeException;
import org.nanodb.internal.pager.exceptions.PagePositionOutOfBoundsException;
import org.nanodb.internal.pager.v1.FilePager;
import org.nanodb.internal.pager.v1.Pager;
import org.nanodb.internal.pager.exceptions.InvalidPageIdException;
import org.nanodb.internal.pager.exceptions.NoMorePageAvailableException;
import org.nanodb.utils.Bits;

/**
 * File-backed chunker built on {@link FileChannel} positional I/O.
 *
 * <p>Unlike {@link FilePager}, every read and write passes an explicit file
 * position, so there is no shared seek pointer: concurrent calls do not
 * corrupt each other's offsets.</p>
 *
 * <p>On-disk layout: a fixed {@link NioFileHeader} (64 bytes), then the allocation
 * bitmap, then {@code maxChunks} fixed-size chunks.</p>
 *
 * <p>The constructor's {@code chunkSize} and {@code maxChunks} only apply when the
 * file is created. Once a file exists, its header is authoritative: those values
 * are read back from disk and exposed through {@link #getPageSize()} and
 * {@link #getMaxChunks()}.</p>
 */
public class NioFilePager extends Pager {
    private final FileChannel channel;
    private final NioFileHeader header;
    private final BitSet chunkMap; // Bitmap to track allocated chunks

    public NioFilePager(String filePath, int chunkSize, int maxChunks) throws IOException {
        super(chunkSize);

        channel = FileChannel.open(
                Paths.get(filePath),
                StandardOpenOption.CREATE,
                StandardOpenOption.READ,
                StandardOpenOption.WRITE
        );

        try {
            long fileSize = channel.size();
            if (fileSize == 0) {
                header = NioFileHeader.create(this.pageSize, maxChunks);
                chunkMap = new BitSet(header.maxChunks);
                writeHeader();
                writeBitmapToFile();
                // Create new chunk always gets the earliest free chunk, so this creates chunk 0
                createNewPage();
            } else {
                header = readHeader();
                this.pageSize = header.chunkSize; // the file wins over the constructor arguments
                chunkMap = new BitSet(header.maxChunks);
                loadBitmap(fileSize);
            }
        } catch (IOException | RuntimeException e) {
            try {
                channel.close();
            } catch (IOException ignored) {
                // the original failure is what matters
            }
            throw e;
        }
    }

    public int getMaxChunks() {
        return header.maxChunks;
    }

    private void writeHeader() throws IOException {
        writeFully(ByteBuffer.wrap(header.toBytes()), 0);
    }

    private NioFileHeader readHeader() throws IOException {
        if (channel.size() < NioFileHeader.HEADER_SIZE) {
            throw new IOException("Truncated NanoDB file: " + channel.size() + " bytes is smaller than the header");
        }
        ByteBuffer buffer = ByteBuffer.allocate(NioFileHeader.HEADER_SIZE);
        readFully(buffer, 0);
        NioFileHeader read = NioFileHeader.fromBytes(buffer.array());
        read.validate();
        return read;
    }

    private void loadBitmap(long fileSize) throws IOException {
        if (fileSize < header.dataStart()) {
            throw new IOException("Truncated NanoDB file: " + fileSize + " bytes is smaller than header + bitmap ("
                    + header.dataStart() + ")");
        }
        ByteBuffer bitmapData = ByteBuffer.allocate(header.bitmapBytes);
        readFully(bitmapData, NioFileHeader.HEADER_SIZE);
        chunkMap.or(Bits.fromBytes(bitmapData.array(), header.maxChunks)); // chunkMap starts empty
    }

    private void writeBitmapToFile() throws IOException {
        writeFully(ByteBuffer.wrap(Bits.toBytes(chunkMap, header.bitmapBytes)), NioFileHeader.HEADER_SIZE);
    }

    @Override
    public byte[] getPage(int id) throws InvalidPageIdException {
        if (id < 0 || id >= header.maxChunks || !chunkMap.get(id)) {
            throw new InvalidPageIdException("ID of Chunk doesn't exist or is deleted.");
        }

        ByteBuffer chunkData = ByteBuffer.allocate(pageSize);
        try {
            readFully(chunkData, getChunkOffset(id));
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read chunk " + id, e);
        }
        return chunkData.array();
    }

    private long getChunkOffset(int id) {
        return (long) header.dataStart() + (long) id * pageSize;
    }

    @Override
    public int getInitialPageId() {
        return 0; // Assuming the initial chunk is always ID 0
    }

    @Override
    public int createNewPage() {
        for (int i = 0; i < header.maxChunks; i++) {
            if (!chunkMap.get(i)) { // Find a free chunk
                chunkMap.set(i); // Mark this chunk as used
                try {
                    ByteBuffer emptyChunk = ByteBuffer.allocate(pageSize);
                    writeFully(emptyChunk, getChunkOffset(i));
                    writeBitmapToFile(); // Update the bitmap in the file
                } catch (IOException e) {
                    chunkMap.clear(i);
                    throw new UncheckedIOException("Failed to allocate chunk " + i, e);
                }
                return i; // Return the ID of the new chunk
            }
        }
        throw new NoMorePageAvailableException("No more chunks available."); // No available space
    }

    @Override
    public void deletePage(int id) throws InvalidPageIdException {
        if (id < 0 || id >= header.maxChunks || !chunkMap.get(id)) {
            throw new InvalidPageIdException("ID of Chunk doesn't exist or is deleted.");
        }
        chunkMap.clear(id); // Mark the chunk as free

        try {
            writeBitmapToFile(); // Update the bitmap in the file
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to free chunk " + id, e);
        }
    }

    @Override
    public void updatePage(int id, int startPosition, byte[] data)
            throws InvalidPageIdException, PagePositionOutOfBoundsException, PageDataTooLargeException {

        if (id < 0 || id >= header.maxChunks || !chunkMap.get(id)) {
            throw new InvalidPageIdException("ID of Chunk doesn't exist or is deleted.");
        }
        if (startPosition < 0 || startPosition >= pageSize) {
            throw new PagePositionOutOfBoundsException("StartPosition is outside of chunk bounds.");
        }
        if (startPosition + data.length > pageSize) {
            throw new PageDataTooLargeException("Data given writes over the chunk end.");
        }

        try {
            writeFully(ByteBuffer.wrap(data), getChunkOffset(id) + startPosition);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to update chunk " + id, e);
        }
    }

    // FileChannel positional reads/writes may transfer fewer bytes than requested.
    private void readFully(ByteBuffer buffer, long position) throws IOException {
        long pos = position;
        while (buffer.hasRemaining()) {
            int read = channel.read(buffer, pos);
            if (read < 0) {
                throw new EOFException("Reached end of file at " + pos + " while reading " + buffer.remaining() + " more bytes");
            }
            pos += read;
        }
    }

    private void writeFully(ByteBuffer buffer, long position) throws IOException {
        long pos = position;
        while (buffer.hasRemaining()) {
            pos += channel.write(buffer, pos);
        }
    }

    @Override
    public void close() throws IOException {
        channel.close();
    }
}
