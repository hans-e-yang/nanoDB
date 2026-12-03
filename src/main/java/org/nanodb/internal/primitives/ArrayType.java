package org.nanodb.internal.primitives;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

public class ArrayType<T> implements DataType<List<T>> {
    private final DataType<T> elementType;
    private final int length;

    public ArrayType(DataType<T> elementType, int length) {
        this.elementType = elementType;
        this.length = length;
    }

    public DataType<T> getElementType() {return elementType;}
    public int getLength() {return length;}

    @Override
    public List<T> fromBytes(ByteBuffer bytes, int offset) {
        checkBounds(bytes, offset);

        List<T> array = new ArrayList<>(length);
        int elementSize = elementType.byteSize();
        for (int i = 0; i < length; i++) {
            array.add(elementType.fromBytes(bytes, offset));
            offset += elementSize;
        }
        return array;
    }

    @Override
    public void writeBytes(ByteBuffer bytes, int offset, List<T> data) {
        checkBounds(bytes, offset);
        if (data.size() > length) {
            throw new IllegalArgumentException("Array has " + data.size() + " elements, expected at most " + length);
        }

        int elementSize = elementType.byteSize();
        int i = 0;
        for (; i < data.size(); i++) {
            elementType.writeBytes(bytes, offset, data.get(i));
            offset += elementSize;
        }
        for (; i < length; i++) {
            for (int j = 0; j < elementSize; j++) {
                bytes.put(offset + j, (byte) 0);
            }
            offset += elementSize;
        }
    }

    @Override
    public int byteSize() {
        return length * elementType.byteSize();
    }

    private void checkBounds(ByteBuffer bytes, int offset) {
        if (offset < 0 || offset + byteSize() > bytes.limit()) {
            throw new ArrayIndexOutOfBoundsException(
                    "Requested range offset=" + offset + ", length=" + byteSize() + " exceeds buffer limit=" + bytes.limit());
        }
    }

    @Override
    public <T2> T2 accept(DataTypeVisitor<T2> visitor) {return visitor.visit(this);}
}
