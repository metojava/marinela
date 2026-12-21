package com.plsqldb.jvm;

import com.plsqldb.common.DatabaseException;
import com.plsqldb.common.Value;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class JavaCallSpecInvoker {

    public Value invoke(String callSpec, List<Value> arguments, ClassLoader classLoader) {
        if (callSpec == null || callSpec.isBlank()) {
            throw DatabaseException.valueError("Java call spec cannot be empty");
        }
        ParsedCallSpec spec = parse(callSpec);
        try {
            Class<?> clazz = Class.forName(spec.className(), true, classLoader);
            Method method = resolveMethod(clazz, spec.methodName(), spec.parameterTypes());
            if (!Modifier.isStatic(method.getModifiers())) {
                throw DatabaseException.valueError("Java stored procedure method must be static: " + spec.className() + "." + spec.methodName());
            }
            Object[] javaArgs = convertArguments(arguments, method.getParameterTypes());
            Object result = method.invoke(null, javaArgs);
            if (method.getReturnType() == Void.TYPE) {
                return Value.nullValue();
            }
            return Value.fromJava(result);
        } catch (DatabaseException e) {
            throw e;
        } catch (ClassNotFoundException e) {
            throw DatabaseException.valueError("Java class not found for call spec: " + spec.className());
        } catch (NoSuchMethodException e) {
            throw DatabaseException.valueError("Java method not found for call spec: " + callSpec);
        } catch (IllegalAccessException e) {
            throw DatabaseException.valueError("Cannot access Java method for call spec: " + callSpec);
        } catch (java.lang.reflect.InvocationTargetException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            if (cause instanceof DatabaseException de) {
                throw de;
            }
            throw DatabaseException.internal("Java stored procedure threw exception: " + cause.getClass().getName() + ": " + cause.getMessage(), cause);
        }
    }

    private Object[] convertArguments(List<Value> args, Class<?>[] parameterTypes) {
        if (args.size() != parameterTypes.length) {
            throw DatabaseException.valueError("Java call argument count mismatch: expected " + parameterTypes.length + " but got " + args.size());
        }
        Object[] out = new Object[parameterTypes.length];
        for (int i = 0; i < parameterTypes.length; i++) {
            out[i] = Value.toJavaObject(args.get(i), parameterTypes[i]);
        }
        return out;
    }

    private Method resolveMethod(Class<?> clazz, String methodName, List<String> parameterTypeNames) throws NoSuchMethodException {
        if (parameterTypeNames != null) {
            Class<?>[] types = new Class<?>[parameterTypeNames.size()];
            for (int i = 0; i < parameterTypeNames.size(); i++) {
                types[i] = resolveType(parameterTypeNames.get(i));
            }
            return clazz.getMethod(methodName, types);
        }
        // no explicit signature: find unique method by name
        Method found = null;
        for (Method m : clazz.getMethods()) {
            if (m.getName().equals(methodName) && Modifier.isStatic(m.getModifiers())) {
                if (found != null) {
                    throw DatabaseException.valueError("Ambiguous Java method name in call spec; specify parameter types: " + clazz.getName() + "." + methodName);
                }
                found = m;
            }
        }
        if (found == null) {
            throw new NoSuchMethodException(clazz.getName() + "." + methodName);
        }
        return found;
    }

    private Class<?> resolveType(String name) {
        String n = name.trim();
        String lower = n.toLowerCase(Locale.ROOT);
        return switch (lower) {
            case "int", "integer" -> int.class;
            case "long" -> long.class;
            case "double" -> double.class;
            case "float" -> float.class;
            case "boolean" -> boolean.class;
            case "short" -> short.class;
            case "byte" -> byte.class;
            case "char", "character" -> char.class;
            case "string", "java.lang.string" -> String.class;
            case "java.math.bigdecimal", "bigdecimal", "number", "decimal" -> BigDecimal.class;
            case "java.time.localdatetime", "localdatetime", "date", "timestamp" -> LocalDateTime.class;
            case "object", "java.lang.object" -> Object.class;
            default -> {
                try {
                    yield Class.forName(n);
                } catch (ClassNotFoundException e) {
                    throw DatabaseException.valueError("Unsupported Java parameter type in call spec: " + name);
                }
            }
        };
    }

    private ParsedCallSpec parse(String callSpec) {
        String s = callSpec.trim();
        // remove trailing semicolon if present
        if (s.endsWith(";")) s = s.substring(0, s.length() - 1).trim();

        String returnType = null;
        int returnIdx = indexOfIgnoreCase(s, " return ");
        if (returnIdx >= 0) {
            returnType = s.substring(returnIdx + 8).trim();
            s = s.substring(0, returnIdx).trim();
        }

        int parenOpen = s.indexOf('(');
        int parenClose = s.lastIndexOf(')');
        String beforeParen;
        List<String> paramTypes = null;
        if (parenOpen >= 0) {
            if (parenClose < parenOpen) {
                throw DatabaseException.valueError("Invalid Java call spec (missing ')'): " + callSpec);
            }
            beforeParen = s.substring(0, parenOpen).trim();
            String inside = s.substring(parenOpen + 1, parenClose).trim();
            paramTypes = new ArrayList<>();
            if (!inside.isEmpty()) {
                for (String part : inside.split(",")) {
                    String p = part.trim();
                    if (!p.isEmpty()) {
                        paramTypes.add(p);
                    }
                }
            }
        } else {
            beforeParen = s;
        }

        int lastDot = beforeParen.lastIndexOf('.');
        if (lastDot <= 0 || lastDot == beforeParen.length() - 1) {
            throw DatabaseException.valueError("Invalid Java call spec (expected Class.method): " + callSpec);
        }
        String className = beforeParen.substring(0, lastDot).trim();
        String methodName = beforeParen.substring(lastDot + 1).trim();
        if (className.isEmpty() || methodName.isEmpty()) {
            throw DatabaseException.valueError("Invalid Java call spec: " + callSpec);
        }
        return new ParsedCallSpec(className, methodName, paramTypes, returnType);
    }

    private int indexOfIgnoreCase(String s, String needle) {
        return s.toLowerCase(Locale.ROOT).indexOf(needle.toLowerCase(Locale.ROOT));
    }

    private record ParsedCallSpec(String className, String methodName, List<String> parameterTypes, String returnTypeName) { }
}
