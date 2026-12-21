package com.plsqldb.ast;

import java.util.Objects;

public record DropTableStmt(String tableName, boolean ifExists, SourcePos pos) implements SqlStatement {
    public DropTableStmt {
        Objects.requireNonNull(tableName, "tableName");
        Objects.requireNonNull(pos, "pos");
    }
}
