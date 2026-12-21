package com.plsqldb.ast;

import java.io.Serializable;

import com.plsqldb.common.DataType;
import java.util.Objects;

/**
 * Column definition used by CREATE TABLE.
 */
public record ColumnDefinition(String name, DataType type, Integer length, boolean nullable, Expression defaultValue) implements Serializable {
    public ColumnDefinition {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(type, "type");
        if (length != null && length <= 0) {
            throw new IllegalArgumentException("length must be positive");
        }
    }

    public ColumnDefinition(String name, DataType type, Integer length, boolean nullable) {
        this(name, type, length, nullable, null);
    }
}
