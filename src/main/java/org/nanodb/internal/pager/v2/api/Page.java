package org.nanodb.internal.pager.v2.api;

import java.nio.ByteBuffer;

import org.nanodb.internal.primitives.DataType;

/**
 * Minimal page contract used by components outside the pager.
 *
 * <p>Pager internals such as dirty-range tracking and WAL bookkeeping stay in
 * the implementation.</p>
 */
public interface Page {
    int getId();

    int getPosition();

    Page seek(int position);

    /** Reads datatype from the current pointer offset. 
     * {@code seek(int)} must preceed this since pointer offsets are shared.
     */
    <T> T read(DataType<T> type);
    <T> T read(DataType<T> type, int offset);

    /** writes datatype at the current pointer offset. 
     * {@code seek(int)} must preceed this since pointer offsets are shared.
     */
    <T> Page write(DataType<T> type, T value);
    <T> Page write(DataType<T> type, T value, int offset);


    byte[] getData();

    ByteBuffer getBuffer();

    Page writeBytes(int offset, byte[] data);

    /**
     * Copies {@code length} bytes from {@code srcOffset} to {@code destOffset}
     * within the page, like {@link System#arraycopy}. The move is overlap-safe,
     * so shifting an array left or right in place works.
     */
    Page moveBytes(int srcOffset, int destOffset, int length);

    void undo();
}
