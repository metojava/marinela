package com.plsqldb.ast;

import java.util.Objects;

public record ReturnStmt(Expression value, SourcePos pos) implements PlsqlStatement {
    public ReturnStmt {
        Objects.requireNonNull(pos, "pos");
    }
}
