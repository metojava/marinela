package com.plsqldb.engine;

import com.plsqldb.common.DatabaseException;
import com.plsqldb.common.Value;
import com.plsqldb.storage.Row;
import com.plsqldb.storage.TableSchema;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;

public final class RowEvalContext implements EvalContext {
    private final Map<String, TableBinding> bindings = new LinkedHashMap<>();
    private BiFunction<String, List<Value>, Value> functionHandler;

    public RowEvalContext() {
    }

    public void setFunctionHandler(BiFunction<String, List<Value>, Value> functionHandler) {
        this.functionHandler = functionHandler;
    }

    public void addTable(String aliasOrName, TableSchema schema, Row row) {
        Objects.requireNonNull(schema, "schema");
        Objects.requireNonNull(row, "row");
        String key = normalize(aliasOrName != null ? aliasOrName : schema.tableName());
        bindings.put(key, new TableBinding(schema.tableName(), key, schema, row));
    }

    public RowEvalContext copy() {
        RowEvalContext copy = new RowEvalContext();
        copy.functionHandler = this.functionHandler;
        copy.bindings.putAll(this.bindings);
        return copy;
    }

    @Override
    public Value resolveIdentifier(String name) {
        String n = normalize(name);
        Value found = null;
        for (TableBinding b : bindings.values()) {
            if (b.schema.hasColumn(n)) {
                if (found != null) {
                    throw DatabaseException.ambiguousColumn(name);
                }
                found = b.row.get(b.schema.indexOf(n));
            }
        }
        if (found != null) {
            return found;
        }
        throw DatabaseException.columnNotFound(name);
    }

    @Override
    public Value resolveQualified(String qualifier, String name) {
        String q = normalize(qualifier);
        TableBinding b = bindings.get(q);
        if (b == null) {
            for (TableBinding candidate : bindings.values()) {
                if (normalize(candidate.tableName).equals(q)) {
                    b = candidate;
                    break;
                }
            }
        }
        if (b == null) {
            throw DatabaseException.tableOrViewNotFound(qualifier);
        }
        String n = normalize(name);
        if (!b.schema.hasColumn(n)) {
            throw DatabaseException.columnNotFound(qualifier + "." + name);
        }
        return b.row.get(b.schema.indexOf(n));
    }

    @Override
    public Value callFunction(String qualifiedName, List<Value> args) {
        if (functionHandler != null) {
            return functionHandler.apply(qualifiedName, args);
        }
        throw DatabaseException.notSupported("Function calls are not supported in this context: " + qualifiedName);
    }

    public List<ColumnRef> allColumns() {
        List<ColumnRef> refs = new ArrayList<>();
        for (TableBinding b : bindings.values()) {
            for (int i = 0; i < b.schema.columnCount(); i++) {
                refs.add(new ColumnRef(b.alias, b.tableName, b.schema.column(i).name(), b.schema, b.row, i));
            }
        }
        return refs;
    }

    public List<ColumnRef> columnsForQualifier(String qualifier) {
        String q = normalize(qualifier);
        TableBinding b = bindings.get(q);
        if (b == null) {
            for (TableBinding candidate : bindings.values()) {
                if (normalize(candidate.tableName).equals(q)) {
                    b = candidate;
                    break;
                }
            }
        }
        if (b == null) {
            throw DatabaseException.tableOrViewNotFound(qualifier);
        }
        List<ColumnRef> refs = new ArrayList<>();
        for (int i = 0; i < b.schema.columnCount(); i++) {
            refs.add(new ColumnRef(b.alias, b.tableName, b.schema.column(i).name(), b.schema, b.row, i));
        }
        return refs;
    }

    private static String normalize(String s) {
        return s == null ? null : s.trim().toUpperCase(Locale.ROOT);
    }

    private record TableBinding(String tableName, String alias, TableSchema schema, Row row) { }

    public record ColumnRef(String alias, String tableName, String columnName, TableSchema schema, Row row, int index) {
        public Value value() {
            return row.get(index);
        }
    }
}
