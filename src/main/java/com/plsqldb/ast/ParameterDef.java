package com.plsqldb.ast;

import java.io.Serializable;

import com.plsqldb.common.DataType;
import java.util.Objects;

/**
 * Procedure/function parameter definition.
 */
public record ParameterDef(String name, ParameterMode mode, DataType dataType, Integer length, String typeAnchor) implements Serializable {
    public ParameterDef {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(mode, "mode");
        if (dataType == null && (typeAnchor == null || typeAnchor.isBlank())) {
            throw new IllegalArgumentException("Parameter must have a data type or %TYPE anchor");
        }
    }

    public boolean isTypeAnchored() {
        return typeAnchor != null && !typeAnchor.isBlank();
    }

    public enum ParameterMode {
        IN,
        OUT,
        IN_OUT
    }
}
