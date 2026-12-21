package com.plsqldb.storage;

import com.plsqldb.ast.CreateFunctionStmt;
import com.plsqldb.ast.CreateProcedureStmt;
import com.plsqldb.common.DatabaseException;
import java.io.Serializable;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

public final class Catalog implements Serializable {

    public static final class JavaSourceEntry implements Serializable {
        private final String name;
        private final String sourceText;

        public JavaSourceEntry(String name, String sourceText) {
            this.name = normalize(name);
            this.sourceText = Objects.requireNonNull(sourceText, "sourceText");
        }

        public String name() {
            return name;
        }

        public String sourceText() {
            return sourceText;
        }
    }

    private final Map<String, Table> tables = new LinkedHashMap<>();
    private final Map<String, CreateProcedureStmt> procedures = new LinkedHashMap<>();
    private final Map<String, CreateFunctionStmt> functions = new LinkedHashMap<>();
    private final Map<String, JavaSourceEntry> javaSources = new LinkedHashMap<>();
    private final Map<String, byte[]> javaClassBytes = new LinkedHashMap<>();

    public Map<String, Table> tables() {
        return Collections.unmodifiableMap(tables);
    }

    public boolean hasTable(String name) {
        return tables.containsKey(normalize(name));
    }

    public Table getTable(String name) {
        Table table = tables.get(normalize(name));
        if (table == null) {
            throw DatabaseException.tableOrViewNotFound(name);
        }
        return table;
    }

    public void createTable(Table table, boolean orReplace) {
        String key = normalize(table.name());
        if (tables.containsKey(key) && !orReplace) {
            throw DatabaseException.duplicateObject("Table already exists: " + table.name());
        }
        tables.put(key, table);
    }

    public void dropTable(String name, boolean ifExists) {
        String key = normalize(name);
        Table removed = tables.remove(key);
        if (removed == null && !ifExists) {
            throw DatabaseException.tableOrViewNotFound(name);
        }
    }

    public void putProcedure(CreateProcedureStmt stmt) {
        procedures.put(normalize(stmt.name()), stmt);
    }

    public CreateProcedureStmt getProcedure(String name) {
        CreateProcedureStmt stmt = procedures.get(normalize(name));
        if (stmt == null) {
            throw DatabaseException.internal("Procedure not found: " + name);
        }
        return stmt;
    }

    public boolean hasProcedure(String name) {
        return procedures.containsKey(normalize(name));
    }

    public void putFunction(CreateFunctionStmt stmt) {
        functions.put(normalize(stmt.name()), stmt);
    }

    public CreateFunctionStmt getFunction(String name) {
        CreateFunctionStmt stmt = functions.get(normalize(name));
        if (stmt == null) {
            throw DatabaseException.internal("Function not found: " + name);
        }
        return stmt;
    }

    public boolean hasFunction(String name) {
        return functions.containsKey(normalize(name));
    }

    public Map<String, CreateProcedureStmt> procedures() {
        return Collections.unmodifiableMap(procedures);
    }

    public Map<String, CreateFunctionStmt> functions() {
        return Collections.unmodifiableMap(functions);
    }

    public void putJavaSource(String name, String sourceText) {
        JavaSourceEntry entry = new JavaSourceEntry(name, sourceText);
        javaSources.put(entry.name(), entry);
    }

    public JavaSourceEntry getJavaSource(String name) {
        JavaSourceEntry entry = javaSources.get(normalize(name));
        if (entry == null) {
            throw DatabaseException.internal("Java source not found: " + name);
        }
        return entry;
    }

    public boolean hasJavaSource(String name) {
        return javaSources.containsKey(normalize(name));
    }

    public Map<String, JavaSourceEntry> javaSources() {
        return Collections.unmodifiableMap(javaSources);
    }

    public void putJavaClassBytes(String className, byte[] bytes) {
        if (className == null || className.isBlank()) {
            throw DatabaseException.internal("Java class name cannot be null or blank");
        }
        javaClassBytes.put(className.trim(), bytes.clone());
    }

    public byte[] getJavaClassBytes(String className) {
        byte[] bytes = javaClassBytes.get(className == null ? null : className.trim());
        if (bytes == null) {
            throw DatabaseException.internal("Compiled Java class not found: " + className);
        }
        return bytes.clone();
    }

    public boolean hasJavaClassBytes(String className) {
        return javaClassBytes.containsKey(className == null ? null : className.trim());
    }

    public Map<String, byte[]> javaClassBytes() {
        Map<String, byte[]> copy = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> e : javaClassBytes.entrySet()) {
            copy.put(e.getKey(), e.getValue().clone());
        }
        return Collections.unmodifiableMap(copy);
    }

    private static String normalize(String name) {
        if (name == null || name.isBlank()) {
            throw DatabaseException.internal("Catalog name cannot be null or blank");
        }
        return name.trim().toUpperCase(Locale.ROOT);
    }
}
