package com.plsqldb.ast;

import java.util.Objects;

public record AssignmentStmt(String target, Expression value, SourcePos pos) implements PlsqlStatement {
    public AssignmentStmt {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(value, "value");
        Objects.requireNonNull(pos, "pos");
    }
}
