package org.nanodb.internal.primitives;

import java.nio.ByteBuffer;

public interface DataType<T> {
    T fromBytes(ByteBuffer bytes, int offset);
    void writeBytes(ByteBuffer bytes, int offset, T data);

    default T fromBytes(byte[] bytes, int offset) {
        return fromBytes(ByteBuffer.wrap(bytes), offset);
    }

    default byte[] toBytes(T data) {
        ByteBuffer buffer = ByteBuffer.allocate(byteSize());
        writeBytes(buffer, 0, data);
        return buffer.array();
    }

    int byteSize();

    <T2> T2 accept(DataTypeVisitor<T2> visitor);
}
