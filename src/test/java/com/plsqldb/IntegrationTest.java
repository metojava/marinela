package com.plsqldb;

import com.plsqldb.common.DatabaseException;
import com.plsqldb.common.Value;
import com.plsqldb.engine.DatabaseEngine;
import com.plsqldb.engine.QueryResult;
import com.plsqldb.parser.Parser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * End-to-end integration tests for the PLSQLDB engine.
 */
class IntegrationTest {

    @TempDir
    Path tempDir;

    @Test
    void tablesAndBasicSql() {
        DatabaseEngine db = new DatabaseEngine(tempDir);

        run(db, """
                CREATE TABLE departments (
                    id NUMBER,
                    name VARCHAR2(50) NOT NULL
                );
                CREATE TABLE employees (
                    id NUMBER,
                    dept_id NUMBER,
                    name VARCHAR2(50),
                    salary NUMBER
                );
                INSERT INTO departments (id, name) VALUES (10, 'Engineering');
                INSERT INTO departments (id, name) VALUES (20, 'Sales');
                INSERT INTO employees (id, dept_id, name, salary) VALUES (1, 10, 'Alice', 100);
                INSERT INTO employees (id, dept_id, name, salary) VALUES (2, 10, 'Bob', 150);
                INSERT INTO employees (id, dept_id, name, salary) VALUES (3, 20, 'Carol', 120);
                """);

        QueryResult join = runLast(db, """
                SELECT d.name, e.name
                FROM departments d
                INNER JOIN employees e ON d.id = e.dept_id
                WHERE e.salary >= 120
                ORDER BY e.salary DESC;
                """);

        assertEquals(2, join.rowCount());
        assertEquals("Engineering", join.rows().get(0).get(0).display());
        assertEquals("Bob", join.rows().get(0).get(1).display());
        assertEquals("Sales", join.rows().get(1).get(0).display());
        assertEquals("Carol", join.rows().get(1).get(1).display());

        run(db, "UPDATE employees SET salary = 160 WHERE name = 'Bob';");
        run(db, "DELETE FROM employees WHERE name = 'Carol';");

        QueryResult after = runLast(db, "SELECT name, salary FROM employees ORDER BY id;");
        assertEquals(2, after.rowCount());
        assertEquals("160", after.rows().get(1).get(1).display());

        // persistence
        DatabaseEngine reopened = new DatabaseEngine(tempDir);
        QueryResult persistedRows = runLast(reopened, "SELECT name FROM employees ORDER BY id;");
        assertEquals(2, persistedRows.rowCount());
        assertEquals("Alice", persistedRows.rows().get(0).get(0).display());
    }

    @Test
    void plsqlLoopsCursorsAndExceptions() {
        DatabaseEngine db = new DatabaseEngine(tempDir);
        run(db, """
                CREATE TABLE numbers_tbl (n NUMBER);
                INSERT INTO numbers_tbl (n) VALUES (1);
                INSERT INTO numbers_tbl (n) VALUES (2);
                INSERT INTO numbers_tbl (n) VALUES (3);
                """);

        run(db, """
                DECLARE
                  v_n NUMBER;
                  v_sum NUMBER := 0;
                  v_count NUMBER := 0;
                  CURSOR c_nums IS SELECT n FROM numbers_tbl ORDER BY n;
                BEGIN
                  OPEN c_nums;
                  LOOP
                    FETCH c_nums INTO v_n;
                    EXIT WHEN c_nums%NOTFOUND;
                    v_sum := v_sum + v_n;
                    v_count := v_count + 1;
                  END LOOP;
                  CLOSE c_nums;
                  DBMS_OUTPUT.PUT_LINE('SUM=' || v_sum);
                  DBMS_OUTPUT.PUT_LINE('COUNT=' || v_count);

                  FOR i IN 1..3 LOOP
                    DBMS_OUTPUT.PUT_LINE('FOR=' || i);
                  END LOOP;

                  WHILE v_count > 0 LOOP
                    v_count := v_count - 1;
                  END LOOP;
                  DBMS_OUTPUT.PUT_LINE('WHILE_DONE=' || v_count);
                END;
                """);

        assertEquals(List.of("SUM=6", "COUNT=3", "FOR=1", "FOR=2", "FOR=3", "WHILE_DONE=0"),
                db.dbmsOutput().drainLines());

        // NO_DATA_FOUND
        run(db, """
                DECLARE
                  v_n NUMBER;
                BEGIN
                  SELECT n INTO v_n FROM numbers_tbl WHERE n = 9999;
                  DBMS_OUTPUT.PUT_LINE('SHOULD_NOT_HAPPEN');
                EXCEPTION
                  WHEN NO_DATA_FOUND THEN
                    DBMS_OUTPUT.PUT_LINE('NO_DATA_FOUND');
                END;
                """);
        assertEquals(List.of("NO_DATA_FOUND"), db.dbmsOutput().drainLines());

        // TOO_MANY_ROWS
        run(db, """
                CREATE TABLE dup (id NUMBER);
                INSERT INTO dup (id) VALUES (1);
                INSERT INTO dup (id) VALUES (2);
                """);
        run(db, """
                DECLARE
                  v_id NUMBER;
                BEGIN
                  SELECT id INTO v_id FROM dup;
                EXCEPTION
                  WHEN TOO_MANY_ROWS THEN
                    DBMS_OUTPUT.PUT_LINE('TOO_MANY_ROWS');
                END;
                """);
        assertEquals(List.of("TOO_MANY_ROWS"), db.dbmsOutput().drainLines());

        // ZERO_DIVIDE
        run(db, """
                DECLARE
                  v_x NUMBER := 10;
                  v_y NUMBER := 0;
                  v_z NUMBER;
                BEGIN
                  v_z := v_x / v_y;
                EXCEPTION
                  WHEN ZERO_DIVIDE THEN
                    DBMS_OUTPUT.PUT_LINE('ZERO_DIVIDE');
                END;
                """);
        assertEquals(List.of("ZERO_DIVIDE"), db.dbmsOutput().drainLines());
    }

