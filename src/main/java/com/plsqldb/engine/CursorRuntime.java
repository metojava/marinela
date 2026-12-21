package com.plsqldb.engine;

import com.plsqldb.ast.SelectStmt;
import com.plsqldb.common.DatabaseException;
import com.plsqldb.common.Value;

import java.util.ArrayList;
import java.util.List;

public final class CursorRuntime {
    private final String name;
    private final SelectStmt query;
    private boolean open;
    private List<List<Value>> rows = new ArrayList<>();
    private int position = -1; // index of last fetched row
    private Boolean lastFetchFound = null; // null before first fetch

    public CursorRuntime(String name, SelectStmt query) {
        this.name = name;
        this.query = query;
    }

    public String name() {
        return name;
    }

    public SelectStmt query() {
        return query;
    }

    public boolean isOpen() {
        return open;
    }

    public void open(List<List<Value>> resultRows) {
        if (open) {
            throw DatabaseException.cursorAlreadyOpen("Cursor is already open: " + name);
        }
        this.rows = new ArrayList<>(resultRows);
        this.position = -1;
        this.lastFetchFound = null;
        this.open = true;
    }

    public List<Value> fetch() {
        if (!open) {
            throw DatabaseException.invalidCursor("Cursor is not open: " + name);
        }
        int next = position + 1;
        if (next < rows.size()) {
            position = next;
            lastFetchFound = true;
            return rows.get(position);
        }
        lastFetchFound = false;
        return null;
    }

    public void close() {
        if (!open) {
            throw DatabaseException.invalidCursor("Cursor is not open: " + name);
        }
        open = false;
        rows = new ArrayList<>();
        position = -1;
        lastFetchFound = null;
    }

    public Value found() {
        if (!open) {
            throw DatabaseException.invalidCursor("Cursor is not open: " + name);
        }
        if (lastFetchFound == null) return Value.nullValue();
        return Value.bool(lastFetchFound);
    }

    public Value notFound() {
        if (!open) {
            throw DatabaseException.invalidCursor("Cursor is not open: " + name);
        }
        if (lastFetchFound == null) return Value.nullValue();
        return Value.bool(!lastFetchFound);
    }
}
