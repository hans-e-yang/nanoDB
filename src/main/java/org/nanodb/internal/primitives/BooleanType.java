package org.nanodb.internal.primitives;

import java.nio.ByteBuffer;

public final class BooleanType implements DataType<Boolean> {
    @Override
    public Boolean fromBytes(ByteBuffer bytes, int offset) {
        return bytes.get(offset) == 1;
    }

    @Override
    public void writeBytes(ByteBuffer bytes, int offset, Boolean data) {
        bytes.put(offset, (byte) (data ? 1 : 0));
    }

    @Override
    public int byteSize() {
        return 1;
    }
}
