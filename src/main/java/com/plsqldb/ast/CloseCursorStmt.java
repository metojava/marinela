package com.plsqldb.ast;

import java.util.Objects;

public record CloseCursorStmt(String cursorName, SourcePos pos) implements PlsqlStatement {
    public CloseCursorStmt {
        Objects.requireNonNull(cursorName, "cursorName");
        Objects.requireNonNull(pos, "pos");
    }
}
