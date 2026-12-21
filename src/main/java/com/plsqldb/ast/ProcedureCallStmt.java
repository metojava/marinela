package com.plsqldb.ast;

import java.util.List;
import java.util.Objects;

/**
 * Procedure call statement. Used for user procedures and built-ins like DBMS_OUTPUT.PUT_LINE.
 */
public record ProcedureCallStmt(List<String> nameParts, List<Expression> arguments, SourcePos pos) implements PlsqlStatement {
    public ProcedureCallStmt {
        Objects.requireNonNull(nameParts, "nameParts");
        nameParts = List.copyOf(nameParts);
        Objects.requireNonNull(arguments, "arguments");
        arguments = List.copyOf(arguments);
        Objects.requireNonNull(pos, "pos");
        if (nameParts.isEmpty()) {
            throw new IllegalArgumentException("Procedure name must not be empty");
        }
    }

    public String qualifiedName() {
        return String.join(".", nameParts);
    }

    public String simpleName() {
        return nameParts.get(nameParts.size() - 1);
    }
}
