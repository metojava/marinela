package com.plsqldb.ast;

/**
 * SQL statements supported by the engine.
 */
public sealed interface SqlStatement extends Statement permits
        CreateTableStmt,
        DropTableStmt,
        InsertStmt,
        UpdateStmt,
        DeleteStmt,
        SelectStmt,
        TransactionStmt {
}
