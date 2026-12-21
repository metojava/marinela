package com.plsqldb.common;

/**
 * Supported SQL data types for the PLSQLDB engine.
 */
public enum DataType {
    NUMBER,
    VARCHAR2,
    BOOLEAN,
    DATE;

    /**
     * Parses a SQL type name (case-insensitive) into a DataType.
     *
     * @param name the type name from SQL source
     * @return the matching DataType
     * @throws DatabaseException if the type name is not supported
     */
    public static DataType fromSqlName(String name) {
        if (name == null) {
            throw DatabaseException.syntax("Data type name cannot be null");
        }
        return switch (name.trim().toUpperCase()) {
            case "NUMBER", "NUMERIC", "DECIMAL", "INT", "INTEGER" -> NUMBER;
            case "VARCHAR2", "VARCHAR", "STRING", "CHAR" -> VARCHAR2;
            case "BOOLEAN", "BOOL" -> BOOLEAN;
            case "DATE", "TIMESTAMP" -> DATE;
            default -> throw DatabaseException.syntax("Unsupported data type: " + name);
        };
    }
}
