package com.plsqldb.storage;

import com.plsqldb.common.DatabaseException;
import com.plsqldb.common.Value;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

public final class Row implements Serializable {
    private final Value[] values;

    public Row(int columnCount) {
        if (columnCount < 0) {
            throw DatabaseException.internal("Column count cannot be negative");
        }
        this.values = new Value[columnCount];
        Arrays.fill(this.values, Value.nullValue());
    }

    public Row(List<Value> values) {
        Objects.requireNonNull(values, "values");
        this.values = values.toArray(new Value[0]);
    }

    public static Row copyOf(Row other) {
        Row row = new Row(other.values.length);
        System.arraycopy(other.values, 0, row.values, 0, other.values.length);
        return row;
    }

    public int size() {
        return values.length;
    }

    public Value get(int index) {
        rangeCheck(index);
        return values[index];
    }

    public void set(int index, Value value) {
        rangeCheck(index);
        values[index] = value == null ? Value.nullValue() : value;
    }

    public List<Value> values() {
        return List.copyOf(Arrays.asList(values));
    }

    public List<Value> mutableValuesList() {
        return new ArrayList<>(Arrays.asList(values));
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Row other)) return false;
        return Arrays.equals(values, other.values);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(values);
    }

    private void rangeCheck(int index) {
        if (index < 0 || index >= values.length) {
            throw DatabaseException.internal("Row column index out of range: " + index);
        }
    }
}
