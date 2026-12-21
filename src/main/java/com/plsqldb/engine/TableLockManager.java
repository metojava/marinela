package com.plsqldb.engine;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Simple lock manager:
 * - global write lock for DDL / catalog-wide / unknown operations
 * - per-table locks for table-scoped operations (same table serialized)
 */
public final class TableLockManager {

    private final ReentrantReadWriteLock global = new ReentrantReadWriteLock(true);
    private final ConcurrentHashMap<String, ReentrantLock> tableLocks = new ConcurrentHashMap<>();

    public AutoCloseable lockGlobal() {
        global.writeLock().lock();
        return global.writeLock()::unlock;
    }

    public AutoCloseable lockGlobalRead() {
        global.readLock().lock();
        return global.readLock()::unlock;
    }

    public AutoCloseable lockTables(Collection<String> tableNames) {
        // If no table names, be safe.
        if (tableNames == null || tableNames.isEmpty()) {
            return lockGlobal();
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String name : tableNames) {
            if (name != null && !name.isBlank()) {
                normalized.add(name.toUpperCase(Locale.ROOT));
            }
        }
        if (normalized.isEmpty()) {
            return lockGlobal();
        }

        // Acquire global read lock so global write operations (DDL/persist) are exclusive.
        global.readLock().lock();
        List<String> ordered = new ArrayList<>(normalized);
        ordered.sort(Comparator.naturalOrder());
        List<ReentrantLock> acquired = new ArrayList<>(ordered.size());
        try {
            for (String name : ordered) {
                ReentrantLock lock = tableLocks.computeIfAbsent(name, k -> new ReentrantLock(true));
                lock.lock();
                acquired.add(lock);
            }
        } catch (RuntimeException e) {
            for (int i = acquired.size() - 1; i >= 0; i--) {
                acquired.get(i).unlock();
            }
            global.readLock().unlock();
            throw e;
        }

        return () -> {
            for (int i = acquired.size() - 1; i >= 0; i--) {
                acquired.get(i).unlock();
            }
            global.readLock().unlock();
        };
    }
}
