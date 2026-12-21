package com.plsqldb.ast;

import java.io.Serializable;

import java.util.List;
import java.util.Objects;

/**
 * Exception handler in a PL/SQL EXCEPTION section.
 * exceptionName is one of NO_DATA_FOUND, TOO_MANY_ROWS, ZERO_DIVIDE, OTHERS, or a user-defined name.
 */
public record ExceptionHandler(String exceptionName, List<PlsqlStatement> statements, SourcePos pos) implements Serializable {
    public ExceptionHandler {
        Objects.requireNonNull(exceptionName, "exceptionName");
        Objects.requireNonNull(statements, "statements");
        statements = List.copyOf(statements);
        Objects.requireNonNull(pos, "pos");
    }

    public boolean isOthers() {
        return "OTHERS".equalsIgnoreCase(exceptionName);
    }
}
