package org.nanodb.internal.primitives;

import java.nio.ByteBuffer;

public class BytesType implements DataType<byte[]> {
    private final int length;

    public BytesType(int length) {
        this.length = length;
    }

    public int getLength() {return length;}

    @Override
    public byte[] fromBytes(ByteBuffer bytes, int offset) {
        checkBounds(bytes, offset);

        byte[] data = new byte[length];
        ByteBuffer source = bytes.duplicate();
        source.position(offset);
        source.get(data);
        return data;
    }

    @Override
    public void writeBytes(ByteBuffer bytes, int offset, byte[] data) {
        checkBounds(bytes, offset);

        int copied = Math.min(data.length, length);
        ByteBuffer target = bytes.duplicate();
        target.position(offset);
        target.put(data, 0, copied);
        for (int i = copied; i < length; i++) {
            target.put((byte) 0);
        }
    }

    @Override
    public int byteSize() {
        return length;
    }

    private void checkBounds(ByteBuffer bytes, int offset) {
        if (offset < 0 || offset + length > bytes.limit()) {
            throw new ArrayIndexOutOfBoundsException(
                    "Requested range offset=" + offset + ", length=" + length + " exceeds buffer limit=" + bytes.limit());
        }
    }

    @Override
    public <T> T accept(DataTypeVisitor<T> visitor) {return visitor.visit(this);}
}
