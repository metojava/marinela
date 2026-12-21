package com.plsqldb.ast;

import java.util.Objects;

/** Transaction control statements: START TRANSACTION, COMMIT, ROLLBACK, SAVEPOINT, ROLLBACK TO SAVEPOINT. */
public record TransactionStmt(
        Kind kind,
        String savepointName,
        SourcePos pos
) implements SqlStatement {
    public enum Kind {
        BEGIN,
        COMMIT,
        ROLLBACK,
        SAVEPOINT,
        ROLLBACK_TO
    }

    public TransactionStmt {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(pos, "pos");
    }

    public static TransactionStmt begin(SourcePos pos) {
        return new TransactionStmt(Kind.BEGIN, null, pos);
    }

    public static TransactionStmt commit(SourcePos pos) {
        return new TransactionStmt(Kind.COMMIT, null, pos);
    }

    public static TransactionStmt rollback(SourcePos pos) {
        return new TransactionStmt(Kind.ROLLBACK, null, pos);
    }

    public static TransactionStmt savepoint(String name, SourcePos pos) {
        return new TransactionStmt(Kind.SAVEPOINT, name, pos);
    }

    public static TransactionStmt rollbackTo(String name, SourcePos pos) {
        return new TransactionStmt(Kind.ROLLBACK_TO, name, pos);
    }
}
