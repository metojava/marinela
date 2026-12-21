package com.plsqldb.engine;

import com.plsqldb.common.DatabaseException;
import com.plsqldb.common.Value;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

public final class SymbolTable {
    private final SymbolTable parent;
    private final Map<String, Variable> variables = new LinkedHashMap<>();

    public SymbolTable() {
        this(null);
    }

    public SymbolTable(SymbolTable parent) {
        this.parent = parent;
    }

    public SymbolTable parent() {
        return parent;
    }

    public void declare(Variable variable) {
        String key = normalize(variable.name());
        if (variables.containsKey(key)) {
            throw DatabaseException.duplicateObject("Variable already declared: " + variable.name());
        }
        variables.put(key, variable);
    }

    public boolean isDeclaredHere(String name) {
        return variables.containsKey(normalize(name));
    }

    public Variable resolve(String name) {
        String key = normalize(name);
        Variable v = variables.get(key);
        if (v != null) return v;
        if (parent != null) return parent.resolve(name);
        throw DatabaseException.columnNotFound(name); // reuse identifier error style
    }

    public boolean exists(String name) {
        String key = normalize(name);
        if (variables.containsKey(key)) return true;
        return parent != null && parent.exists(name);
    }

    public Value get(String name) {
        return resolve(name).value();
    }

    public void assign(String name, Value value) {
        resolve(name).setValue(value);
    }

    public Map<String, Variable> localVariables() {
        return variables;
    }

    private static String normalize(String name) {
        if (name == null) throw DatabaseException.internal("Variable name cannot be null");
        return name.trim().toUpperCase(Locale.ROOT);
    }
}
