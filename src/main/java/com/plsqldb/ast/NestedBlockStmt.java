package com.plsqldb.ast;

import java.util.Objects;

/**
 * Nested PL/SQL block used as a statement.
 */
public record NestedBlockStmt(PlsqlBlock block, SourcePos pos) implements PlsqlStatement {
    public NestedBlockStmt {
        Objects.requireNonNull(block, "block");
        Objects.requireNonNull(pos, "pos");
    }
}
