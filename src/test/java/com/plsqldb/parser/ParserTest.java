package com.plsqldb.parser;

import com.plsqldb.ast.*;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ParserTest {

    @Test
    void parsesBasicSqlStatements() {
        List<Statement> stmts = Parser.parseScript("""
                CREATE TABLE users (id NUMBER, name VARCHAR2(50) NOT NULL, active BOOLEAN DEFAULT TRUE);
                INSERT INTO users (id, name, active) VALUES (1, 'Alice', TRUE);
                UPDATE users SET name = 'Bob' WHERE id = 1;
                DELETE FROM users WHERE id = 1;
                SELECT id, name FROM users WHERE active = TRUE ORDER BY id DESC;
                DROP TABLE users;
                """);

        assertEquals(6, stmts.size());
        assertInstanceOf(CreateTableStmt.class, stmts.get(0));
        assertInstanceOf(InsertStmt.class, stmts.get(1));
        assertInstanceOf(UpdateStmt.class, stmts.get(2));
        assertInstanceOf(DeleteStmt.class, stmts.get(3));
        assertInstanceOf(SelectStmt.class, stmts.get(4));
        assertInstanceOf(DropTableStmt.class, stmts.get(5));

        SelectStmt select = (SelectStmt) stmts.get(4);
        assertEquals(2, select.selectItems().size());
        assertEquals("USERS", select.from().tableName().toUpperCase());
        assertNotNull(select.whereClause());
        assertEquals(1, select.orderBy().size());
        assertFalse(select.orderBy().get(0).ascending());
    }

    @Test
    void parsesSelectIntoAndJoin() {
        List<Statement> stmts = Parser.parseScript("""
                SELECT c.name, o.amount
                INTO v_name, v_amount
                FROM customers c
                INNER JOIN orders o ON c.id = o.customer_id
                WHERE o.amount > 10;
                """);
        SelectStmt select = (SelectStmt) stmts.get(0);
        assertTrue(select.isSelectInto());
        assertEquals(List.of("v_name", "v_amount"), select.intoVariables());
        assertEquals("c", select.from().alias());
        assertEquals(1, select.joins().size());
        assertEquals("o", select.joins().get(0).table().alias());
    }

    @Test
    void parsesPlsqlBlockWithCursorLoopAndException() {
        String src = """
                DECLARE
                  v_total NUMBER := 0;
                  v_name VARCHAR2(50);
                  CURSOR c IS SELECT name FROM users;
                BEGIN
                  OPEN c;
                  LOOP
                    FETCH c INTO v_name;
                    EXIT WHEN c%NOTFOUND;
                    v_total := v_total + 1;
                  END LOOP;
                  CLOSE c;
                  DBMS_OUTPUT.PUT_LINE(v_total);
                EXCEPTION
                  WHEN NO_DATA_FOUND THEN
                    DBMS_OUTPUT.PUT_LINE('none');
                  WHEN OTHERS THEN
                    NULL;
                END;
                """;
        List<Statement> stmts = Parser.parseScript(src);
        assertEquals(1, stmts.size());
        PlsqlBlock block = assertInstanceOf(PlsqlBlock.class, stmts.get(0));
        assertEquals(3, block.declarations().size());
        assertTrue(block.declarations().get(0) instanceof PlsqlDeclaration.VariableDecl);
        assertTrue(block.declarations().get(2) instanceof PlsqlDeclaration.CursorDecl);

        // body contains OPEN, LOOP, CLOSE, procedure call
        assertInstanceOf(OpenCursorStmt.class, block.statements().get(0));
        assertInstanceOf(LoopStmt.class, block.statements().get(1));
        LoopStmt loop = (LoopStmt) block.statements().get(1);
        assertInstanceOf(FetchCursorStmt.class, loop.body().get(0));
        assertInstanceOf(ExitWhenStmt.class, loop.body().get(1));
        ExitWhenStmt exit = (ExitWhenStmt) loop.body().get(1);
        assertInstanceOf(Expression.CursorAttributeExpr.class, exit.condition());
        assertInstanceOf(AssignmentStmt.class, loop.body().get(2));

        assertEquals(2, block.exceptionHandlers().size());
        assertEquals("NO_DATA_FOUND", block.exceptionHandlers().get(0).exceptionName());
        assertTrue(block.exceptionHandlers().get(1).isOthers());
    }

    @Test
    void parsesProcedureFunctionAndJavaSourceWithSlashTerminators() {
        String src = """
                CREATE OR REPLACE AND COMPILE JAVA SOURCE NAMED "MathUtil" AS
                'public class MathUtil { public static int add(int a, int b) { return a + b; } }'
                /

                CREATE OR REPLACE FUNCTION add_java(a NUMBER, b NUMBER) RETURN NUMBER
                AS LANGUAGE JAVA NAME 'MathUtil.add(int, int) return int';
                /

                CREATE OR REPLACE PROCEDURE hello(p_name IN VARCHAR2)
                IS
                BEGIN
                  DBMS_OUTPUT.PUT_LINE('Hello ' || p_name);
                END;
                /
                """;

        List<Statement> stmts = Parser.parseScript(src);
        assertEquals(3, stmts.size());

        CreateJavaSourceStmt javaSource = assertInstanceOf(CreateJavaSourceStmt.class, stmts.get(0));
        assertEquals("MathUtil", javaSource.sourceName());
        assertTrue(javaSource.sourceText().contains("class MathUtil"));

        CreateFunctionStmt fn = assertInstanceOf(CreateFunctionStmt.class, stmts.get(1));
        assertTrue(fn.orReplace());
        assertEquals("add_java", fn.name().toLowerCase());
        assertEquals(2, fn.parameters().size());
        assertInstanceOf(SubprogramBody.JavaCallSpecBody.class, fn.body());

        CreateProcedureStmt proc = assertInstanceOf(CreateProcedureStmt.class, stmts.get(2));
        assertEquals("hello", proc.name().toLowerCase());
        assertEquals(1, proc.parameters().size());
        assertEquals(ParameterDef.ParameterMode.IN, proc.parameters().get(0).mode());
        SubprogramBody.PlsqlBody body = assertInstanceOf(SubprogramBody.PlsqlBody.class, proc.body());
        assertEquals(1, body.block().statements().size());
    }

    @Test
    void parsesForWhileIfAssignment() {
        String src = """
                DECLARE
                  v_i NUMBER := 0;
                  v_sum NUMBER := 0;
                BEGIN
                  FOR i IN 1..5 LOOP
                    v_sum := v_sum + i;
                  END LOOP;
                  WHILE v_i < 10 LOOP
                    v_i := v_i + 1;
                  END LOOP;
                  IF v_sum > 10 THEN
                    DBMS_OUTPUT.PUT_LINE('big');
                  ELSIF v_sum = 10 THEN
                    DBMS_OUTPUT.PUT_LINE('ten');
                  ELSE
                    DBMS_OUTPUT.PUT_LINE('small');
                  END IF;
                END;
                """;
        PlsqlBlock block = assertInstanceOf(PlsqlBlock.class, Parser.parseScript(src).get(0));
        assertInstanceOf(ForStmt.class, block.statements().get(0));
        assertInstanceOf(WhileStmt.class, block.statements().get(1));
        IfStmt ifStmt = assertInstanceOf(IfStmt.class, block.statements().get(2));
        assertEquals(1, ifStmt.elsifBranches().size());
        assertEquals(1, ifStmt.elseBranch().size());
    }
}
