package com.plsqldb.ast;

import java.io.Serializable;

/**
 * Top-level statement node. All SQL, DDL, and PL/SQL entry points implement this interface.
 */
public sealed interface Statement extends Serializable permits
        SqlStatement,
        PlsqlBlock,
        CreateProcedureStmt,
        CreateFunctionStmt,
        CreateJavaSourceStmt {
    SourcePos pos();
}
