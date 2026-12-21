package com.plsqldb.ast;

import java.util.List;
import java.util.Objects;

/**
 * PL/SQL anonymous block:
 * [DECLARE ...] BEGIN ... [EXCEPTION ...] END;
 */
public record PlsqlBlock(
        String label,
        List<PlsqlDeclaration> declarations,
        List<PlsqlStatement> statements,
        List<ExceptionHandler> exceptionHandlers,
        SourcePos pos
) implements Statement {
    public PlsqlBlock {
        declarations = declarations == null ? List.of() : List.copyOf(declarations);
        Objects.requireNonNull(statements, "statements");
        statements = List.copyOf(statements);
        exceptionHandlers = exceptionHandlers == null ? List.of() : List.copyOf(exceptionHandlers);
        Objects.requireNonNull(pos, "pos");
    }
}
