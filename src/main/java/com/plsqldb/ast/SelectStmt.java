package com.plsqldb.ast;

import java.util.List;
import java.util.Objects;

public record SelectStmt(
        List<SelectItem> selectItems,
        List<String> intoVariables,
        TableRef from,
        List<JoinClause> joins,
        Expression whereClause,
        List<OrderByItem> orderBy,
        SourcePos pos
) implements SqlStatement {
    public SelectStmt {
        Objects.requireNonNull(selectItems, "selectItems");
        selectItems = List.copyOf(selectItems);
        intoVariables = intoVariables == null ? List.of() : List.copyOf(intoVariables);
        joins = joins == null ? List.of() : List.copyOf(joins);
        orderBy = orderBy == null ? List.of() : List.copyOf(orderBy);
        Objects.requireNonNull(pos, "pos");
        if (selectItems.isEmpty()) {
            throw new IllegalArgumentException("SELECT must have at least one projection item");
        }
        if ((from == null) && !joins.isEmpty()) {
            throw new IllegalArgumentException("SELECT with JOIN requires a FROM clause");
        }
    }

    public boolean isSelectInto() {
        return !intoVariables.isEmpty();
    }
}
