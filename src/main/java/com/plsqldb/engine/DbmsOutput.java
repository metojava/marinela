package com.plsqldb.engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Thread-local DBMS_OUTPUT buffer so concurrent executions do not mix output.
 */
public final class DbmsOutput {
    private final ThreadLocal<List<String>> lines = ThreadLocal.withInitial(ArrayList::new);
    private volatile boolean enabled = true;

    public void enable() {
        this.enabled = true;
    }

    public void disable() {
        this.enabled = false;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void putLine(String line) {
        if (enabled) {
            lines.get().add(line == null ? "" : line);
        }
    }

    public List<String> getLines() {
        return Collections.unmodifiableList(lines.get());
    }

    public List<String> drainLines() {
        List<String> current = lines.get();
        List<String> copy = new ArrayList<>(current);
        current.clear();
        return copy;
    }

    public void clear() {
        lines.get().clear();
    }
}
