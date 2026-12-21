package com.plsqldb.engine;

import com.plsqldb.ast.AssignItem;
import com.plsqldb.ast.ColumnDefinition;
import com.plsqldb.ast.CreateTableStmt;
import com.plsqldb.ast.DeleteStmt;
import com.plsqldb.ast.DropTableStmt;
import com.plsqldb.ast.Expression;
import com.plsqldb.ast.InsertStmt;
import com.plsqldb.ast.JoinClause;
import com.plsqldb.ast.OrderByItem;
import com.plsqldb.ast.SelectItem;
import com.plsqldb.ast.SelectStmt;
import com.plsqldb.ast.TableRef;
import com.plsqldb.ast.UpdateStmt;
import com.plsqldb.common.DataType;
import com.plsqldb.common.DatabaseException;
import com.plsqldb.common.Value;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DatabaseEngineSqlTest {

    @TempDir
    Path tempDir;

    private static Expression litNumber(long n) {
        return new Expression.LiteralExpr(Value.number(n), com.plsqldb.ast.SourcePos.UNKNOWN);
    }

    private static Expression litString(String s) {
        return new Expression.LiteralExpr(Value.varchar2(s), com.plsqldb.ast.SourcePos.UNKNOWN);
    }

    private static Expression id(String name) {
        return new Expression.IdentifierExpr(name, com.plsqldb.ast.SourcePos.UNKNOWN);
    }

    private static Expression col(String qualifier, String name) {
        return new Expression.QualifiedNameExpr(qualifier, name, com.plsqldb.ast.SourcePos.UNKNOWN);
    }

    private static Expression eq(Expression l, Expression r) {
        return new Expression.BinaryExpr(l, Expression.BinaryOperator.EQ, r, com.plsqldb.ast.SourcePos.UNKNOWN);
    }

    private static Expression and(Expression l, Expression r) {
        return new Expression.BinaryExpr(l, Expression.BinaryOperator.AND, r, com.plsqldb.ast.SourcePos.UNKNOWN);
    }

    private static Expression gt(Expression l, Expression r) {
        return new Expression.BinaryExpr(l, Expression.BinaryOperator.GT, r, com.plsqldb.ast.SourcePos.UNKNOWN);
    }

    @Test
    void createInsertSelectUpdateDeleteAndPersist() {
        DatabaseEngine engine = new DatabaseEngine(tempDir);

        engine.execute(new CreateTableStmt("users", List.of(
                new ColumnDefinition("id", DataType.NUMBER, null, false),
                new ColumnDefinition("name", DataType.VARCHAR2, 50, false),
                new ColumnDefinition("age", DataType.NUMBER, null, true)
        ), com.plsqldb.ast.SourcePos.UNKNOWN));

        engine.execute(new InsertStmt("users", List.of("id", "name", "age"), List.of(litNumber(1), litString("Alice"), litNumber(30)), com.plsqldb.ast.SourcePos.UNKNOWN));
        engine.execute(new InsertStmt("users", List.of("id", "name", "age"), List.of(litNumber(2), litString("Bob"), litNumber(25)), com.plsqldb.ast.SourcePos.UNKNOWN));

        QueryResult selected = engine.execute(new SelectStmt(
                List.of(new SelectItem.AllColumns(com.plsqldb.ast.SourcePos.UNKNOWN)),
                List.of(),
                new TableRef("users", null, com.plsqldb.ast.SourcePos.UNKNOWN),
                List.of(),
                null,
                List.of(new OrderByItem(id("id"), true, com.plsqldb.ast.SourcePos.UNKNOWN)),
                com.plsqldb.ast.SourcePos.UNKNOWN
        ));
        assertEquals(2, selected.rowCount());
        assertEquals("1", selected.rows().get(0).get(0).display());
        assertEquals("Alice", selected.rows().get(0).get(1).display());

        QueryResult updated = engine.execute(new UpdateStmt(
                "users",
                List.of(new AssignItem("age", litNumber(31), com.plsqldb.ast.SourcePos.UNKNOWN)),
                eq(id("id"), litNumber(1)),
                com.plsqldb.ast.SourcePos.UNKNOWN
        ));
        assertEquals(1, updated.updateCount());

        QueryResult afterUpdate = engine.execute(new SelectStmt(
                List.of(new SelectItem.ExpressionItem(id("age"), "age")),
                List.of(),
                new TableRef("users", null, com.plsqldb.ast.SourcePos.UNKNOWN),
                List.of(),
                eq(id("id"), litNumber(1)),
                List.of(),
                com.plsqldb.ast.SourcePos.UNKNOWN
        ));
        assertEquals("31", afterUpdate.rows().get(0).get(0).display());

        QueryResult deleted = engine.execute(new DeleteStmt("users", eq(id("id"), litNumber(2)), com.plsqldb.ast.SourcePos.UNKNOWN));
        assertEquals(1, deleted.updateCount());

        // persistence check: reopen
        DatabaseEngine reopened = new DatabaseEngine(tempDir);
        QueryResult afterReopen = reopened.execute(new SelectStmt(
                List.of(new SelectItem.AllColumns(com.plsqldb.ast.SourcePos.UNKNOWN)),
                List.of(),
                new TableRef("users", null, com.plsqldb.ast.SourcePos.UNKNOWN),
                List.of(),
                null,
                List.of(),
                com.plsqldb.ast.SourcePos.UNKNOWN
        ));
        assertEquals(1, afterReopen.rowCount());
        assertEquals("Alice", afterReopen.rows().get(0).get(1).display());
    }

    @Test
    void innerJoinWhereAndOrderBy() {
        DatabaseEngine engine = new DatabaseEngine(tempDir);
        engine.execute(new CreateTableStmt("customers", List.of(
                new ColumnDefinition("id", DataType.NUMBER, null, false),
                new ColumnDefinition("name", DataType.VARCHAR2, 50, false)
        ), com.plsqldb.ast.SourcePos.UNKNOWN));
        engine.execute(new CreateTableStmt("orders", List.of(
                new ColumnDefinition("id", DataType.NUMBER, null, false),
                new ColumnDefinition("customer_id", DataType.NUMBER, null, false),
                new ColumnDefinition("amount", DataType.NUMBER, null, false)
        ), com.plsqldb.ast.SourcePos.UNKNOWN));

        engine.execute(new InsertStmt("customers", List.of(), List.of(litNumber(1), litString("Alice")), com.plsqldb.ast.SourcePos.UNKNOWN));
        engine.execute(new InsertStmt("customers", List.of(), List.of(litNumber(2), litString("Bob")), com.plsqldb.ast.SourcePos.UNKNOWN));
        engine.execute(new InsertStmt("orders", List.of(), List.of(litNumber(10), litNumber(1), litNumber(100)), com.plsqldb.ast.SourcePos.UNKNOWN));
        engine.execute(new InsertStmt("orders", List.of(), List.of(litNumber(11), litNumber(1), litNumber(200)), com.plsqldb.ast.SourcePos.UNKNOWN));
        engine.execute(new InsertStmt("orders", List.of(), List.of(litNumber(12), litNumber(2), litNumber(50)), com.plsqldb.ast.SourcePos.UNKNOWN));

        QueryResult result = engine.execute(new SelectStmt(
                List.of(
                        new SelectItem.ExpressionItem(col("c", "name"), "customer_name"),
                        new SelectItem.ExpressionItem(col("o", "amount"), "amount")
                ),
                List.of(),
                new TableRef("customers", "c", com.plsqldb.ast.SourcePos.UNKNOWN),
                List.of(new JoinClause(JoinClause.JoinType.INNER,
                        new TableRef("orders", "o", com.plsqldb.ast.SourcePos.UNKNOWN),
                        eq(col("c", "id"), col("o", "customer_id")),
                        com.plsqldb.ast.SourcePos.UNKNOWN)),
                gt(col("o", "amount"), litNumber(75)),
                List.of(new OrderByItem(col("o", "amount"), false, com.plsqldb.ast.SourcePos.UNKNOWN)),
                com.plsqldb.ast.SourcePos.UNKNOWN
        ));

        assertEquals(List.of("CUSTOMER_NAME", "AMOUNT"), result.columns());
        assertEquals(2, result.rowCount());
        assertEquals("Alice", result.rows().get(0).get(0).display());
        assertEquals("200", result.rows().get(0).get(1).display());
        assertEquals("100", result.rows().get(1).get(1).display());
    }

    @Test
    void dropTableAndErrors() {
        DatabaseEngine engine = new DatabaseEngine(tempDir);
        engine.execute(new CreateTableStmt("t", List.of(new ColumnDefinition("id", DataType.NUMBER, null, true)), com.plsqldb.ast.SourcePos.UNKNOWN));
        engine.execute(new DropTableStmt("t", false, com.plsqldb.ast.SourcePos.UNKNOWN));
        assertThrows(DatabaseException.class, () -> engine.execute(new DropTableStmt("t", false, com.plsqldb.ast.SourcePos.UNKNOWN)));
        // if exists should not throw
        engine.execute(new DropTableStmt("t", true, com.plsqldb.ast.SourcePos.UNKNOWN));
    }
}
