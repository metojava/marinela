package com.plsqldb.engine;

import com.plsqldb.common.DatabaseException;
import com.plsqldb.storage.Row;
import com.plsqldb.storage.Table;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Lightweight transaction support with undo logging of affected rows.
 *
 * Transactions are tracked per executing thread via ThreadLocal so CLI, GUI, and
 * web requests do not share transaction state. Locks are held by DatabaseEngine
 * until commit/rollback; this manager only records before-images for undo.
 */
public final class TransactionManager {

    public enum ChangeType { INSERT, UPDATE, DELETE }

    public record UndoEntry(Table table, ChangeType type, Row before, Row after) {}

    private static final class TxState {
        final List<UndoEntry> undo = new ArrayList<>();
        final Deque<NamedSavepoint> savepoints = new ArrayDeque<>();
    }

    private record NamedSavepoint(String name, int undoIndex) {}

    private final ThreadLocal<TxState> current = new ThreadLocal<>();

    public boolean isActive() {
        return current.get() != null;
    }

    public void begin() {
        if (isActive()) {
            throw DatabaseException.internal("Transaction already active");
        }
        current.set(new TxState());
    }

    public void recordInsert(Table table, Row inserted) {
        TxState s = current.get();
        if (s != null) s.undo.add(new UndoEntry(table, ChangeType.INSERT, null, Row.copyOf(inserted)));
    }

    public void recordUpdate(Table table, Row before, Row after) {
        TxState s = current.get();
        if (s != null) s.undo.add(new UndoEntry(table, ChangeType.UPDATE, Row.copyOf(before), Row.copyOf(after)));
    }

    public void recordDelete(Table table, Row deleted) {
        TxState s = current.get();
        if (s != null) s.undo.add(new UndoEntry(table, ChangeType.DELETE, Row.copyOf(deleted), null));
    }

    public void savepoint(String name) {
        TxState s = require();
        s.savepoints.push(new NamedSavepoint(name, s.undo.size()));
    }

    public void rollbackTo(String name) {
        TxState s = require();
        NamedSavepoint target = null;
        for (NamedSavepoint sp : s.savepoints) {
            if (sp.name().equalsIgnoreCase(name)) {
                target = sp;
                break;
            }
        }
        if (target == null) {
            throw DatabaseException.internal("Savepoint not found: " + name);
        }
        undoEntries(s, target.undoIndex());
        while (!s.savepoints.isEmpty() && !s.savepoints.peek().equals(target)) {
            s.savepoints.pop();
        }
    }

    public void commit() {
        require();
        current.remove();
    }

    public void rollback() {
        TxState s = require();
        undoEntries(s, 0);
        current.remove();
    }

    /** Rollback on disconnect/cleanup, ignoring "no transaction" errors. */
    public void rollbackIfActive() {
        if (isActive()) {
            rollback();
        }
    }

    private TxState require() {
        TxState s = current.get();
        if (s == null) {
            throw DatabaseException.internal("No active transaction");
        }
        return s;
    }

    private void undoEntries(TxState s, int fromIndex) {
        List<UndoEntry> entries = s.undo;
        for (int i = entries.size() - 1; i >= fromIndex; i--) {
            UndoEntry e = entries.get(i);
            switch (e.type()) {
                case INSERT -> e.table().deleteRows(List.of(e.after()));
                case UPDATE -> e.table().replaceRow(e.after(), e.before());
                case DELETE -> e.table().insert(e.before());
            }
        }
        while (entries.size() > fromIndex) {
            entries.remove(entries.size() - 1);
        }
    }
}
