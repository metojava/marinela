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
import com.plsqldb.ast.SqlStatement;
import com.plsqldb.ast.Statement;
import com.plsqldb.ast.TableRef;
import com.plsqldb.ast.TransactionStmt;
import com.plsqldb.ast.UpdateStmt;
import com.plsqldb.common.DatabaseException;
import com.plsqldb.common.Value;
import com.plsqldb.jvm.CatalogClassLoader;
import com.plsqldb.jvm.JavaCallSpecInvoker;
import com.plsqldb.jvm.JavaSourceCompiler;
import com.plsqldb.storage.Catalog;
import com.plsqldb.storage.ColumnMeta;
import com.plsqldb.storage.Row;
import com.plsqldb.storage.StorageManager;
import com.plsqldb.storage.Table;
import com.plsqldb.storage.TableSchema;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;

public final class DatabaseEngine {
    private final StorageManager storageManager;
    private final Catalog catalog;
    private final ExpressionEvaluator evaluator = new ExpressionEvaluator();
    private final DbmsOutput dbmsOutput = new DbmsOutput();
    private final JavaSourceCompiler javaSourceCompiler = new JavaSourceCompiler();
    private final JavaCallSpecInvoker javaCallSpecInvoker = new JavaCallSpecInvoker();
    private final PlsqlEngine plsqlEngine = new PlsqlEngine(this);
    private final TableLockManager lockManager = new TableLockManager();
    private final ReentrantLock persistLock = new ReentrantLock(true);
    private final TransactionManager transactions = new TransactionManager();
    private final ThreadLocal<HeldLocks> heldLocks = new ThreadLocal<>();

    public DatabaseEngine(Path dataDir) {
        this.storageManager = new StorageManager(dataDir);
        this.catalog = this.storageManager.loadCatalog();
    }

    public DatabaseEngine() {
        this(Path.of(".plsqldb-data"));
    }

    public Catalog catalog() {
        return catalog;
    }

    public StorageManager storageManager() {
        return storageManager;
    }

    public ExpressionEvaluator evaluator() {
        return evaluator;
    }

    public void persist() {
        // Do not write uncommitted changes to disk; commit() persists after clearing
        // the active-transaction flag.
        if (transactions.isActive()) {
            return;
        }
        // Persistence is serialized (one catalog file) but runs after the statement-level
        // locks are acquired, so it does not take the global catalog lock again here.
        persistLock.lock();
        try {
            storageManager.saveCatalog(catalog);
        } finally {
            persistLock.unlock();
        }
    }

    public QueryResult execute(Statement statement) {
        Objects.requireNonNull(statement, "statement");
        if (statement instanceof TransactionStmt tx) {
            return executeTransaction(tx);
        }

        // If a transaction is active, keep locks until COMMIT/ROLLBACK.
        if (transactions.isActive()) {
            if (isTransactionUnsupported(statement)) {
                throw DatabaseException.internal("DDL, stored programs, and PL/SQL blocks are not allowed inside a transaction");
            }
            HeldLocks held = heldLocks.get();
            if (held == null) {
                held = new HeldLocks();
                heldLocks.set(held);
            }
            List<String> names = statement instanceof SqlStatement sql ? tablesTouchedBy(sql) : List.of();
            Set<String> normalized = normalize(names);
            if (!held.hasTables(normalized)) {
                AutoCloseable scope = lockManager.lockTables(names);
                held.add(scope, normalized, false);
            }
            return executeInternal(statement);
        }

        // DDL/catalog-wide operations use the global write lock.
        if (isGlobalOperation(statement)) {
            try (AutoCloseable ignored = lockManager.lockGlobal()) {
                return executeInternal(statement);
            } catch (DatabaseException e) {
                throw e;
            } catch (Exception e) {
                throw DatabaseException.internal("Execution failed", e);
            }
        }
        if (statement instanceof SqlStatement sql) {
            try (AutoCloseable ignored = lockManager.lockTables(tablesTouchedBy(sql))) {
                return executeInternal(statement);
            } catch (DatabaseException e) {
                throw e;
            } catch (Exception e) {
                throw DatabaseException.internal("Execution failed", e);
            }
        }
        return executeInternal(statement);
    }

