package com.plsqldb.common;

/**
 * Unified exception type for syntax and runtime errors in PLSQLDB.
 * Carries an Oracle-style error code when applicable and optional source position.
 */
public class DatabaseException extends RuntimeException {

    private final String code;
    private final int line;
    private final int column;

    public DatabaseException(String code, String message, int line, int column, Throwable cause) {
        super(format(code, message, line, column), cause);
        this.code = code;
        this.line = line;
        this.column = column;
    }

    public DatabaseException(String code, String message, int line, int column) {
        this(code, message, line, column, null);
    }

    public DatabaseException(String code, String message) {
        this(code, message, -1, -1, null);
    }

    public String getCode() {
        return code;
    }

    public int getLine() {
        return line;
    }

    public int getColumn() {
        return column;
    }

    public boolean hasPosition() {
        return line > 0 && column > 0;
    }

    private static String format(String code, String message, int line, int column) {
        StringBuilder sb = new StringBuilder();
        if (code != null && !code.isBlank()) {
            sb.append(code).append(": ");
        }
        sb.append(message == null ? "Unknown error" : message);
        if (line > 0 && column > 0) {
            sb.append(" (line ").append(line).append(", column ").append(column).append(")");
        }
        return sb.toString();
    }

    // ---------- Syntax / parse errors ----------

    public static DatabaseException syntax(String message) {
        return new DatabaseException("PLS-00103", message);
    }

    public static DatabaseException syntax(String message, int line, int column) {
        return new DatabaseException("PLS-00103", message, line, column);
    }

    public static DatabaseException syntax(String message, int line, int column, Throwable cause) {
        return new DatabaseException("PLS-00103", message, line, column, cause);
    }

    // ---------- Runtime SQL/PLSQL errors (Oracle-style) ----------

    public static DatabaseException noDataFound(int line, int column) {
        return new DatabaseException("ORA-01403", "no data found", line, column);
    }

    public static DatabaseException noDataFound() {
        return new DatabaseException("ORA-01403", "no data found");
    }

    public static DatabaseException tooManyRows(int line, int column) {
        return new DatabaseException("ORA-01422", "exact fetch returns more than requested number of rows", line, column);
    }

    public static DatabaseException tooManyRows() {
        return new DatabaseException("ORA-01422", "exact fetch returns more than requested number of rows");
    }

    public static DatabaseException zeroDivide(int line, int column) {
        return new DatabaseException("ORA-01476", "divisor is equal to zero", line, column);
    }

    public static DatabaseException zeroDivide() {
        return new DatabaseException("ORA-01476", "divisor is equal to zero");
    }

    public static DatabaseException valueError(String message) {
        return new DatabaseException("ORA-06502", message);
    }

    public static DatabaseException valueError(String message, int line, int column) {
        return new DatabaseException("ORA-06502", message, line, column);
    }

    public static DatabaseException invalidCursor(String message) {
        return new DatabaseException("ORA-01001", message);
    }

    public static DatabaseException cursorAlreadyOpen(String message) {
        return new DatabaseException("ORA-06511", message);
    }

    public static DatabaseException duplicateObject(String message) {
        return new DatabaseException("ORA-00955", message);
    }

    public static DatabaseException tableOrViewNotFound(String name) {
        return new DatabaseException("ORA-00942", "table or view does not exist: " + name);
    }

    public static DatabaseException columnNotFound(String name) {
        return new DatabaseException("ORA-00904", "invalid identifier: " + name);
    }

    public static DatabaseException ambiguousColumn(String name) {
        return new DatabaseException("ORA-00918", "column ambiguously defined: " + name);
    }

    public static DatabaseException invalidNumber(String value) {
        return new DatabaseException("ORA-01722", "invalid number: " + value);
    }

    public static DatabaseException typeMismatch(String message) {
        return new DatabaseException("ORA-06502", message);
    }

    public static DatabaseException internal(String message) {
        return new DatabaseException("ORA-00600", message);
    }

    public static DatabaseException internal(String message, Throwable cause) {
        return new DatabaseException("ORA-00600", message, -1, -1, cause);
    }

    public static DatabaseException notSupported(String message) {
        return new DatabaseException("ORA-03001", message);
    }
}
