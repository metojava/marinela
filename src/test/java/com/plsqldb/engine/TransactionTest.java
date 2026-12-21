package com.plsqldb.engine;

import com.plsqldb.parser.Parser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TransactionTest {

    @TempDir
    Path tempDir;

    private void exec(DatabaseEngine engine, String script) {
        Parser.parseScript(script).forEach(engine::execute);
    }

    private List<String> selectIds(DatabaseEngine engine) {
        QueryResult r = engine.execute(Parser.parseScript("SELECT id FROM t ORDER BY id;").get(0));
        return r.rows().stream().map(row -> row.get(0).display()).toList();
    }

    @Test
    void commitAndRollback() {
        DatabaseEngine engine = new DatabaseEngine(tempDir);
        exec(engine, "CREATE TABLE t (id NUMBER); INSERT INTO t (id) VALUES (1);");

        exec(engine, "BEGIN TRANSACTION; INSERT INTO t (id) VALUES (2); COMMIT;");
        assertEquals(List.of("1", "2"), selectIds(engine));

        exec(engine, "BEGIN TRANSACTION; INSERT INTO t (id) VALUES (3); DELETE FROM t WHERE id = 1; UPDATE t SET id = 20 WHERE id = 2; ROLLBACK;");
        assertEquals(List.of("1", "2"), selectIds(engine));
    }

    @Test
    void savepointRollback() {
        DatabaseEngine engine = new DatabaseEngine(tempDir);
        exec(engine, "CREATE TABLE t (id NUMBER); INSERT INTO t (id) VALUES (1);");

        exec(engine, "BEGIN TRANSACTION; INSERT INTO t (id) VALUES (2); SAVEPOINT s1; INSERT INTO t (id) VALUES (3); ROLLBACK TO SAVEPOINT s1; COMMIT;");
        assertEquals(List.of("1", "2"), selectIds(engine));
    }
}
