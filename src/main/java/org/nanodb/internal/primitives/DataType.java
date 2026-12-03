package org.nanodb.internal.primitives;

import java.nio.ByteBuffer;

/**
 * A primitive type descriptor for reading and writing values from/to bytes.
 * <p>
 * This is a sealed interface: the set of supported types is closed and known at
 * compile time, which enables exhaustive {@code switch} pattern matching instead
 * of the classic visitor pattern.
 */
public sealed interface DataType<T>
        permits ArrayType, BooleanType, BytesType, DateType, Int32Type, StructType, VarCharType {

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
}
