package com.plsqldb.ast;

import java.io.Serializable;

/**
 * Source position for AST nodes and error reporting.
 */
public record SourcePos(int line, int column) implements Serializable {
    public static final SourcePos UNKNOWN = new SourcePos(-1, -1);

    public boolean isKnown() {
        return line > 0 && column > 0;
    }

    @Override
    public String toString() {
        if (!isKnown()) {
            return "<unknown>";
        }
        return "line " + line + ", column " + column;
    }
}
