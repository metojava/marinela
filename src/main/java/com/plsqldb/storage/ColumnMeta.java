package com.plsqldb.storage;

import com.plsqldb.ast.Expression;
import com.plsqldb.common.DataType;
import com.plsqldb.common.DatabaseException;
import java.io.Serializable;
import java.util.Objects;

public record ColumnMeta(
        String name,
        DataType type,
        Integer length,
        boolean nullable,
        Expression defaultValue
) implements Serializable {

    public ColumnMeta {
        if (name == null || name.isBlank()) {
            throw DatabaseException.internal("Column name cannot be null or blank");
        }
        Objects.requireNonNull(type, "type");
        if (length != null && length <= 0) {
            throw DatabaseException.internal("Column length must be positive for " + name);
        }
        name = name.toUpperCase();
    }

    public ColumnMeta(String name, DataType type, Integer length, boolean nullable) {
        this(name, type, length, nullable, null);
    }
}
