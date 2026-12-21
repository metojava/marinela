package com.plsqldb.engine;

import com.plsqldb.common.DatabaseException;
import com.plsqldb.parser.Parser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PlsqlEngineTest {

    @TempDir
    Path tempDir;

    @Test
    void executesPlsqlBlockWithLoopCursorExceptionAndDbmsOutput() {
        DatabaseEngine db = new DatabaseEngine(tempDir);
        executeScript(db, """
                CREATE TABLE employees (id NUMBER, name VARCHAR2(50), salary NUMBER);
                INSERT INTO employees (id, name, salary) VALUES (1, 'Alice', 100);
                INSERT INTO employees (id, name, salary) VALUES (2, 'Bob', 200);
                """);

        executeScript(db, """
                DECLARE
                  v_total NUMBER := 0;
                  v_name VARCHAR2(50);
                  v_salary NUMBER;
                  CURSOR c IS SELECT name, salary FROM employees ORDER BY id;
                BEGIN
                  OPEN c;
                  LOOP
                    FETCH c INTO v_name, v_salary;
                    EXIT WHEN c%NOTFOUND;
                    v_total := v_total + v_salary;
                    DBMS_OUTPUT.PUT_LINE(v_name || ':' || v_salary);
                  END LOOP;
                  CLOSE c;
                  DBMS_OUTPUT.PUT_LINE('TOTAL=' || v_total);
                END;
                """);

        List<String> lines = db.dbmsOutput().getLines();
        assertEquals(List.of("Alice:100", "Bob:200", "TOTAL=300"), lines);
    }

    @Test
    void selectIntoNoDataFoundAndTooManyRows() {
        DatabaseEngine db = new DatabaseEngine(tempDir);
        executeScript(db, """
                CREATE TABLE t (id NUMBER, name VARCHAR2(20));
                INSERT INTO t (id, name) VALUES (1, 'A');
                INSERT INTO t (id, name) VALUES (2, 'B');
                """);

        // TOO_MANY_ROWS
        DatabaseException tooMany = assertThrows(DatabaseException.class, () -> executeScript(db, """
                DECLARE
                  v_name VARCHAR2(20);
                BEGIN
                  SELECT name INTO v_name FROM t;
                END;
                """));
        assertEquals("ORA-01422", tooMany.getCode());

        // NO_DATA_FOUND caught
        executeScript(db, """
                DECLARE
                  v_name VARCHAR2(20);
                BEGIN
                  SELECT name INTO v_name FROM t WHERE id = 999;
                EXCEPTION
                  WHEN NO_DATA_FOUND THEN
                    DBMS_OUTPUT.PUT_LINE('missing');
                END;
                """);
        assertEquals(List.of("missing"), db.dbmsOutput().getLines());
    }

    @Test
    void javaStoredProcedureAndFunctionCallSpec() {
        DatabaseEngine db = new DatabaseEngine(tempDir);

        executeScript(db, """
                CREATE OR REPLACE AND COMPILE JAVA SOURCE NAMED "MathUtil" AS
                'public class MathUtil {
                    public static int add(int a, int b) { return a + b; }
                    public static String hello(String name) { return "Hello " + name; }
                 }'
                /
                """);

        executeScript(db, """
                CREATE OR REPLACE FUNCTION add_java(a NUMBER, b NUMBER) RETURN NUMBER
                AS LANGUAGE JAVA NAME 'MathUtil.add(int, int) return int';
                /
                """);

        executeScript(db, """
                CREATE OR REPLACE FUNCTION hello_java(p_name VARCHAR2) RETURN VARCHAR2
                AS LANGUAGE JAVA NAME 'MathUtil.hello(java.lang.String) return java.lang.String';
                /
                """);

        executeScript(db, """
                DECLARE
                  v_sum NUMBER;
                  v_msg VARCHAR2(100);
                BEGIN
                  v_sum := add_java(10, 32);
                  v_msg := hello_java('Marinela');
                  DBMS_OUTPUT.PUT_LINE(v_msg || ' sum=' || v_sum);
                END;
                """);

        assertEquals(List.of("Hello Marinela sum=42"), db.dbmsOutput().getLines());

        // also callable from SQL
        executeScript(db, "CREATE TABLE results (id NUMBER, val NUMBER);");
        executeScript(db, "INSERT INTO results (id, val) VALUES (1, add_java(2, 3));");
        var qr = db.execute(Parser.parseScript("SELECT val FROM results WHERE id = 1;").get(0));
        assertEquals("5", qr.rows().get(0).get(0).display());
    }

    @Test
    void procedureOutParamAndIfWhileFor() {
        DatabaseEngine db = new DatabaseEngine(tempDir);

        executeScript(db, """
                CREATE OR REPLACE PROCEDURE classify(p_n IN NUMBER, p_label OUT VARCHAR2)
                IS
                BEGIN
                  IF p_n > 10 THEN
                    p_label := 'BIG';
                  ELSIF p_n = 10 THEN
                    p_label := 'TEN';
                  ELSE
                    p_label := 'SMALL';
                  END IF;
                END;
                /
                """);

        executeScript(db, """
                DECLARE
                  v_label VARCHAR2(20);
                  v_i NUMBER := 0;
                  v_sum NUMBER := 0;
                BEGIN
                  classify(12, v_label);
                  DBMS_OUTPUT.PUT_LINE(v_label);
                  WHILE v_i < 3 LOOP
                    v_i := v_i + 1;
                  END LOOP;
                  FOR i IN 1..3 LOOP
                    v_sum := v_sum + i;
                  END LOOP;
                  DBMS_OUTPUT.PUT_LINE('i=' || v_i || ' sum=' || v_sum);
                END;
                """);

        assertEquals(List.of("BIG", "i=3 sum=6"), db.dbmsOutput().getLines());
    }

    private static void executeScript(DatabaseEngine db, String script) {
        for (var stmt : Parser.parseScript(script)) {
            db.execute(stmt);
        }
    }
}