    private boolean isTransactionUnsupported(Statement statement) {
        return statement instanceof com.plsqldb.ast.CreateProcedureStmt
                || statement instanceof com.plsqldb.ast.CreateFunctionStmt
                || statement instanceof com.plsqldb.ast.CreateJavaSourceStmt
                || statement instanceof CreateTableStmt
                || statement instanceof DropTableStmt
                || statement instanceof com.plsqldb.ast.PlsqlBlock;
    }

    private boolean isGlobalOperation(Statement statement) {
        return statement instanceof com.plsqldb.ast.CreateProcedureStmt
                || statement instanceof com.plsqldb.ast.CreateFunctionStmt
                || statement instanceof com.plsqldb.ast.CreateJavaSourceStmt
                || statement instanceof CreateTableStmt
                || statement instanceof DropTableStmt
                || statement instanceof com.plsqldb.ast.PlsqlBlock;
    }

    private Set<String> normalize(List<String> names) {
        Set<String> out = new java.util.LinkedHashSet<>();
        for (String n : names) {
            if (n != null && !n.isBlank()) out.add(n.toUpperCase(Locale.ROOT));
        }
        return out;
    }

    private QueryResult executeTransaction(TransactionStmt tx) {
        HeldLocks held = heldLocks.get();
        switch (tx.kind()) {
            case BEGIN -> {
                transactions.begin();
                heldLocks.set(new HeldLocks());
                return QueryResult.message("Transaction started");
            }
            case SAVEPOINT -> {
                transactions.savepoint(tx.savepointName());
                return QueryResult.message("Savepoint " + tx.savepointName() + " created");
            }
            case ROLLBACK_TO -> {
                transactions.rollbackTo(tx.savepointName());
                return QueryResult.message("Rolled back to savepoint " + tx.savepointName());
            }
            case COMMIT -> {
                try {
                    transactions.commit();
                    persist();
                    return QueryResult.message("Transaction committed");
                } finally {
                    releaseHeldLocks();
                }
            }
            case ROLLBACK -> {
                try {
                    transactions.rollback();
                    return QueryResult.message("Transaction rolled back");
                } finally {
                    releaseHeldLocks();
                }
            }
            default -> throw DatabaseException.notSupported("Unsupported transaction operation");
        }
    }

    private void releaseHeldLocks() {
        HeldLocks held = heldLocks.get();
        if (held != null) {
            held.close();
            heldLocks.remove();
        }
    }

    /** Call from a client/session boundary to discard an uncommitted transaction. */
    public void rollbackActiveTransaction() {
        if (transactions.isActive()) {
            transactions.rollbackIfActive();
            releaseHeldLocks();
        }
    }

    private QueryResult executeInternal(Statement statement) {
        if (statement instanceof SqlStatement sql) {
            return executeSql(sql);
        }
        if (statement instanceof com.plsqldb.ast.PlsqlBlock block) {
            return plsqlEngine.executeAnonymousBlock(block);
        }
        if (statement instanceof com.plsqldb.ast.CreateProcedureStmt proc) {
            catalog.putProcedure(proc);
            persist();
            return QueryResult.message("Procedure " + proc.name().toUpperCase(Locale.ROOT) + " created");
        }
        if (statement instanceof com.plsqldb.ast.CreateFunctionStmt fn) {
            catalog.putFunction(fn);
            persist();
            return QueryResult.message("Function " + fn.name().toUpperCase(Locale.ROOT) + " created");
        }
        if (statement instanceof com.plsqldb.ast.CreateJavaSourceStmt js) {
            return executeCreateJavaSource(js);
        }
        throw DatabaseException.notSupported("Statement execution not implemented for: " + statement.getClass().getSimpleName());
    }

