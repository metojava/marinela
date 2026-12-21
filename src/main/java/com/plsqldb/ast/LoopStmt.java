package com.plsqldb.ast;

import java.util.List;
import java.util.Objects;

public record LoopStmt(List<PlsqlStatement> body, SourcePos pos) implements PlsqlStatement {
    public LoopStmt {
        Objects.requireNonNull(body, "body");
        body = List.copyOf(body);
        Objects.requireNonNull(pos, "pos");
    }
}
