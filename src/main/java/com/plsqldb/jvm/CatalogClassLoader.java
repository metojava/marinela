package com.plsqldb.jvm;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public final class CatalogClassLoader extends ClassLoader {
    private final Map<String, byte[]> classBytes = new LinkedHashMap<>();

    public CatalogClassLoader(ClassLoader parent) {
        super(parent);
    }

    public CatalogClassLoader() {
        this(CatalogClassLoader.class.getClassLoader());
    }

    public synchronized void addClass(String className, byte[] bytes) {
        Objects.requireNonNull(className, "className");
        Objects.requireNonNull(bytes, "bytes");
        classBytes.put(className, bytes.clone());
    }

    public synchronized void addClasses(Map<String, byte[]> classes) {
        if (classes == null) return;
        for (Map.Entry<String, byte[]> e : classes.entrySet()) {
            addClass(e.getKey(), e.getValue());
        }
    }

    public synchronized boolean hasClass(String className) {
        return classBytes.containsKey(className);
    }

    @Override
    protected synchronized Class<?> findClass(String name) throws ClassNotFoundException {
        byte[] bytes = classBytes.get(name);
        if (bytes == null) {
            throw new ClassNotFoundException(name);
        }
        return defineClass(name, bytes, 0, bytes.length);
    }
}