    private List<String> tablesTouchedBy(SqlStatement statement) {
        List<String> names = new ArrayList<>();
        if (statement instanceof InsertStmt s) {
            addName(names, s.tableName());
        } else if (statement instanceof UpdateStmt s) {
            addName(names, s.tableName());
        } else if (statement instanceof DeleteStmt s) {
            addName(names, s.tableName());
        } else if (statement instanceof SelectStmt s) {
            if (s.from() != null) {
                addName(names, s.from().tableName());
            }
            for (JoinClause j : s.joins()) {
                addName(names, j.table().tableName());
            }
        }
        return names;
    }

    private void addName(List<String> names, String name) {
        if (name != null && !name.isBlank() && !names.contains(name.toUpperCase(Locale.ROOT))) {
            names.add(name.toUpperCase(Locale.ROOT));
        }
    }

    public DbmsOutput dbmsOutput() {
        return dbmsOutput;
    }

    public TransactionManager transactionManager() {
        return transactions;
    }

    public PlsqlEngine plsqlEngine() {
        return plsqlEngine;
    }

    public JavaCallSpecInvoker javaCallSpecInvoker() {
        return javaCallSpecInvoker;
    }

    public CatalogClassLoader newCatalogClassLoader() {
        CatalogClassLoader loader = new CatalogClassLoader(DatabaseEngine.class.getClassLoader());
        loader.addClasses(catalog.javaClassBytes());
        return loader;
    }

    public QueryResult executeSql(SqlStatement statement) {
        if (statement instanceof CreateTableStmt create) {
            return executeCreateTable(create);
        }
        if (statement instanceof DropTableStmt drop) {
            return executeDropTable(drop);
        }
        if (statement instanceof InsertStmt insert) {
            return executeInsert(insert);
        }
        if (statement instanceof UpdateStmt update) {
            return executeUpdate(update);
        }
        if (statement instanceof DeleteStmt delete) {
            return executeDelete(delete);
        }
        if (statement instanceof SelectStmt select) {
            return executeSelect(select);
        }
        throw DatabaseException.notSupported("Unsupported SQL statement: " + statement.getClass().getSimpleName());
    }

    private QueryResult executeCreateTable(CreateTableStmt stmt) {
        TableSchema schema = TableSchema.fromAst(stmt.tableName(), stmt.columns());
        Table table = new Table(schema);
        catalog.createTable(table, false);
        persist();
        return QueryResult.message("Table " + schema.tableName() + " created");
    }

    private QueryResult executeDropTable(DropTableStmt stmt) {
        catalog.dropTable(stmt.tableName(), stmt.ifExists());
        persist();
        return QueryResult.message("Table " + stmt.tableName().toUpperCase(Locale.ROOT) + " dropped");
    }

    private QueryResult executeInsert(InsertStmt stmt) {
        Table table = catalog.getTable(stmt.tableName());
        TableSchema schema = table.schema();

        List<String> targetColumns;
        if (stmt.columns() == null || stmt.columns().isEmpty()) {
            targetColumns = schema.columnNames();
        } else {
            targetColumns = new ArrayList<>();
            for (String c : stmt.columns()) {
                // validate exists
                schema.getColumn(c);
                targetColumns.add(c.toUpperCase(Locale.ROOT));
            }
        }

        if (targetColumns.size() != stmt.values().size()) {
            throw DatabaseException.syntax("INSERT column count does not match value count", stmt.pos().line(), stmt.pos().column());
        }

        Row row = new Row(schema.columnCount());
        // defaults first
        for (int i = 0; i < schema.columnCount(); i++) {
            ColumnMeta col = schema.column(i);
            if (col.defaultValue() != null) {
                row.set(i, evaluator.evaluate(col.defaultValue(), emptyContext()));
            } else {
                row.set(i, Value.nullValue());
            }
        }

        for (int i = 0; i < targetColumns.size(); i++) {
            String colName = targetColumns.get(i);
            int idx = schema.indexOf(colName);
            Value value = evaluator.evaluate(stmt.values().get(i), emptyContext());
            row.set(idx, coerceToColumn(schema.column(idx), value, stmt.pos().line(), stmt.pos().column()));
        }

        // enforce not nulls for unspecified columns with no default
        for (int i = 0; i < schema.columnCount(); i++) {
            ColumnMeta col = schema.column(i);
            Value v = row.get(i);
            if ((v == null || v.isNull()) && !col.nullable() && col.defaultValue() == null && !containsIgnoreCase(targetColumns, col.name())) {
                // leave as null; validateRow will throw
            }
        }

        table.insert(row);
        transactions.recordInsert(table, row);
        persist();
        return QueryResult.updateCount(1, "1 row inserted");
    }

