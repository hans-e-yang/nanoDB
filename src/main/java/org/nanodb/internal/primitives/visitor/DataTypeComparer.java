package org.nanodb.internal.primitives.visitor;

import org.nanodb.internal.primitives.*;
import org.nanodb.utils.Pair;

import java.util.List;

/**
 * Checks if 2 data types are equivalent to each other.
 */
public final class DataTypeComparer {

    private DataTypeComparer() {}

    public static boolean compare(DataType<?> type1, DataType<?> type2) {
        return switch (type1) {
            case ArrayType<?> d -> type2 instanceof ArrayType<?> d2
                    && d.getLength() == d2.getLength()
                    && compare(d.getElementType(), d2.getElementType());
            case VarCharType d -> type2 instanceof VarCharType d2 && d.getLength() == d2.getLength();
            case BytesType d -> type2 instanceof BytesType d2 && d.getLength() == d2.getLength();
            case StructType d -> type2 instanceof StructType d2 && compareStruct(d, d2);
            case DateType d -> type2 instanceof DateType;
            case Int32Type d -> type2 instanceof Int32Type;
            case BooleanType d -> type2 instanceof BooleanType;
        };
    }

    private static boolean compareStruct(StructType d, StructType d2) {
        List<Pair<String, DataType<?>>> fields = d.getFields();
        List<Pair<String, DataType<?>>> fields2 = d2.getFields();
        if (fields.size() != fields2.size()) return false;

        for (int i = 0; i < fields.size(); i++) {
            Pair<String, DataType<?>> pair1 = fields.get(i);
            Pair<String, DataType<?>> pair2 = fields2.get(i);

            if (!pair1.getKey().equals(pair2.getKey())) return false;
            if (!compare(pair1.getValue(), pair2.getValue())) return false;
        }
        return true;
    }
}
