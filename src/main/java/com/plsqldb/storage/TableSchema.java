package com.plsqldb.storage;

import com.plsqldb.ast.ColumnDefinition;
import com.plsqldb.common.DatabaseException;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

public final class TableSchema implements Serializable {
    private final String tableName;
    private final List<ColumnMeta> columns;
    private final Map<String, Integer> indexByName;

    public TableSchema(String tableName, List<ColumnMeta> columns) {
        if (tableName == null || tableName.isBlank()) {
            throw DatabaseException.internal("Table name cannot be null or blank");
        }
        Objects.requireNonNull(columns, "columns");
        if (columns.isEmpty()) {
            throw DatabaseException.internal("Table must have at least one column");
        }
        this.tableName = tableName.toUpperCase(Locale.ROOT);
        this.columns = List.copyOf(columns);
        Map<String, Integer> map = new HashMap<>();
        for (int i = 0; i < this.columns.size(); i++) {
            String key = this.columns.get(i).name().toUpperCase(Locale.ROOT);
            if (map.put(key, i) != null) {
                throw DatabaseException.duplicateObject("Duplicate column name: " + key);
            }
        }
        this.indexByName = Collections.unmodifiableMap(map);
    }

    public static TableSchema fromAst(String tableName, List<ColumnDefinition> defs) {
        List<ColumnMeta> cols = new ArrayList<>();
        for (ColumnDefinition def : defs) {
            cols.add(new ColumnMeta(def.name(), def.type(), def.length(), def.nullable(), def.defaultValue()));
        }
        return new TableSchema(tableName, cols);
    }

    public String tableName() {
        return tableName;
    }

    public List<ColumnMeta> columns() {
        return columns;
    }

    public int columnCount() {
        return columns.size();
    }

    public ColumnMeta column(int index) {
        return columns.get(index);
    }

    public boolean hasColumn(String name) {
        return indexByName.containsKey(normalize(name));
    }

    public int indexOf(String name) {
        Integer idx = indexByName.get(normalize(name));
        if (idx == null) {
            throw DatabaseException.columnNotFound(name);
        }
        return idx;
    }

    public ColumnMeta getColumn(String name) {
        return columns.get(indexOf(name));
    }

    public List<String> columnNames() {
        List<String> names = new ArrayList<>(columns.size());
        for (ColumnMeta c : columns) {
            names.add(c.name());
        }
        return names;
    }

    private static String normalize(String name) {
        if (name == null) {
            throw DatabaseException.columnNotFound("null");
        }
        return name.trim().toUpperCase(Locale.ROOT);
    }
}