    private QueryResult executeUpdate(UpdateStmt stmt) {
        Table table = catalog.getTable(stmt.tableName());
        TableSchema schema = table.schema();
        int count = 0;

        for (Row row : table.rows()) {
            RowEvalContext ctx = new RowEvalContext();
            ctx.setFunctionHandler(this::callBuiltinFunction);
            ctx.addTable(schema.tableName(), schema, row);
            if (matchesWhere(stmt.whereClause(), ctx)) {
                Row updated = Row.copyOf(row);
                for (AssignItem item : stmt.assignments()) {
                    int idx = schema.indexOf(item.target());
                    Value value = evaluator.evaluate(item.value(), ctx);
                    updated.set(idx, coerceToColumn(schema.column(idx), value, item.pos().line(), item.pos().column()));
                }
                transactions.recordUpdate(table, row, updated);
                table.replaceRow(row, updated);
                count++;
            }
        }

        if (count > 0) {
            persist();
        }
        return QueryResult.updateCount(count, count + (count == 1 ? " row updated" : " rows updated"));
    }

    private QueryResult executeDelete(DeleteStmt stmt) {
        Table table = catalog.getTable(stmt.tableName());
        TableSchema schema = table.schema();
        List<Row> toDelete = new ArrayList<>();
        for (Row row : table.rows()) {
            RowEvalContext ctx = new RowEvalContext();
            ctx.setFunctionHandler(this::callBuiltinFunction);
            ctx.addTable(schema.tableName(), schema, row);
            if (matchesWhere(stmt.whereClause(), ctx)) {
                toDelete.add(row);
            }
        }
        for (Row row : toDelete) {
            transactions.recordDelete(table, row);
        }
        int count = table.deleteRows(toDelete);
        if (count > 0) {
            persist();
        }
        return QueryResult.updateCount(count, count + (count == 1 ? " row deleted" : " rows deleted"));
    }

    private QueryResult executeCreateJavaSource(com.plsqldb.ast.CreateJavaSourceStmt stmt) {
        Map<String, byte[]> compiled = javaSourceCompiler.compile(stmt.sourceName(), stmt.sourceText());
        catalog.putJavaSource(stmt.sourceName(), stmt.sourceText());
        for (Map.Entry<String, byte[]> e : compiled.entrySet()) {
            catalog.putJavaClassBytes(e.getKey(), e.getValue());
        }
        persist();
        return QueryResult.message("Java source " + stmt.sourceName() + " compiled (" + compiled.size() + " class(es))");
    }

    private QueryResult executeSelect(SelectStmt stmt) {
        if (stmt.isSelectInto()) {
            throw DatabaseException.notSupported("SELECT ... INTO is only supported inside a PL/SQL execution context");
        }
        return runSelect(stmt);
    }

