package com.plsqldb.engine;

import com.plsqldb.ast.Expression;
import com.plsqldb.ast.Expression.BinaryOperator;
import com.plsqldb.ast.Expression.UnaryOperator;
import com.plsqldb.common.DatabaseException;
import com.plsqldb.common.Value;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class ExpressionEvaluator {

    public Value evaluate(Expression expr, EvalContext context) {
        if (expr == null) {
            return Value.nullValue();
        }
        if (expr instanceof Expression.LiteralExpr lit) {
            return lit.value();
        }
        if (expr instanceof Expression.IdentifierExpr id) {
            return context.resolveIdentifier(id.name());
        }
        if (expr instanceof Expression.QualifiedNameExpr q) {
            return context.resolveQualified(q.qualifier(), q.name());
        }
        if (expr instanceof Expression.UnaryExpr unary) {
            return evalUnary(unary, context);
        }
        if (expr instanceof Expression.BinaryExpr binary) {
            return evalBinary(binary, context);
        }
        if (expr instanceof Expression.IsNullExpr isNull) {
            Value v = evaluate(isNull.expression(), context);
            boolean result = v.isNull();
            return Value.bool(isNull.negated() ? !result : result);
        }
        if (expr instanceof Expression.FunctionCallExpr call) {
            List<Value> args = new ArrayList<>();
            for (Expression arg : call.arguments()) {
                args.add(evaluate(arg, context));
            }
            return context.callFunction(call.qualifiedName().toUpperCase(Locale.ROOT), args);
        }
        if (expr instanceof Expression.CursorAttributeExpr attr) {
            return context.resolveCursorAttribute(attr.cursorName(), attr.attribute().name());
        }
        throw DatabaseException.notSupported("Unsupported expression type: " + expr.getClass().getSimpleName());
    }

    private Value evalUnary(Expression.UnaryExpr unary, EvalContext context) {
        Value v = evaluate(unary.operand(), context);
        UnaryOperator op = unary.operator();
        return switch (op) {
            case PLUS -> {
                if (v.isNull()) yield Value.nullValue();
                yield Value.number(v.asNumber());
            }
            case NEGATE -> {
                if (v.isNull()) yield Value.nullValue();
                yield Value.number(v.asNumber().negate());
            }
            case NOT -> {
                if (v.isNull()) yield Value.nullValue();
                yield Value.bool(!v.asBoolean());
            }
        };
    }

    private Value evalBinary(Expression.BinaryExpr binary, EvalContext context) {
        BinaryOperator op = binary.operator();
        if (op == BinaryOperator.AND) {
            return evalAnd(binary, context);
        }
        if (op == BinaryOperator.OR) {
            return evalOr(binary, context);
        }

        Value left = evaluate(binary.left(), context);
        Value right = evaluate(binary.right(), context);

        return switch (op) {
            case ADD -> arithmetic(left, right, ArithmeticOp.ADD);
            case SUBTRACT -> arithmetic(left, right, ArithmeticOp.SUB);
            case MULTIPLY -> arithmetic(left, right, ArithmeticOp.MUL);
            case DIVIDE -> arithmetic(left, right, ArithmeticOp.DIV);
            case CONCAT -> concat(left, right);
            case EQ -> compareOp(left, right, CompareOp.EQ);
            case NEQ -> compareOp(left, right, CompareOp.NEQ);
            case LT -> compareOp(left, right, CompareOp.LT);
            case LTE -> compareOp(left, right, CompareOp.LTE);
            case GT -> compareOp(left, right, CompareOp.GT);
            case GTE -> compareOp(left, right, CompareOp.GTE);
            case AND, OR -> throw DatabaseException.internal("Logical operator handled earlier: " + op);
        };
    }

    private Value evalAnd(Expression.BinaryExpr binary, EvalContext context) {
        Value left = evaluate(binary.left(), context);
        if (!left.isNull() && !left.asBoolean()) {
            return Value.bool(false); // FALSE AND anything (including NULL) => FALSE
        }
        Value right = evaluate(binary.right(), context);
        if (left.isNull()) {
            if (right.isNull()) return Value.nullValue();
            return right.asBoolean() ? Value.nullValue() : Value.bool(false);
        }
        // left is true
        if (right.isNull()) return Value.nullValue();
        return Value.bool(right.asBoolean());
    }

    private Value evalOr(Expression.BinaryExpr binary, EvalContext context) {
        Value left = evaluate(binary.left(), context);
        if (!left.isNull() && left.asBoolean()) {
            return Value.bool(true); // TRUE OR anything => TRUE
        }
        Value right = evaluate(binary.right(), context);
        if (left.isNull()) {
            if (right.isNull()) return Value.nullValue();
            return right.asBoolean() ? Value.bool(true) : Value.nullValue();
        }
        // left is false
        if (right.isNull()) return Value.nullValue();
        return Value.bool(right.asBoolean());
    }

    private enum ArithmeticOp { ADD, SUB, MUL, DIV }
    private enum CompareOp { EQ, NEQ, LT, LTE, GT, GTE }

    private Value arithmetic(Value left, Value right, ArithmeticOp op) {
        if (left.isNull() || right.isNull()) {
            return Value.nullValue();
        }
        BigDecimal l = left.asNumber();
        BigDecimal r = right.asNumber();
        BigDecimal result = switch (op) {
            case ADD -> l.add(r);
            case SUB -> l.subtract(r);
            case MUL -> l.multiply(r);
            case DIV -> {
                if (r.compareTo(BigDecimal.ZERO) == 0) {
                    throw DatabaseException.zeroDivide();
                }
                yield l.divide(r, Value.MATH_CONTEXT);
            }
        };
        return Value.number(result);
    }

    private Value concat(Value left, Value right) {
        // Oracle-style: NULL treated as empty string in concatenation
        String l = left.isNull() ? "" : toText(left);
        String r = right.isNull() ? "" : toText(right);
        return Value.varchar2(l + r);
    }

    private String toText(Value v) {
        return switch (v) {
            case Value.Varchar2Value s -> s.value();
            case Value.NumberValue n -> n.value().toPlainString();
            case Value.BooleanValue b -> b.display();
            case Value.DateValue d -> d.display();
            case Value.NullValue n -> "";
        };
    }

    private Value compareOp(Value left, Value right, CompareOp op) {
        if (left.isNull() || right.isNull()) {
            return Value.nullValue(); // SQL NULL semantics
        }
        if (left.getClass() != right.getClass()) {
            // allow number-varchar2 comparison? be strict except numeric promotion
            throw DatabaseException.typeMismatch("Cannot compare " + left.typeName() + " and " + right.typeName());
        }
        int cmp = Value.compare(left, right);
        boolean result = switch (op) {
            case EQ -> cmp == 0;
            case NEQ -> cmp != 0;
            case LT -> cmp < 0;
            case LTE -> cmp <= 0;
            case GT -> cmp > 0;
            case GTE -> cmp >= 0;
        };
        return Value.bool(result);
    }
}
