package com.plsqldb.ast;

import com.plsqldb.common.DataType;
import java.io.Serializable;
import java.util.Objects;

/**
 * Declarations allowed in a PL/SQL DECLARE section.
 */
public sealed interface PlsqlDeclaration extends Serializable permits
        PlsqlDeclaration.VariableDecl,
        PlsqlDeclaration.CursorDecl {

    SourcePos pos();

    String name();

    /**
     * Variable or constant declaration.
     * typeAnchor supports anchors like "users.id%TYPE" or "v_x%TYPE".
     */
    record VariableDecl(
            String name,
            DataType dataType,
            Integer length,
            String typeAnchor,
            boolean constant,
            Expression defaultValue,
            boolean notNull,
            SourcePos pos
    ) implements PlsqlDeclaration {
        public VariableDecl {
            Objects.requireNonNull(name, "name");
            if (dataType == null && (typeAnchor == null || typeAnchor.isBlank())) {
                throw new IllegalArgumentException("Variable declaration must have a data type or %TYPE anchor");
            }
            Objects.requireNonNull(pos, "pos");
        }

        public boolean isTypeAnchored() {
            return typeAnchor != null && !typeAnchor.isBlank();
        }
    }

    /**
     * Explicit cursor declaration.
     */
    record CursorDecl(String name, SelectStmt query, SourcePos pos) implements PlsqlDeclaration {
        public CursorDecl {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(query, "query");
            Objects.requireNonNull(pos, "pos");
        }
    }
}
