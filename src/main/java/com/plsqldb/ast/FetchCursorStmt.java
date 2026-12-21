package com.plsqldb.ast;

import java.util.List;
import java.util.Objects;

public record FetchCursorStmt(String cursorName, List<String> targetVariables, SourcePos pos) implements PlsqlStatement {
    public FetchCursorStmt {
        Objects.requireNonNull(cursorName, "cursorName");
        Objects.requireNonNull(targetVariables, "targetVariables");
        targetVariables = List.copyOf(targetVariables);
        Objects.requireNonNull(pos, "pos");
        if (targetVariables.isEmpty()) {
            throw new IllegalArgumentException("FETCH must have at least one target variable");
        }
    }
}
