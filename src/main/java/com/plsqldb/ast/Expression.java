package com.plsqldb.ast;

import com.plsqldb.common.Value;
import java.io.Serializable;
import java.util.List;
import java.util.Objects;

/**
 * Sealed hierarchy of SQL/PLSQL expressions.
 */
public sealed interface Expression extends Serializable permits
        Expression.LiteralExpr,
        Expression.IdentifierExpr,
        Expression.QualifiedNameExpr,
        Expression.UnaryExpr,
        Expression.BinaryExpr,
        Expression.FunctionCallExpr,
        Expression.IsNullExpr,
        Expression.CursorAttributeExpr {

    SourcePos pos();

    record LiteralExpr(Value value, SourcePos pos) implements Expression {
        public LiteralExpr {
            Objects.requireNonNull(value, "value");
            Objects.requireNonNull(pos, "pos");
        }
    }

    /**
     * Simple identifier (column name, variable name, parameter name, cursor name).
     */
    record IdentifierExpr(String name, SourcePos pos) implements Expression {
        public IdentifierExpr {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(pos, "pos");
        }
    }

    /**
     * Qualified name such as table.column.
     */
    record QualifiedNameExpr(String qualifier, String name, SourcePos pos) implements Expression {
        public QualifiedNameExpr {
            Objects.requireNonNull(qualifier, "qualifier");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(pos, "pos");
        }
    }

    record UnaryExpr(UnaryOperator operator, Expression operand, SourcePos pos) implements Expression {
        public UnaryExpr {
            Objects.requireNonNull(operator, "operator");
            Objects.requireNonNull(operand, "operand");
            Objects.requireNonNull(pos, "pos");
        }
    }

    record BinaryExpr(Expression left, BinaryOperator operator, Expression right, SourcePos pos) implements Expression {
        public BinaryExpr {
            Objects.requireNonNull(left, "left");
            Objects.requireNonNull(operator, "operator");
            Objects.requireNonNull(right, "right");
            Objects.requireNonNull(pos, "pos");
        }
    }

    /**
     * Function call expression. Name may be qualified (e.g. DBMS_OUTPUT.PUT_LINE is a procedure, but generic calls
     * are represented as FunctionCallExpr/ProcedureCallStmt depending on context).
     */
    record FunctionCallExpr(List<String> nameParts, List<Expression> arguments, boolean distinct, SourcePos pos) implements Expression {
        public FunctionCallExpr {
            Objects.requireNonNull(nameParts, "nameParts");
            nameParts = List.copyOf(nameParts);
            Objects.requireNonNull(arguments, "arguments");
            arguments = List.copyOf(arguments);
            Objects.requireNonNull(pos, "pos");
            if (nameParts.isEmpty()) {
                throw new IllegalArgumentException("nameParts must not be empty");
            }
        }

        public String simpleName() {
            return nameParts.get(nameParts.size() - 1);
        }

        public String qualifiedName() {
            return String.join(".", nameParts);
        }
    }

    record IsNullExpr(Expression expression, boolean negated, SourcePos pos) implements Expression {
        public IsNullExpr {
            Objects.requireNonNull(expression, "expression");
            Objects.requireNonNull(pos, "pos");
        }
    }

    /**
     * Cursor attribute access, e.g. c%FOUND or c%NOTFOUND.
     */
    record CursorAttributeExpr(String cursorName, CursorAttribute attribute, SourcePos pos) implements Expression {
        public CursorAttributeExpr {
            Objects.requireNonNull(cursorName, "cursorName");
            Objects.requireNonNull(attribute, "attribute");
            Objects.requireNonNull(pos, "pos");
        }
    }

    enum UnaryOperator {
        NEGATE,
        PLUS,
        NOT
    }

    enum BinaryOperator {
        ADD,
        SUBTRACT,
        MULTIPLY,
        DIVIDE,
        CONCAT,
        EQ,
        NEQ,
        LT,
        LTE,
        GT,
        GTE,
        AND,
        OR
    }

    enum CursorAttribute {
        FOUND,
        NOTFOUND
    }
}
