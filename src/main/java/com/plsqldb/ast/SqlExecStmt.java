package com.plsqldb.ast;

import java.util.Objects;

/**
 * Wrapper that allows SQL statements (INSERT/UPDATE/DELETE/SELECT INTO) to execute inside PL/SQL blocks.
 */
public record SqlExecStmt(SqlStatement statement, SourcePos pos) implements PlsqlStatement {
    public SqlExecStmt {
        Objects.requireNonNull(statement, "statement");
        Objects.requireNonNull(pos, "pos");
    }
}
