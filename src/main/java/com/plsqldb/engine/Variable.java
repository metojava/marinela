package com.plsqldb.engine;

import com.plsqldb.common.DataType;
import com.plsqldb.common.DatabaseException;
import com.plsqldb.common.Value;
import java.util.Objects;

public final class Variable {
    private final String name;
    private final DataType type;
    private final boolean constant;
    private final boolean notNull;
    private Value value;
    private boolean initialized;

    public Variable(String name, DataType type, boolean constant, boolean notNull, Value initialValue) {
        if (name == null || name.isBlank()) {
            throw DatabaseException.internal("Variable name cannot be null/blank");
        }
        this.name = name.toUpperCase();
        this.type = Objects.requireNonNull(type, "type");
        this.constant = constant;
        this.notNull = notNull;
        this.value = initialValue == null ? Value.nullValue() : initialValue;
        this.initialized = true;
        if (this.notNull && this.value.isNull()) {
            throw DatabaseException.valueError("Variable " + this.name + " cannot be NULL");
        }
    }

    public String name() {
        return name;
    }

    public DataType type() {
        return type;
    }

    public boolean constant() {
        return constant;
    }

    public boolean notNull() {
        return notNull;
    }

    public Value value() {
        return value;
    }

    public void setValue(Value newValue) {
        if (constant) {
            throw DatabaseException.valueError("Cannot assign to constant " + name);
        }
        Value v = newValue == null ? Value.nullValue() : newValue;
        if (notNull && v.isNull()) {
            throw DatabaseException.valueError("Variable " + name + " cannot be NULL");
        }
        this.value = v;
        this.initialized = true;
    }

    public void forceSet(Value newValue) {
        // used for OUT parameter initialization
        Value v = newValue == null ? Value.nullValue() : newValue;
        if (notNull && v.isNull()) {
            throw DatabaseException.valueError("Variable " + name + " cannot be NULL");
        }
        this.value = v;
        this.initialized = true;
    }
}
