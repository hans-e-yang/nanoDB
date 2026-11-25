package org.nanodb.internal.chunker;

import java.io.EOFException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.BitSet;

/**
 * File-backed chunker built on {@link FileChannel} positional I/O.
 *
 * <p>Unlike {@link FileChunker}, every read and write passes an explicit file
 * position, so there is no shared seek pointer: concurrent calls do not
 * corrupt each other's offsets.</p>
 *
 * <p>On-disk layout: a fixed {@link NioFileHeader} (64 bytes), then the allocation
 * bitmap, then {@code maxChunks} fixed-size chunks.</p>
 *
 * <p>The constructor's {@code chunkSize} and {@code maxChunks} only apply when the
 * file is created. Once a file exists, its header is authoritative: those values
 * are read back from disk and exposed through {@link #getChunkSize()} and
 * {@link #getMaxChunks()}.</p>
 */
public class NioFileChunker extends Chunker {
    private final FileChannel channel;
    private final NioFileHeader header;
    private final BitSet chunkMap; // Bitmap to track allocated chunks

    public NioFileChunker(String filePath, int chunkSize, int maxChunks) throws IOException {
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
                header = NioFileHeader.create(this.chunkSize, maxChunks);
                chunkMap = new BitSet(header.maxChunks);
                writeHeader();
                writeBitmapToFile();
                // Create new chunk always gets the earliest free chunk, so this creates chunk 0
                createNewChunk();
            } else {
                header = readHeader();
                this.chunkSize = header.chunkSize; // the file wins over the constructor arguments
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
        byte[] bytes = bitmapData.array();
        for (int i = 0; i < header.maxChunks; i++) {
            chunkMap.set(i, (bytes[i / 8] & (1 << (i % 8))) != 0);
        }
    }

    private void writeBitmapToFile() throws IOException {
        ByteBuffer bitmapData = ByteBuffer.allocate(header.bitmapBytes);
        for (int i = 0; i < header.maxChunks; i++) {
            if (chunkMap.get(i)) {
                bitmapData.put(i / 8, (byte) (bitmapData.get(i / 8) | (1 << (i % 8))));
            }
        }
        writeFully(bitmapData, NioFileHeader.HEADER_SIZE);
    }

    @Override
    public byte[] getChunk(int id) throws InvalidChunkIdException {
        if (id < 0 || id >= header.maxChunks || !chunkMap.get(id)) {
            throw new InvalidChunkIdException("ID of Chunk doesn't exist or is deleted.");
        }

        ByteBuffer chunkData = ByteBuffer.allocate(chunkSize);
        try {
            readFully(chunkData, getChunkOffset(id));
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read chunk " + id, e);
        }
        return chunkData.array();
    }

    private long getChunkOffset(int id) {
        return (long) header.dataStart() + (long) id * chunkSize;
    }

    @Override
    public int getInitialChunkId() {
        return 0; // Assuming the initial chunk is always ID 0
    }

    @Override
    public int createNewChunk() {
        for (int i = 0; i < header.maxChunks; i++) {
            if (!chunkMap.get(i)) { // Find a free chunk
                chunkMap.set(i); // Mark this chunk as used
                try {
                    ByteBuffer emptyChunk = ByteBuffer.allocate(chunkSize);
                    writeFully(emptyChunk, getChunkOffset(i));
                    writeBitmapToFile(); // Update the bitmap in the file
                } catch (IOException e) {
                    chunkMap.clear(i);
                    throw new UncheckedIOException("Failed to allocate chunk " + i, e);
                }
                return i; // Return the ID of the new chunk
            }
        }
        throw new NoMoreChunksAvailableException("No more chunks available."); // No available space
    }

    @Override
    public void deleteChunk(int id) throws InvalidChunkIdException {
        if (id < 0 || id >= header.maxChunks || !chunkMap.get(id)) {
            throw new InvalidChunkIdException("ID of Chunk doesn't exist or is deleted.");
        }
        chunkMap.clear(id); // Mark the chunk as free

        try {
            writeBitmapToFile(); // Update the bitmap in the file
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to free chunk " + id, e);
        }
    }

    @Override
    public void updateChunk(int id, int startPosition, byte[] data)
            throws InvalidChunkIdException, ChunkPositionOutOfBoundsException, ChunkDataTooLargeException {

        if (id < 0 || id >= header.maxChunks || !chunkMap.get(id)) {
            throw new InvalidChunkIdException("ID of Chunk doesn't exist or is deleted.");
        }
        if (startPosition < 0 || startPosition >= chunkSize) {
            throw new ChunkPositionOutOfBoundsException("StartPosition is outside of chunk bounds.");
        }
        if (startPosition + data.length > chunkSize) {
            throw new ChunkDataTooLargeException("Data given writes over the chunk end.");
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
