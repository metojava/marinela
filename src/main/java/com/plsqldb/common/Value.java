package com.plsqldb.common;

import java.io.Serializable;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Objects;

/**
 * Runtime value type for all SQL/PLSQL data in the engine.
 * All values are immutable.
 */
public sealed interface Value extends Serializable permits Value.NumberValue, Value.Varchar2Value, Value.BooleanValue, Value.DateValue, Value.NullValue {

    MathContext MATH_CONTEXT = new MathContext(34, RoundingMode.HALF_UP);
    DateTimeFormatter DATE_DISPLAY_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    DateTimeFormatter DATE_PARSE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    DateTimeFormatter DATE_PARSE_DATE_ONLY = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    DataType type();

    Object toJava();

    String display();

    default boolean isNull() {
        return this instanceof NullValue;
    }

    default boolean asBoolean() {
        if (this instanceof BooleanValue b) {
            return b.value();
        }
        throw DatabaseException.typeMismatch("Expected BOOLEAN value but got " + typeName());
    }

    default BigDecimal asNumber() {
        if (this instanceof NumberValue n) {
            return n.value();
        }
        throw DatabaseException.typeMismatch("Expected NUMBER value but got " + typeName());
    }

    default String asString() {
        if (this instanceof Varchar2Value v) {
            return v.value();
        }
        throw DatabaseException.typeMismatch("Expected VARCHAR2 value but got " + typeName());
    }

    default LocalDateTime asDate() {
        if (this instanceof DateValue d) {
            return d.value();
        }
        throw DatabaseException.typeMismatch("Expected DATE value but got " + typeName());
    }

    default String typeName() {
        return this instanceof NullValue ? "NULL" : type().name();
    }

    static NumberValue number(BigDecimal value) {
        Objects.requireNonNull(value, "value");
        return new NumberValue(value.stripTrailingZeros());
    }

    static NumberValue number(long value) {
        return new NumberValue(BigDecimal.valueOf(value));
    }

    static NumberValue number(String value) {
        try {
            return new NumberValue(new BigDecimal(value.trim()).stripTrailingZeros());
        } catch (NumberFormatException e) {
            throw DatabaseException.invalidNumber(value);
        }
    }

    static Varchar2Value varchar2(String value) {
        Objects.requireNonNull(value, "value");
        return new Varchar2Value(value);
    }

    static BooleanValue bool(boolean value) {
        return value ? BooleanValue.TRUE : BooleanValue.FALSE;
    }

    static DateValue date(LocalDateTime value) {
        Objects.requireNonNull(value, "value");
        return new DateValue(value);
    }

    static Value dateFromString(String text) {
        if (text == null) {
            return NullValue.INSTANCE;
        }
        String trimmed = text.trim();
        try {
            return new DateValue(LocalDateTime.parse(trimmed, DATE_PARSE_FORMAT));
        } catch (DateTimeParseException ignored) {
            // try date-only
        }
        try {
            LocalDate d = LocalDate.parse(trimmed, DATE_PARSE_DATE_ONLY);
            return new DateValue(d.atStartOfDay());
        } catch (DateTimeParseException e) {
            throw DatabaseException.valueError("Invalid DATE literal: " + text);
        }
    }

    static NullValue nullValue() {
        return NullValue.INSTANCE;
    }

