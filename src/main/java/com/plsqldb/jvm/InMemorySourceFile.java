package com.plsqldb.jvm;

import javax.tools.SimpleJavaFileObject;
import java.net.URI;

public final class InMemorySourceFile extends SimpleJavaFileObject {
    private final String sourceCode;

    public InMemorySourceFile(String className, String sourceCode) {
        super(URI.create("string:///" + className.replace('.', '/') + Kind.SOURCE.extension), Kind.SOURCE);
        this.sourceCode = sourceCode;
    }

    @Override
    public CharSequence getCharContent(boolean ignoreEncodingErrors) {
        return sourceCode;
    }
}