    public QueryResult runSelect(SelectStmt stmt) {
        List<String> columnNames = new ArrayList<>();
        List<List<Value>> resultRows = new ArrayList<>();

        List<RowEvalContext> contexts = buildFromContexts(stmt);
        // filter
        List<RowEvalContext> filtered = new ArrayList<>();
        for (RowEvalContext ctx : contexts) {
            if (matchesWhere(stmt.whereClause(), ctx)) {
                filtered.add(ctx);
            }
        }

        // order
        List<RowEvalContext> ordered = new ArrayList<>(filtered);
        if (stmt.orderBy() != null && !stmt.orderBy().isEmpty()) {
            ordered.sort(buildOrderComparator(stmt.orderBy()));
        }

        boolean columnsInitialized = false;
        for (RowEvalContext ctx : ordered) {
            List<String> names = new ArrayList<>();
            List<Value> values = new ArrayList<>();
            projectRow(stmt.selectItems(), ctx, names, values);
            if (!columnsInitialized) {
                columnNames.addAll(names);
                columnsInitialized = true;
            } else {
                if (names.size() != columnNames.size()) {
                    if (names.size() > columnNames.size()) {
                        for (int i = columnNames.size(); i < names.size(); i++) {
                            columnNames.add(names.get(i));
                        }
                    }
                }
            }
            resultRows.add(values);
        }

        if (!columnsInitialized) {
            columnNames.addAll(deriveProjectionNames(stmt));
        }

        return QueryResult.query(columnNames, resultRows);
    }

    private List<RowEvalContext> buildFromContexts(SelectStmt stmt) {
        List<RowEvalContext> contexts = new ArrayList<>();
        if (stmt.from() == null) {
            RowEvalContext ctx = new RowEvalContext();
            ctx.setFunctionHandler(this::callBuiltinFunction);
            contexts.add(ctx);
            return contexts;
        }

        TableRef from = stmt.from();
        Table fromTable = catalog.getTable(from.tableName());
        for (Row row : fromTable.rows()) {
            RowEvalContext ctx = new RowEvalContext();
            ctx.setFunctionHandler(this::callBuiltinFunction);
            ctx.addTable(from.effectiveName(), fromTable.schema(), row);
            if (stmt.joins() == null || stmt.joins().isEmpty()) {
                contexts.add(ctx);
            } else {
                contexts.addAll(expandJoins(ctx, stmt.joins(), 0));
            }
        }

        // If FROM table is empty, no rows.
        return contexts;
    }

    private List<RowEvalContext> expandJoins(RowEvalContext base, List<JoinClause> joins, int joinIndex) {
        if (joinIndex >= joins.size()) {
            return List.of(base);
        }
        JoinClause join = joins.get(joinIndex);
        if (join.type() != JoinClause.JoinType.INNER) {
            throw DatabaseException.notSupported("Only INNER JOIN is supported");
        }
        Table joinTable = catalog.getTable(join.table().tableName());
        List<RowEvalContext> result = new ArrayList<>();
        for (Row row : joinTable.rows()) {
            RowEvalContext ctx = base.copy();
            ctx.addTable(join.table().effectiveName(), joinTable.schema(), row);
            if (matchesWhere(join.onCondition(), ctx)) {
                result.addAll(expandJoins(ctx, joins, joinIndex + 1));
            }
        }
        return result;
    }

    private void projectRow(List<SelectItem> items, RowEvalContext ctx, List<String> names, List<Value> values) {
        for (SelectItem item : items) {
            if (item instanceof SelectItem.AllColumns all) {
                for (RowEvalContext.ColumnRef ref : ctx.allColumns()) {
                    names.add(ref.columnName());
                    values.add(ref.value());
                }
            } else if (item instanceof SelectItem.QualifiedAllColumns q) {
                for (RowEvalContext.ColumnRef ref : ctx.columnsForQualifier(q.qualifier())) {
                    names.add(ref.columnName());
                    values.add(ref.value());
                }
            } else if (item instanceof SelectItem.ExpressionItem exprItem) {
                Value v = evaluator.evaluate(exprItem.expression(), ctx);
                String name = exprItem.alias();
                if (name == null || name.isBlank()) {
                    name = deriveExpressionName(exprItem.expression());
                }
                names.add(name.toUpperCase(Locale.ROOT));
                values.add(v);
            } else {
                throw DatabaseException.notSupported("Unsupported select item: " + item.getClass().getSimpleName());
            }
        }
    }

