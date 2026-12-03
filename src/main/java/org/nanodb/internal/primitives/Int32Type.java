package org.nanodb.internal.primitives;

import java.nio.ByteBuffer;

public final class Int32Type implements DataType<Integer> {
    public static final Int32Type instance = new Int32Type();

    @Override
    public Integer fromBytes(ByteBuffer bytes, int offset) {
        return bytes.getInt(offset);
    }

    @Override
    public void writeBytes(ByteBuffer bytes, int offset, Integer data) {
        bytes.putInt(offset, data);
    }

    @Override
    public int byteSize() {
        return Integer.BYTES;
    }
}
