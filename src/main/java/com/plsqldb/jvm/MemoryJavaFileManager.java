package com.plsqldb.jvm;

import javax.tools.FileObject;
import javax.tools.ForwardingJavaFileManager;
import javax.tools.JavaFileManager;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

public final class MemoryJavaFileManager extends ForwardingJavaFileManager<StandardJavaFileManager> {
    private final Map<String, InMemoryClassFile> compiledClasses = new LinkedHashMap<>();

    public MemoryJavaFileManager(StandardJavaFileManager delegate) {
        super(delegate);
    }

    @Override
    public JavaFileObject getJavaFileForOutput(Location location, String className, JavaFileObject.Kind kind, FileObject sibling) throws IOException {
        if (kind == JavaFileObject.Kind.CLASS) {
            InMemoryClassFile classFile = new InMemoryClassFile(className);
            compiledClasses.put(className, classFile);
            return classFile;
        }
        return super.getJavaFileForOutput(location, className, kind, sibling);
    }

    public Map<String, byte[]> getCompiledClassBytes() {
        Map<String, byte[]> result = new LinkedHashMap<>();
        for (Map.Entry<String, InMemoryClassFile> e : compiledClasses.entrySet()) {
            result.put(e.getKey(), e.getValue().getBytes());
        }
        return result;
    }
}