    @Test
    void javaStoredProcedureEndToEnd() {
        DatabaseEngine db = new DatabaseEngine(tempDir);

        // Compile Java source in DB
        run(db, """
                CREATE OR REPLACE AND COMPILE JAVA SOURCE NAMED "MathUtil" AS
                'public class MathUtil {
                    public static int add(int a, int b) { return a + b; }
                    public static int factorial(int n) {
                        int r = 1;
                        for (int i = 2; i <= n; i++) r *= i;
                        return r;
                    }
                    public static String greet(String name) { return "Hello, " + name + "!"; }
                 }'
                /
                """);

        // Register call specs
        run(db, """
                CREATE OR REPLACE FUNCTION java_add(a NUMBER, b NUMBER) RETURN NUMBER
                AS LANGUAGE JAVA NAME 'MathUtil.add(int, int) return int';
                /
                """);
        run(db, """
                CREATE OR REPLACE FUNCTION java_factorial(n NUMBER) RETURN NUMBER
                AS LANGUAGE JAVA NAME 'MathUtil.factorial(int) return int';
                /
                """);
        run(db, """
                CREATE OR REPLACE FUNCTION java_greet(name VARCHAR2) RETURN VARCHAR2
                AS LANGUAGE JAVA NAME 'MathUtil.greet(java.lang.String) return java.lang.String';
                /
                """);

        // Call from PL/SQL
        run(db, """
                DECLARE
                  v_sum NUMBER;
                  v_fact NUMBER;
                  v_msg VARCHAR2(100);
                BEGIN
                  v_sum := java_add(20, 22);
                  v_fact := java_factorial(5);
                  v_msg := java_greet('PLSQLDB');
                  DBMS_OUTPUT.PUT_LINE(v_msg);
                  DBMS_OUTPUT.PUT_LINE('SUM=' || v_sum);
                  DBMS_OUTPUT.PUT_LINE('FACT=' || v_fact);
                END;
                """);

        assertEquals(List.of("Hello, PLSQLDB!", "SUM=42", "FACT=120"), db.dbmsOutput().drainLines());

        // Call Java-backed function from SQL
        run(db, "CREATE TABLE calc_results (label VARCHAR2(20), value NUMBER);");
        run(db, "INSERT INTO calc_results (label, value) VALUES ('add', java_add(2, 3));");
        run(db, "INSERT INTO calc_results (label, value) VALUES ('fact', java_factorial(6));");

        QueryResult rows = runLast(db, "SELECT label, value FROM calc_results ORDER BY label;");
        assertEquals(2, rows.rowCount());
        assertEquals("add", rows.rows().get(0).get(0).display());
        assertEquals("5", rows.rows().get(0).get(1).display());
        assertEquals("fact", rows.rows().get(1).get(0).display());
        assertEquals("720", rows.rows().get(1).get(1).display());
    }

    @Test
    void storedProcedureOutParamsAndControlFlow() {
        DatabaseEngine db = new DatabaseEngine(tempDir);

        run(db, """
                CREATE OR REPLACE PROCEDURE make_greeting(p_name IN VARCHAR2, p_out OUT VARCHAR2)
                IS
                BEGIN
                  p_out := 'Hello ' || p_name;
                END;
                /
                """);

        run(db, """
                DECLARE
                  v_msg VARCHAR2(100);
                  v_i NUMBER := 0;
                BEGIN
                  make_greeting('World', v_msg);
                  DBMS_OUTPUT.PUT_LINE(v_msg);
                  WHILE v_i < 2 LOOP
                    v_i := v_i + 1;
                  END LOOP;
                  IF v_i = 2 THEN
                    DBMS_OUTPUT.PUT_LINE('OK');
                  ELSE
                    DBMS_OUTPUT.PUT_LINE('BAD');
                  END IF;
                END;
                """);

        assertEquals(List.of("Hello World", "OK"), db.dbmsOutput().drainLines());
    }

    private static void run(DatabaseEngine db, String script) {
        for (var stmt : Parser.parseScript(script)) {
            db.execute(stmt);
        }
    }

    private static QueryResult runLast(DatabaseEngine db, String script) {
        QueryResult last = null;
        for (var stmt : Parser.parseScript(script)) {
            last = db.execute(stmt);
        }
        return last;
    }
}
