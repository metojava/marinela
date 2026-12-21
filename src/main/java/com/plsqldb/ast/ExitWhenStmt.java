package com.plsqldb.ast;

import java.util.Objects;

public record ExitWhenStmt(Expression condition, SourcePos pos) implements PlsqlStatement {
    public ExitWhenStmt {
        Objects.requireNonNull(condition, "condition");
        Objects.requireNonNull(pos, "pos");
    }
}
