package com.plsqldb.ast;

import java.io.Serializable;

import java.util.Objects;

/**
 * ORDER BY item.
 */
public record OrderByItem(Expression expression, boolean ascending, SourcePos pos) implements Serializable {
    public OrderByItem {
        Objects.requireNonNull(expression, "expression");
        Objects.requireNonNull(pos, "pos");
    }
}
