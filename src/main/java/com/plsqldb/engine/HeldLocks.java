package com.plsqldb.engine;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Holds locks acquired for the duration of a transaction on one thread. */
final class HeldLocks implements AutoCloseable {
    private final List<AutoCloseable> scopes = new ArrayList<>();
    private final Set<String> tables = new LinkedHashSet<>();
    private boolean global;

    boolean hasTables(Set<String> normalizedNames) {
        return tables.containsAll(normalizedNames);
    }

    void add(AutoCloseable scope, Set<String> normalizedNames, boolean isGlobal) {
        scopes.add(scope);
        tables.addAll(normalizedNames);
        if (isGlobal) global = true;
    }

    boolean isGlobal() {
        return global;
    }

    @Override
    public void close() {
        for (int i = scopes.size() - 1; i >= 0; i--) {
            try {
                scopes.get(i).close();
            } catch (Exception ignored) {
                // lock release should not fail
            }
        }
        scopes.clear();
        tables.clear();
        global = false;
    }
}
