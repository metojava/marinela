package com.plsqldb.ast;

import java.util.Objects;

/**
 * CREATE [OR REPLACE] AND COMPILE JAVA SOURCE NAMED "Name" AS 'source' / AS ... ;
 */
public record CreateJavaSourceStmt(
        boolean orReplace,
        String sourceName,
        String sourceText,
        SourcePos pos
) implements Statement {
    public CreateJavaSourceStmt {
        Objects.requireNonNull(sourceName, "sourceName");
        Objects.requireNonNull(sourceText, "sourceText");
        Objects.requireNonNull(pos, "pos");
    }
}
