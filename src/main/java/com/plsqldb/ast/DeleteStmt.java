package com.plsqldb.ast;

import java.util.Objects;

public record DeleteStmt(String tableName, Expression whereClause, SourcePos pos) implements SqlStatement {
    public DeleteStmt {
        Objects.requireNonNull(tableName, "tableName");
        Objects.requireNonNull(pos, "pos");
    }
}
