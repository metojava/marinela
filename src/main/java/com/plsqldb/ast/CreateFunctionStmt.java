package com.plsqldb.ast;

import com.plsqldb.common.DataType;
import java.util.List;
import java.util.Objects;

public record CreateFunctionStmt(
        boolean orReplace,
        String name,
        List<ParameterDef> parameters,
        DataType returnType,
        Integer returnLength,
        SubprogramBody body,
        SourcePos pos
) implements Statement {
    public CreateFunctionStmt {
        Objects.requireNonNull(name, "name");
        parameters = parameters == null ? List.of() : List.copyOf(parameters);
        Objects.requireNonNull(returnType, "returnType");
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(pos, "pos");
    }
}
