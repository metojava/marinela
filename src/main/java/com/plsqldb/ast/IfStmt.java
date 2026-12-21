package com.plsqldb.ast;

import java.util.List;
import java.util.Objects;

public record IfStmt(
        Expression condition,
        List<PlsqlStatement> thenBranch,
        List<ElsifBranch> elsifBranches,
        List<PlsqlStatement> elseBranch,
        SourcePos pos
) implements PlsqlStatement {
    public IfStmt {
        Objects.requireNonNull(condition, "condition");
        Objects.requireNonNull(thenBranch, "thenBranch");
        thenBranch = List.copyOf(thenBranch);
        Objects.requireNonNull(elsifBranches, "elsifBranches");
        elsifBranches = List.copyOf(elsifBranches);
        Objects.requireNonNull(elseBranch, "elseBranch");
        elseBranch = List.copyOf(elseBranch);
        Objects.requireNonNull(pos, "pos");
    }

    public record ElsifBranch(Expression condition, List<PlsqlStatement> statements) implements java.io.Serializable {
        public ElsifBranch {
            Objects.requireNonNull(condition, "condition");
            Objects.requireNonNull(statements, "statements");
            statements = List.copyOf(statements);
        }
    }
}
