package com.plsqldb.ast;

import java.util.List;
import java.util.Objects;

public record CreateProcedureStmt(
        boolean orReplace,
        String name,
        List<ParameterDef> parameters,
        SubprogramBody body,
        SourcePos pos
) implements Statement {
    public CreateProcedureStmt {
        Objects.requireNonNull(name, "name");
        parameters = parameters == null ? List.of() : List.copyOf(parameters);
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(pos, "pos");
    }
}
