package org.nanodb.internal.primitives;

import java.nio.ByteBuffer;

public class Int32Type implements DataType<Integer> {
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

    @Override
    public <T> T accept(DataTypeVisitor<T> visitor) {return visitor.visit(this);}
}
