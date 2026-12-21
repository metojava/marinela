package com.plsqldb.storage;

import com.plsqldb.common.DatabaseException;
import com.plsqldb.common.DataType;
import com.plsqldb.common.Value;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

public final class Table implements Serializable {
    private final TableSchema schema;
    private final List<Row> rows;

    public Table(TableSchema schema) {
        this.schema = Objects.requireNonNull(schema, "schema");
        this.rows = new ArrayList<>();
    }

    public TableSchema schema() {
        return schema;
    }

    public String name() {
        return schema.tableName();
    }

    public List<Row> rows() {
        return Collections.unmodifiableList(rows);
    }

    public int rowCount() {
        return rows.size();
    }

    public void insert(Row row) {
        Objects.requireNonNull(row, "row");
        if (row.size() != schema.columnCount()) {
            throw DatabaseException.internal("Row width mismatch for table " + name() + ": expected " + schema.columnCount() + " but got " + row.size());
        }
        validateRow(row);
        rows.add(Row.copyOf(row));
    }

    public int deleteRows(List<Row> toDelete) {
        int count = 0;
        for (Row row : toDelete) {
            if (rows.remove(row)) {
                count++;
            }
        }
        return count;
    }

    public void replaceRow(Row oldRow, Row newRow) {
        int idx = rows.indexOf(oldRow);
        if (idx < 0) {
            throw DatabaseException.internal("Row to update was not found in table " + name());
        }
        validateRow(newRow);
        rows.set(idx, Row.copyOf(newRow));
    }

    public void validateRow(Row row) {
        for (int i = 0; i < schema.columnCount(); i++) {
            ColumnMeta col = schema.column(i);
            Value value = row.get(i);
            validateValue(col, value);
        }
    }

    public void validateValue(ColumnMeta col, Value value) {
        if (value == null || value.isNull()) {
            if (!col.nullable()) {
                throw DatabaseException.valueError("Column " + name() + "." + col.name() + " cannot be NULL");
            }
            return;
        }
        DataType expected = col.type();
        DataType actual = value.type();
        if (actual != expected) {
            // Allow numeric assignment if both are numbers; otherwise strict.
            throw DatabaseException.typeMismatch("Column " + name() + "." + col.name() + " expects " + expected + " but got " + actual);
        }
        if (expected == DataType.VARCHAR2 && col.length() != null) {
            String s = value.asString();
            if (s.length() > col.length()) {
                throw DatabaseException.valueError("Value too large for " + name() + "." + col.name() + " (max " + col.length() + ")");
            }
        }
    }
}
