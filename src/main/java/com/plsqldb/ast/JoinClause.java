package com.plsqldb.ast;

import java.io.Serializable;

import java.util.Objects;

/**
 * JOIN clause for SELECT statements. Only INNER JOIN is required but the type is modeled explicitly.
 */
public record JoinClause(JoinType type, TableRef table, Expression onCondition, SourcePos pos) implements Serializable {
    public JoinClause {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(table, "table");
        Objects.requireNonNull(onCondition, "onCondition");
        Objects.requireNonNull(pos, "pos");
    }

    public enum JoinType {
        INNER
    }
}