    /**
     * Converts a raw Java object into a Value.
     */
    static Value fromJava(Object value) {
        if (value == null) {
            return NullValue.INSTANCE;
        }
        if (value instanceof Value v) {
            return v;
        }
        if (value instanceof BigDecimal bd) {
            return number(bd);
        }
        if (value instanceof Integer i) {
            return number(BigDecimal.valueOf(i));
        }
        if (value instanceof Long l) {
            return number(BigDecimal.valueOf(l));
        }
        if (value instanceof Short s) {
            return number(BigDecimal.valueOf(s.longValue()));
        }
        if (value instanceof Byte b) {
            return number(BigDecimal.valueOf(b.longValue()));
        }
        if (value instanceof Double d) {
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                throw DatabaseException.valueError("Cannot convert non-finite double to NUMBER");
            }
            return number(BigDecimal.valueOf(d));
        }
        if (value instanceof Float f) {
            if (Float.isNaN(f) || Float.isInfinite(f)) {
                throw DatabaseException.valueError("Cannot convert non-finite float to NUMBER");
            }
            return number(BigDecimal.valueOf(f.doubleValue()));
        }
        if (value instanceof String s) {
            return varchar2(s);
        }
        if (value instanceof Boolean b) {
            return bool(b);
        }
        if (value instanceof LocalDateTime dt) {
            return date(dt);
        }
        if (value instanceof LocalDate d) {
            return date(d.atStartOfDay());
        }
        throw DatabaseException.typeMismatch("Unsupported Java type for Value conversion: " + value.getClass().getName());
    }

    /**
     * Converts a Value to a Java object suitable for reflection invocation.
     */
    static Object toJavaObject(Value value, Class<?> targetType) {
        if (value == null || value.isNull()) {
            if (targetType.isPrimitive()) {
                throw DatabaseException.typeMismatch("Cannot assign NULL to primitive parameter of type " + targetType.getName());
            }
            return null;
        }
        if (targetType == String.class || targetType == Object.class) {
            if (value instanceof Varchar2Value v) return v.value();
            if (value instanceof NumberValue n) return n.value().toPlainString();
            if (value instanceof BooleanValue b) return String.valueOf(b.value());
            if (value instanceof DateValue d) return d.value().format(DATE_DISPLAY_FORMAT);
        }
        if (targetType == BigDecimal.class) {
            return value.asNumber();
        }
        if (targetType == int.class || targetType == Integer.class) {
            return value.asNumber().intValueExact();
        }
        if (targetType == long.class || targetType == Long.class) {
            return value.asNumber().longValueExact();
        }
        if (targetType == double.class || targetType == Double.class) {
            return value.asNumber().doubleValue();
        }
        if (targetType == boolean.class || targetType == Boolean.class) {
            return value.asBoolean();
        }
        if (targetType == LocalDateTime.class) {
            return value.asDate();
        }
        if (targetType == Value.class) {
            return value;
        }
        throw DatabaseException.typeMismatch("Cannot convert " + value.typeName() + " to Java type " + targetType.getName());
    }

    /**
     * Compares two values using SQL-like ordering. NULLs are considered equal to each other for ordering purposes
     * only in this helper when requested; callers implementing SQL semantics should handle NULL separately.
     */
    static int compare(Value left, Value right) {
        if (left instanceof NullValue && right instanceof NullValue) {
            return 0;
        }
        if (left instanceof NullValue) {
            return -1;
        }
        if (right instanceof NullValue) {
            return 1;
        }
        if (left instanceof NumberValue ln && right instanceof NumberValue rn) {
            return ln.value().compareTo(rn.value());
        }
        if (left instanceof Varchar2Value ls && right instanceof Varchar2Value rs) {
            return ls.value().compareTo(rs.value());
        }
        if (left instanceof BooleanValue lb && right instanceof BooleanValue rb) {
            return Boolean.compare(lb.value(), rb.value());
        }
        if (left instanceof DateValue ld && right instanceof DateValue rd) {
            return ld.value().compareTo(rd.value());
        }
        throw DatabaseException.typeMismatch("Cannot compare " + left.typeName() + " and " + right.typeName());
    }

    static boolean equalsValue(Value left, Value right) {
        if (left instanceof NullValue || right instanceof NullValue) {
            return false; // SQL NULL semantics for =
        }
        if (left.getClass() != right.getClass()) {
            // allow numeric cross-compare only same type; otherwise type mismatch
            if (left instanceof NumberValue ln && right instanceof NumberValue rn) {
                return ln.value().compareTo(rn.value()) == 0;
            }
            throw DatabaseException.typeMismatch("Cannot compare " + left.typeName() + " and " + right.typeName());
        }
        return switch (left) {
            case NumberValue ln -> ln.value().compareTo(((NumberValue) right).value()) == 0;
            case Varchar2Value ls -> ls.value().equals(((Varchar2Value) right).value());
            case BooleanValue lb -> lb.value() == ((BooleanValue) right).value();
            case DateValue ld -> ld.value().equals(((DateValue) right).value());
            case NullValue ignored -> false;
        };
    }

    // ---------- Concrete value records ----------

    record NumberValue(BigDecimal value) implements Value {
        public NumberValue {
            Objects.requireNonNull(value, "value");
            value = value.stripTrailingZeros();
            if (value.compareTo(BigDecimal.ZERO) == 0) {
                value = BigDecimal.ZERO;
            }
        }

        @Override
        public DataType type() {
            return DataType.NUMBER;
        }

        @Override
        public Object toJava() {
            return value;
        }

        @Override
        public String display() {
            return value.toPlainString();
        }
    }

    record Varchar2Value(String value) implements Value {
        public Varchar2Value {
            Objects.requireNonNull(value, "value");
        }

        @Override
        public DataType type() {
            return DataType.VARCHAR2;
        }

        @Override
        public Object toJava() {
            return value;
        }

        @Override
        public String display() {
            return value;
        }
    }

    record BooleanValue(boolean value) implements Value {
        public static final BooleanValue TRUE = new BooleanValue(true);
        public static final BooleanValue FALSE = new BooleanValue(false);

        @Override
        public DataType type() {
            return DataType.BOOLEAN;
        }

        @Override
        public Object toJava() {
            return value;
        }

        @Override
        public String display() {
            return value ? "TRUE" : "FALSE";
        }
    }

    record DateValue(LocalDateTime value) implements Value {
        public DateValue {
            Objects.requireNonNull(value, "value");
        }

        @Override
        public DataType type() {
            return DataType.DATE;
        }

        @Override
        public Object toJava() {
            return value;
        }

        @Override
        public String display() {
            return value.format(DATE_DISPLAY_FORMAT);
        }
    }

    record NullValue() implements Value {
        public static final NullValue INSTANCE = new NullValue();

        @Override
        public DataType type() {
            return null;
        }

        @Override
        public Object toJava() {
            return null;
        }

        @Override
        public String display() {
            return "NULL";
        }
    }
}
