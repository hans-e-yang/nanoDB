package org.nanodb.internal.primitives;

import java.nio.ByteBuffer;
import java.util.Date;

public class DateType implements DataType<Date> {
    @Override
    public Date fromBytes(ByteBuffer bytes, int offset) {
        return new Date(bytes.getLong(offset));
    }

    @Override
    public void writeBytes(ByteBuffer bytes, int offset, Date data) {
        bytes.putLong(offset, data.getTime());
    }

    @Override
    public int byteSize() {
        return Long.BYTES;
    }

    @Override
    public <T> T accept(DataTypeVisitor<T> visitor) {return visitor.visit(this);}
}
