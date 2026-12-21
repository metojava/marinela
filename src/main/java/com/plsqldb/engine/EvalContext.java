package com.plsqldb.engine;

import com.plsqldb.common.Value;

public interface EvalContext {
    Value resolveIdentifier(String name);

    Value resolveQualified(String qualifier, String name);

    default Value resolveCursorAttribute(String cursorName, String attribute) {
        throw new UnsupportedOperationException("Cursor attributes are not supported in this context");
    }

    default Value callFunction(String qualifiedName, java.util.List<Value> args) {
        throw new UnsupportedOperationException("Function calls are not supported in this context: " + qualifiedName);
    }
}
