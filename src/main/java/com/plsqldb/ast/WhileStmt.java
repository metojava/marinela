package com.plsqldb.ast;

import java.util.List;
import java.util.Objects;

public record WhileStmt(Expression condition, List<PlsqlStatement> body, SourcePos pos) implements PlsqlStatement {
    public WhileStmt {
        Objects.requireNonNull(condition, "condition");
        Objects.requireNonNull(body, "body");
        body = List.copyOf(body);
        Objects.requireNonNull(pos, "pos");
    }
}
