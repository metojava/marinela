package com.plsqldb.ast;

import java.util.List;
import java.util.Objects;

public record CreateTableStmt(String tableName, List<ColumnDefinition> columns, SourcePos pos) implements SqlStatement {
    public CreateTableStmt {
        Objects.requireNonNull(tableName, "tableName");
        Objects.requireNonNull(columns, "columns");
        columns = List.copyOf(columns);
        Objects.requireNonNull(pos, "pos");
        if (columns.isEmpty()) {
            throw new IllegalArgumentException("CREATE TABLE must define at least one column");
        }
    }
}
