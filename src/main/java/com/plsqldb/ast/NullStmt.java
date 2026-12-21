package com.plsqldb.ast;

import java.util.Objects;

public record NullStmt(SourcePos pos) implements PlsqlStatement {
    public NullStmt {
        Objects.requireNonNull(pos, "pos");
    }
}