    private List<String> deriveProjectionNames(SelectStmt stmt) {
        List<String> names = new ArrayList<>();
        RowEvalContext ctx = new RowEvalContext();
        ctx.setFunctionHandler(this::callBuiltinFunction);
        if (stmt.from() != null) {
            Table fromTable = catalog.getTable(stmt.from().tableName());
            ctx.addTable(stmt.from().effectiveName(), fromTable.schema(), new Row(fromTable.schema().columnCount()));
            if (stmt.joins() != null) {
                for (JoinClause join : stmt.joins()) {
                    Table jt = catalog.getTable(join.table().tableName());
                    ctx.addTable(join.table().effectiveName(), jt.schema(), new Row(jt.schema().columnCount()));
                }
            }
        }
        for (SelectItem item : stmt.selectItems()) {
            if (item instanceof SelectItem.AllColumns) {
                for (RowEvalContext.ColumnRef ref : ctx.allColumns()) {
                    names.add(ref.columnName());
                }
            } else if (item instanceof SelectItem.QualifiedAllColumns q) {
                for (RowEvalContext.ColumnRef ref : ctx.columnsForQualifier(q.qualifier())) {
                    names.add(ref.columnName());
                }
            } else if (item instanceof SelectItem.ExpressionItem exprItem) {
                String name = exprItem.alias();
                if (name == null || name.isBlank()) {
                    name = deriveExpressionName(exprItem.expression());
                }
                names.add(name.toUpperCase(Locale.ROOT));
            }
        }
        return names;
    }

    private Comparator<RowEvalContext> buildOrderComparator(List<OrderByItem> orderBy) {
        return (a, b) -> {
            for (OrderByItem item : orderBy) {
                Value va = evaluator.evaluate(item.expression(), a);
                Value vb = evaluator.evaluate(item.expression(), b);
                int cmp = compareForOrder(va, vb);
                if (cmp != 0) {
                    return item.ascending() ? cmp : -cmp;
                }
            }
            return 0;
        };
    }

    private int compareForOrder(Value a, Value b) {
        if (a.isNull() && b.isNull()) return 0;
        if (a.isNull()) return 1; // NULLS LAST default
        if (b.isNull()) return -1;
        if (a.getClass() != b.getClass()) {
            throw DatabaseException.typeMismatch("Cannot ORDER BY values of different types: " + a.typeName() + " and " + b.typeName());
        }
        return Value.compare(a, b);
    }

    private boolean matchesWhere(Expression whereClause, EvalContext ctx) {
        if (whereClause == null) {
            return true;
        }
        Value v = evaluator.evaluate(whereClause, ctx);
        if (v.isNull()) {
            return false;
        }
        if (v instanceof Value.BooleanValue b) {
            return b.value();
        }
        throw DatabaseException.typeMismatch("WHERE clause must evaluate to BOOLEAN but got " + v.typeName());
    }

    private Value coerceToColumn(ColumnMeta col, Value value, int line, int column) {
        if (value == null || value.isNull()) {
            return Value.nullValue();
        }
        if (value.type() == col.type()) {
            if (col.type() == com.plsqldb.common.DataType.VARCHAR2 && col.length() != null) {
                // validation happens in table, but keep message source-friendly here too
                return value;
            }
            return value;
        }
        // basic coercions
        try {
            if (col.type() == com.plsqldb.common.DataType.NUMBER && value instanceof Value.Varchar2Value s) {
                return Value.number(s.value());
            }
            if (col.type() == com.plsqldb.common.DataType.VARCHAR2 && value instanceof Value.NumberValue n) {
                return Value.varchar2(n.value().toPlainString());
            }
            if (col.type() == com.plsqldb.common.DataType.VARCHAR2 && value instanceof Value.DateValue d) {
                return Value.varchar2(d.display());
            }
            if (col.type() == com.plsqldb.common.DataType.DATE && value instanceof Value.Varchar2Value s) {
                return Value.dateFromString(s.value());
            }
            if (col.type() == com.plsqldb.common.DataType.BOOLEAN && value instanceof Value.Varchar2Value s) {
                String t = s.value().trim().toUpperCase(Locale.ROOT);
                if (t.equals("TRUE") || t.equals("1")) return Value.bool(true);
                if (t.equals("FALSE") || t.equals("0")) return Value.bool(false);
            }
        } catch (DatabaseException e) {
            if (line > 0 && column > 0) {
                throw new DatabaseException(e.getCode(), e.getMessage(), line, column);
            }
            throw e;
        }
        throw DatabaseException.typeMismatch("Cannot convert " + value.typeName() + " to " + col.type() + " for column " + col.name());
    }

