package com.plsqldb.engine;

import com.plsqldb.common.Value;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

public final class QueryResult {
    private final List<String> columns;
    private final List<List<Value>> rows;
    private final int updateCount;
    private final String message;

    private QueryResult(List<String> columns, List<List<Value>> rows, int updateCount, String message) {
        this.columns = columns == null ? List.of() : List.copyOf(columns);
        List<List<Value>> copiedRows = new ArrayList<>();
        if (rows != null) {
            for (List<Value> row : rows) {
                copiedRows.add(List.copyOf(row));
            }
        }
        this.rows = Collections.unmodifiableList(copiedRows);
        this.updateCount = updateCount;
        this.message = message;
    }

    public static QueryResult query(List<String> columns, List<List<Value>> rows) {
        return new QueryResult(columns, rows, -1, null);
    }

    public static QueryResult updateCount(int count, String message) {
        return new QueryResult(List.of(), List.of(), count, message);
    }

    public static QueryResult message(String message) {
        return new QueryResult(List.of(), List.of(), -1, message);
    }

    public boolean isQuery() {
        return !columns.isEmpty() || (message == null && updateCount < 0);
    }

    public List<String> columns() {
        return columns;
    }

    public List<List<Value>> rows() {
        return rows;
    }

    public int updateCount() {
        return updateCount;
    }

    public String message() {
        return message;
    }

    public int rowCount() {
        return rows.size();
    }

    @Override
    public String toString() {
        if (message != null) {
            return message;
        }
        if (isQuery()) {
            return "QueryResult(columns=" + columns + ", rows=" + rows.size() + ")";
        }
        return "QueryResult(updateCount=" + updateCount + ")";
    }
}
