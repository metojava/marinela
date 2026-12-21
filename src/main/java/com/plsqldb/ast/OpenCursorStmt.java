package com.plsqldb.ast;

import java.util.Objects;

public record OpenCursorStmt(String cursorName, SourcePos pos) implements PlsqlStatement {
    public OpenCursorStmt {
        Objects.requireNonNull(cursorName, "cursorName");
        Objects.requireNonNull(pos, "pos");
    }
}
