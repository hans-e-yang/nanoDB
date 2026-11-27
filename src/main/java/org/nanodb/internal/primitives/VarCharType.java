package org.nanodb.internal.primitives;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

public class VarCharType implements DataType<String> {
    private final int length;

    public VarCharType(int length) {
        this.length = length;
    }

    public int getLength() {return length;}

    @Override
    public String fromBytes(ByteBuffer bytes, int offset) {
        checkBounds(bytes, offset);
        byte[] data = new byte[length];
        ByteBuffer source = bytes.duplicate();
        source.position(offset);
        source.get(data);
        return new String(data, StandardCharsets.UTF_8).trim();
    }

    @Override
    public void writeBytes(ByteBuffer bytes, int offset, String data) {
        checkBounds(bytes, offset);

        byte[] stringBytes = data.getBytes(StandardCharsets.UTF_8);
        int copied = Math.min(stringBytes.length, length);

        ByteBuffer target = bytes.duplicate();
        target.position(offset);
        target.put(stringBytes, 0, copied);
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
