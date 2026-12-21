package com.plsqldb.ast;

import java.util.List;
import java.util.Objects;

public record UpdateStmt(String tableName, List<AssignItem> assignments, Expression whereClause, SourcePos pos) implements SqlStatement {
    public UpdateStmt {
        Objects.requireNonNull(tableName, "tableName");
        Objects.requireNonNull(assignments, "assignments");
        assignments = List.copyOf(assignments);
        Objects.requireNonNull(pos, "pos");
        if (assignments.isEmpty()) {
            throw new IllegalArgumentException("UPDATE must have at least one assignment");
        }
    }
}
