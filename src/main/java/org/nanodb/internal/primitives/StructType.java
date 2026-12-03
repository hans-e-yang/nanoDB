package org.nanodb.internal.primitives;

import org.nanodb.utils.Pair;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class StructType implements DataType<Map<String, Object>> {
    private final List<Pair<String, DataType<?>>> fields;

    /**
     * Constructs a StructType with the specified fields.
     *
     * @param fields a list of pairs containing field names and their corresponding DataTypes
     */
    public StructType(List<Pair<String, DataType<? extends Object>>> fields) {
        this.fields = fields;
    }

    /**
     * Gets the list of fields in this StructType.
     *
     * @return the list of field name and DataType pairs
     */
    public List<Pair<String, DataType<?>>> getFields() {
        return fields;
    }

    public Optional<DataType<?>> getFieldType(String name) {
        return fields.stream()
            .filter(f -> f.getKey().equals(name))
            .findFirst()
            .map(f -> f.getValue());
    }

    public Optional<Integer> getFieldOffset(String name) {
        int offset = 0;
        for (var field : fields) {
            if (field.getKey().equals(name)) return Optional.of(offset);
            offset += field.getValue().byteSize();
        }
        return Optional.empty();
    }

    @Override
    public Map<String, Object> fromBytes(ByteBuffer bytes, int offset) {
        Map<String, Object> row = new HashMap<>();
        for (Pair<String, DataType<?>> field : fields) {
            row.put(field.getKey(), field.getValue().fromBytes(bytes, offset));
            offset += field.getValue().byteSize();
        }
        return row;
    }

    @Override
    @SuppressWarnings("unchecked")
    public void writeBytes(ByteBuffer bytes, int offset, Map<String, Object> data) {
        for (Pair<String, DataType<?>> field : fields) {
            String fieldName = field.getKey();
            DataType<Object> dataType = (DataType<Object>) field.getValue();
            Object value = data.get(fieldName);

            try {
                dataType.writeBytes(bytes, offset, value);
                offset += dataType.byteSize();
            } catch (ClassCastException e) {
                throw new IllegalArgumentException(
                        "Invalid value type for field " +
                                fieldName +
                                ". Expected DataType: " +
                                dataType.getClass() +
                                ". Actual type: " +
                                value.getClass()
                );
            }
        }
    }

    @Override
    public int byteSize() {
        int size = 0;
        for (Pair<String, DataType<?>> field : fields) {
            size += field.getValue().byteSize();
        }
        return size;
    }

}
