package com.plsqldb.ast;

import java.io.Serializable;

import java.util.Objects;

/**
 * A table reference in a FROM clause.
 */
public record TableRef(String tableName, String alias, SourcePos pos) implements Serializable {
    public TableRef {
        Objects.requireNonNull(tableName, "tableName");
        Objects.requireNonNull(pos, "pos");
    }

    public String effectiveName() {
        return alias != null && !alias.isBlank() ? alias : tableName;
    }
}
