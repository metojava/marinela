package com.plsqldb.ast;

import java.util.List;
import java.util.Objects;

public record InsertStmt(String tableName, List<String> columns, List<Expression> values, SourcePos pos) implements SqlStatement {
    public InsertStmt {
        Objects.requireNonNull(tableName, "tableName");
        columns = columns == null ? List.of() : List.copyOf(columns);
        Objects.requireNonNull(values, "values");
        values = List.copyOf(values);
        Objects.requireNonNull(pos, "pos");
    }
}
