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
 * <p>On-disk layout is identical to {@link FileChunker}: a bitmap header
 * followed by fixed-size chunks.</p>
 */
public class NioFileChunker extends Chunker {
    private final FileChannel channel;
    private final BitSet chunkMap; // Bitmap to track allocated chunks

    public NioFileChunker(String filePath, int chunkSize, int maxChunks) throws IOException {
        super(chunkSize);

        channel = FileChannel.open(
                Paths.get(filePath),
                StandardOpenOption.CREATE,
                StandardOpenOption.READ,
                StandardOpenOption.WRITE
        );

        this.chunkMap = new BitSet(maxChunks);
        if (channel.size() < getChunkMapSizeBytes()) {
            initializeBitmap();
        } else {
            loadBitmap();
        }
    }

    private int getChunkMapSizeBytes() {return (chunkMap.size()/8) + 1;}

    private void initializeBitmap() throws IOException {
        writeBitmapToFile();
        // Create the initial chunk 0
        // Create new chunk always gets the earliest chunk, so this will create chunk 0
        createNewChunk();
    }

    private void loadBitmap() throws IOException {
        ByteBuffer bitmapData = ByteBuffer.allocate(getChunkMapSizeBytes());
        readFully(bitmapData, 0);
        for (int i = 0; i < chunkMap.size(); i++) {
            chunkMap.set(i, (bitmapData.get(i / 8) & (1 << (i % 8))) != 0);
        }
    }

    private void writeBitmapToFile() throws IOException {
        ByteBuffer bitmapData = ByteBuffer.allocate(getChunkMapSizeBytes());
        for (int i = 0; i < chunkMap.size(); i++) {
            if (chunkMap.get(i)) {
                bitmapData.put(i / 8, (byte) (bitmapData.get(i / 8) | (1 << (i % 8))));
            }
        }
        writeFully(bitmapData, 0);
    }

    @Override
    public byte[] getChunk(int id) throws InvalidChunkIdException {
        if (id < 0 || id >= chunkMap.size() || !chunkMap.get(id)) {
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
        return getChunkMapSizeBytes() + (long) id * chunkSize; // Offset considering the bitmap header
    }

    @Override
    public int getInitialChunkId() {
        return 0; // Assuming the initial chunk is always ID 0
    }

    @Override
    public int createNewChunk() {
        for (int i = 0; i < chunkMap.size(); i++) {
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
        if (id < 0 || id >= chunkMap.size() || !chunkMap.get(id)) {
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

        if (id < 0 || id >= chunkMap.size() || !chunkMap.get(id)) {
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
