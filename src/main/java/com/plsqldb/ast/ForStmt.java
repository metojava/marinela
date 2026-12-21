package com.plsqldb.ast;

import java.util.List;
import java.util.Objects;

public record ForStmt(String variableName, Expression lowerBound, Expression upperBound, boolean reverse, List<PlsqlStatement> body, SourcePos pos) implements PlsqlStatement {
    public ForStmt {
        Objects.requireNonNull(variableName, "variableName");
        Objects.requireNonNull(lowerBound, "lowerBound");
        Objects.requireNonNull(upperBound, "upperBound");
        Objects.requireNonNull(body, "body");
        body = List.copyOf(body);
        Objects.requireNonNull(pos, "pos");
    }
}
