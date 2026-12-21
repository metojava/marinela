package com.plsqldb.ast;

import java.io.Serializable;

import java.util.List;
import java.util.Objects;

/**
 * A sequence of top-level statements parsed from a script.
 */
public record Script(List<Statement> statements) implements Serializable {
    public Script {
        Objects.requireNonNull(statements, "statements");
        statements = List.copyOf(statements);
    }
}
