package com.plsqldb.ast;

import java.io.Serializable;

import java.util.Objects;

/**
 * Column/variable assignment item used by UPDATE and SET-like forms.
 */
public record AssignItem(String target, Expression value, SourcePos pos) implements Serializable {
    public AssignItem {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(value, "value");
        Objects.requireNonNull(pos, "pos");
    }
}