    private EvalContext emptyContext() {
        return new EvalContext() {
            @Override
            public Value resolveIdentifier(String name) {
                throw DatabaseException.columnNotFound(name);
            }

            @Override
            public Value resolveQualified(String qualifier, String name) {
                throw DatabaseException.columnNotFound(qualifier + "." + name);
            }

            @Override
            public Value callFunction(String qualifiedName, List<Value> args) {
                return callBuiltinFunction(qualifiedName, args);
            }
        };
    }

    public Value callBuiltinFunction(String qualifiedName, List<Value> args) {
        String name = qualifiedName.toUpperCase(Locale.ROOT);
        return switch (name) {
            case "UPPER" -> {
                requireArgCount(name, args, 1);
                if (args.get(0).isNull()) yield Value.nullValue();
                yield Value.varchar2(args.get(0).asString().toUpperCase(Locale.ROOT));
            }
            case "LOWER" -> {
                requireArgCount(name, args, 1);
                if (args.get(0).isNull()) yield Value.nullValue();
                yield Value.varchar2(args.get(0).asString().toLowerCase(Locale.ROOT));
            }
            case "LENGTH" -> {
                requireArgCount(name, args, 1);
                if (args.get(0).isNull()) yield Value.nullValue();
                yield Value.number(args.get(0).asString().length());
            }
            case "NVL" -> {
                requireArgCount(name, args, 2);
                yield args.get(0).isNull() ? args.get(1) : args.get(0);
            }
            case "TO_CHAR" -> {
                if (args.isEmpty() || args.size() > 2) {
                    throw DatabaseException.syntax("TO_CHAR expects 1 or 2 arguments");
                }
                if (args.get(0).isNull()) yield Value.nullValue();
                yield Value.varchar2(args.get(0).display());
            }
            case "TO_NUMBER" -> {
                requireArgCount(name, args, 1);
                if (args.get(0).isNull()) yield Value.nullValue();
                if (args.get(0) instanceof Value.NumberValue n) yield n;
                yield Value.number(args.get(0).asString());
            }
            case "SYSDATE" -> {
                requireArgCount(name, args, 0);
                yield Value.date(java.time.LocalDateTime.now().withNano(0));
            }
            default -> {
                // Stored function?
                String simple = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1) : name;
                if (catalog.hasFunction(simple)) {
                    yield plsqlEngine.invokeFunction(simple, args);
                }
                throw DatabaseException.notSupported("Unknown function: " + qualifiedName);
            }
        };
    }

    private static void requireArgCount(String name, List<Value> args, int expected) {
        if (args.size() != expected) {
            throw DatabaseException.syntax(name + " expects " + expected + " argument(s) but got " + args.size());
        }
    }

    private static boolean containsIgnoreCase(List<String> items, String value) {
        for (String item : items) {
            if (item.equalsIgnoreCase(value)) {
                return true;
            }
        }
        return false;
    }

    private static String deriveExpressionName(Expression expr) {
        if (expr instanceof Expression.IdentifierExpr id) {
            return id.name();
        }
        if (expr instanceof Expression.QualifiedNameExpr q) {
            return q.name();
        }
        if (expr instanceof Expression.FunctionCallExpr fn) {
            return fn.simpleName();
        }
        return "EXPR";
    }
}
