package com.plsqldb.ast;

import java.io.Serializable;

/**
 * Executable statements that may appear inside a PL/SQL block body.
 */
public sealed interface PlsqlStatement extends Serializable permits
        AssignmentStmt,
        IfStmt,
        LoopStmt,
        WhileStmt,
        ForStmt,
        ExitWhenStmt,
        ReturnStmt,
        OpenCursorStmt,
        FetchCursorStmt,
        CloseCursorStmt,
        ProcedureCallStmt,
        NullStmt,
        NestedBlockStmt,
        SqlExecStmt {
    SourcePos pos();
}
