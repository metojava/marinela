package com.plsqldb.engine;

import com.plsqldb.ast.*;
import com.plsqldb.common.DataType;
import com.plsqldb.common.DatabaseException;
import com.plsqldb.common.Value;
import com.plsqldb.storage.ColumnMeta;
import com.plsqldb.storage.Row;
import com.plsqldb.storage.TableSchema;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class PlsqlEngine {

    private final DatabaseEngine db;

    public PlsqlEngine(DatabaseEngine db) {
        this.db = db;
    }

    public QueryResult executeAnonymousBlock(PlsqlBlock block) {
        executeBlock(block, new SymbolTable());
        return QueryResult.message("PL/SQL block executed");
    }

    public void executeBlock(PlsqlBlock block, SymbolTable scope) {
        // declarations
        for (PlsqlDeclaration decl : block.declarations()) {
            declare(scope, decl);
        }

        try {
            executeStatements(block.statements(), scope);
        } catch (ReturnSignal rs) {
            // return from anonymous block is not standard but we treat as exit from block
            // for top-level anonymous blocks ignore; for functions/procedures handled by caller
            throw rs;
        } catch (DatabaseException ex) {
            if (!handleException(block.exceptionHandlers(), scope, ex)) {
                throw ex;
            }
        }
    }

    private boolean handleException(List<ExceptionHandler> handlers, SymbolTable scope, DatabaseException ex) {
        String code = ex.getCode();
        for (ExceptionHandler handler : handlers) {
            String name = handler.exceptionName().toUpperCase(Locale.ROOT);
            boolean matches = switch (name) {
                case "NO_DATA_FOUND" -> "ORA-01403".equals(code);
                case "TOO_MANY_ROWS" -> "ORA-01422".equals(code);
                case "ZERO_DIVIDE" -> "ORA-01476".equals(code);
                case "OTHERS" -> true;
                default -> false;
            };
            if (matches) {
                executeStatements(handler.statements(), scope);
                return true;
            }
        }
        return false;
    }

    private void declare(SymbolTable scope, PlsqlDeclaration decl) {
        if (decl instanceof PlsqlDeclaration.VariableDecl v) {
            DataType type = resolveType(v.dataType(), v.typeAnchor(), scope);
            Value initial = v.defaultValue() == null ? Value.nullValue() : evaluate(v.defaultValue(), scope, Map.of());
            initial = coerce(initial, type);
            scope.declare(new Variable(v.name(), type, v.constant(), v.notNull(), initial));
        } else if (decl instanceof PlsqlDeclaration.CursorDecl c) {
            // store cursor as a special variable in cursor registry on scope via synthetic marker
            // We'll keep cursors in a separate map attached to scope using a naming convention in a side table.
            declareCursor(scope, c);
        } else {
            throw DatabaseException.notSupported("Unsupported declaration: " + decl.getClass().getSimpleName());
        }
    }

    private void declareCursor(SymbolTable scope, PlsqlDeclaration.CursorDecl decl) {
        // store in a special variable-like holder using a reserved type? Easier: keep cursor registries in thread-local not good.
        // We'll store cursors in scope using a hidden map via a static registry keyed by scope identity.
        CursorRegistry.register(scope, decl.name(), new CursorRuntime(decl.name(), decl.query()));
    }

    private DataType resolveType(DataType explicit, String typeAnchor, SymbolTable scope) {
        if (typeAnchor != null && !typeAnchor.isBlank()) {
            return resolveTypeAnchor(typeAnchor, scope);
        }
        if (explicit == null) {
            throw DatabaseException.syntax("Missing data type");
        }
        return explicit;
    }

    private DataType resolveTypeAnchor(String anchor, SymbolTable scope) {
        String[] parts = anchor.split("\\.");
        if (parts.length == 1) {
            String name = parts[0].trim();
            if (scope.exists(name)) {
                return scope.resolve(name).type();
            }
            throw DatabaseException.columnNotFound(name);
        }
        if (parts.length == 2) {
            String tableOrVar = parts[0].trim();
            String colOrField = parts[1].trim();
            // try table.column%TYPE
            if (db.catalog().hasTable(tableOrVar)) {
                TableSchema schema = db.catalog().getTable(tableOrVar).schema();
                ColumnMeta col = schema.getColumn(colOrField);
                return col.type();
            }
            // try variable%TYPE not supported as qualified; fallback
            if (scope.exists(tableOrVar)) {
                return scope.resolve(tableOrVar).type();
            }
            throw DatabaseException.tableOrViewNotFound(tableOrVar);
        }
        throw DatabaseException.syntax("Unsupported %TYPE anchor: " + anchor);
    }

    public void executeStatements(List<PlsqlStatement> statements, SymbolTable scope) {
        for (PlsqlStatement stmt : statements) {
            executeStatement(stmt, scope);
        }
    }

    private void executeStatement(PlsqlStatement stmt, SymbolTable scope) {
        if (stmt instanceof AssignmentStmt a) {
            Value value = evaluate(a.value(), scope, Map.of());
            Variable var = scope.resolve(a.target());
            var.setValue(coerce(value, var.type()));
            return;
        }
        if (stmt instanceof IfStmt ifStmt) {
            if (isTrue(evaluate(ifStmt.condition(), scope, Map.of()))) {
                executeStatements(ifStmt.thenBranch(), scope);
                return;
            }
            for (IfStmt.ElsifBranch branch : ifStmt.elsifBranches()) {
                if (isTrue(evaluate(branch.condition(), scope, Map.of()))) {
                    executeStatements(branch.statements(), scope);
                    return;
                }
            }
            if (!ifStmt.elseBranch().isEmpty()) {
                executeStatements(ifStmt.elseBranch(), scope);
            }
            return;
        }
        if (stmt instanceof LoopStmt loop) {
            while (true) {
                try {
                    executeStatements(loop.body(), scope);
                } catch (ExitSignal e) {
                    return;
                }
            }
        }
        if (stmt instanceof WhileStmt ws) {
            while (isTrue(evaluate(ws.condition(), scope, Map.of()))) {
                try {
                    executeStatements(ws.body(), scope);
                } catch (ExitSignal e) {
                    return;
                }
            }
            return;
        }
        if (stmt instanceof ForStmt fs) {
            long lower = toLong(evaluate(fs.lowerBound(), scope, Map.of()), "FOR lower bound");
            long upper = toLong(evaluate(fs.upperBound(), scope, Map.of()), "FOR upper bound");
            SymbolTable loopScope = new SymbolTable(scope);
            loopScope.declare(new Variable(fs.variableName(), DataType.NUMBER, true, true, Value.number(fs.reverse() ? upper : lower)));
            // loop variable is constant in Oracle; but we need to update it per iteration. Use special handling.
            // We'll store as non-constant internally.
            loopScope = new SymbolTable(scope);
            loopScope.declare(new Variable(fs.variableName(), DataType.NUMBER, false, true, Value.number(fs.reverse() ? upper : lower)));
            if (fs.reverse()) {
                for (long i = upper; i >= lower; i--) {
                    loopScope.assign(fs.variableName(), Value.number(i));
                    try {
                        executeStatements(fs.body(), loopScope);
                    } catch (ExitSignal e) {
                        return;
                    }
                }
            } else {
                for (long i = lower; i <= upper; i++) {
                    loopScope.assign(fs.variableName(), Value.number(i));
                    try {
                        executeStatements(fs.body(), loopScope);
                    } catch (ExitSignal e) {
                        return;
                    }
                }
            }
            return;
        }
        if (stmt instanceof ExitWhenStmt ew) {
            if (isTrue(evaluate(ew.condition(), scope, Map.of()))) {
                throw new ExitSignal();
            }
            return;
        }
        if (stmt instanceof ReturnStmt rs) {
            Value v = rs.value() == null ? Value.nullValue() : evaluate(rs.value(), scope, Map.of());
            throw new ReturnSignal(v);
        }
        if (stmt instanceof OpenCursorStmt oc) {
            CursorRuntime cursor = CursorRegistry.get(scope, oc.cursorName());
            QueryResult qr = db.runSelect(cursor.query());
            cursor.open(qr.rows());
            return;
        }
        if (stmt instanceof FetchCursorStmt fc) {
            CursorRuntime cursor = CursorRegistry.get(scope, fc.cursorName());
            List<Value> row = cursor.fetch();
            if (row == null) {
                // no row: in Oracle variables are unchanged; keep as-is
                return;
            }
            if (row.size() != fc.targetVariables().size()) {
                throw DatabaseException.valueError("FETCH column count (" + row.size() + ") does not match target count (" + fc.targetVariables().size() + ")");
            }
            for (int i = 0; i < row.size(); i++) {
                Variable var = scope.resolve(fc.targetVariables().get(i));
                var.setValue(coerce(row.get(i), var.type()));
            }
            return;
        }
        if (stmt instanceof CloseCursorStmt cc) {
            CursorRuntime cursor = CursorRegistry.get(scope, cc.cursorName());
            cursor.close();
            return;
        }
        if (stmt instanceof ProcedureCallStmt pc) {
            executeProcedureCall(pc, scope);
            return;
        }
        if (stmt instanceof NullStmt) {
            return;
        }
        if (stmt instanceof NestedBlockStmt nb) {
            executeBlock(nb.block(), new SymbolTable(scope));
            return;
        }
        if (stmt instanceof SqlExecStmt sqlExec) {
            executeSqlInPlsql(sqlExec.statement(), scope);
            return;
        }
        throw DatabaseException.notSupported("Unsupported PL/SQL statement: " + stmt.getClass().getSimpleName());
    }
    private void executeSqlInPlsql(SqlStatement stmt, SymbolTable scope) {
        if (stmt instanceof SelectStmt select) {
            executeSelectInto(select, scope);
            return;
        }
        if (stmt instanceof InsertStmt insert) {
            // evaluate values in PL/SQL scope
            InsertStmt resolved = new InsertStmt(
                    insert.tableName(),
                    insert.columns(),
                    resolveExpressions(insert.values(), scope),
                    insert.pos()
            );
            db.executeSql(resolved);
            return;
        }
        if (stmt instanceof UpdateStmt update) {
            List<AssignItem> items = new ArrayList<>();
            for (AssignItem item : update.assignments()) {
                items.add(new AssignItem(item.target(), literalize(evaluate(item.value(), scope, Map.of()), item.pos()), item.pos()));
            }
            Expression where = update.whereClause() == null ? null : literalize(evaluate(update.whereClause(), scope, Map.of()), update.pos());
            // Better: evaluate per-row with mixed context. Simpler approach: substitute variables by evaluating against a special context.
            // For correctness with row columns, we need row+scope evaluation. Use db helper.
            executeUpdateInPlsql(update, scope);
            return;
        }
        if (stmt instanceof DeleteStmt delete) {
            executeDeleteInPlsql(delete, scope);
            return;
        }
        db.executeSql(stmt);
    }

    private void executeUpdateInPlsql(UpdateStmt update, SymbolTable scope) {
        var table = db.catalog().getTable(update.tableName());
        var schema = table.schema();
        int count = 0;
        for (var row : table.rows()) {
            RowEvalContext ctx = new RowEvalContext();
            ctx.setFunctionHandler((name, args) -> callFunctionFromPlsql(name, args, scope));
            ctx.addTable(schema.tableName(), schema, row);
            PlsqlAwareEvalContext combined = new PlsqlAwareEvalContext(scope, ctx, (name, args) -> callFunctionFromPlsql(name, args, scope));
            if (matchesWhere(update.whereClause(), combined)) {
                var updated = com.plsqldb.storage.Row.copyOf(row);
                for (AssignItem item : update.assignments()) {
                    int idx = schema.indexOf(item.target());
                    Value value = evaluate(item.value(), scope, toColumnMap(schema, row));
                    value = coerce(value, schema.column(idx).type());
                    updated.set(idx, value);
                }
                db.transactionManager().recordUpdate(table, row, updated);
                table.replaceRow(row, updated);
                count++;
            }
        }
        if (count > 0) db.persist();
    }

    private void executeDeleteInPlsql(DeleteStmt delete, SymbolTable scope) {
        var table = db.catalog().getTable(delete.tableName());
        var schema = table.schema();
        List<com.plsqldb.storage.Row> toDelete = new ArrayList<>();
        for (var row : table.rows()) {
            RowEvalContext ctx = new RowEvalContext();
            ctx.setFunctionHandler((name, args) -> callFunctionFromPlsql(name, args, scope));
            ctx.addTable(schema.tableName(), schema, row);
            PlsqlAwareEvalContext combined = new PlsqlAwareEvalContext(scope, ctx, (name, args) -> callFunctionFromPlsql(name, args, scope));
            if (matchesWhere(delete.whereClause(), combined)) {
                toDelete.add(row);
            }
        }
        for (Row row : toDelete) {
            db.transactionManager().recordDelete(table, row);
        }
        int count = table.deleteRows(toDelete);
        if (count > 0) db.persist();
    }

    private Map<String, Value> toColumnMap(com.plsqldb.storage.TableSchema schema, com.plsqldb.storage.Row row) {
        Map<String, Value> map = new HashMap<>();
        for (int i = 0; i < schema.columnCount(); i++) {
            map.put(schema.column(i).name().toUpperCase(Locale.ROOT), row.get(i));
        }
        return map;
    }

    private void executeSelectInto(SelectStmt select, SymbolTable scope) {
        // Evaluate WHERE/expressions may reference PL/SQL vars; we need a combined context.
        // Build a custom run that uses a scope-aware eval context.
        QueryResult qr = runSelectWithScope(select, scope);
        if (qr.rowCount() == 0) {
            throw DatabaseException.noDataFound(select.pos().line(), select.pos().column());
        }
        if (qr.rowCount() > 1) {
            throw DatabaseException.tooManyRows(select.pos().line(), select.pos().column());
        }
        List<Value> row = qr.rows().get(0);
        List<String> targets = select.intoVariables();
        if (row.size() != targets.size()) {
            throw DatabaseException.valueError("SELECT INTO column count (" + row.size() + ") does not match variable count (" + targets.size() + ")");
        }
        for (int i = 0; i < targets.size(); i++) {
            Variable var = scope.resolve(targets.get(i));
            var.setValue(coerce(row.get(i), var.type()));
        }
    }

    private QueryResult runSelectWithScope(SelectStmt stmt, SymbolTable scope) {
        // Build row contexts like DatabaseEngine but with scope-aware function/identifier resolution.
        List<RowEvalContext> contexts = buildFromContextsWithScope(stmt, scope);
        List<RowEvalContext> filtered = new ArrayList<>();
        for (RowEvalContext ctx : contexts) {
            PlsqlAwareEvalContext combined = new PlsqlAwareEvalContext(scope, ctx, (name, args) -> callFunctionFromPlsql(name, args, scope));
            if (matchesWhere(stmt.whereClause(), combined)) {
                filtered.add(ctx);
            }
        }
        List<RowEvalContext> ordered = new ArrayList<>(filtered);
        if (stmt.orderBy() != null && !stmt.orderBy().isEmpty()) {
            ordered.sort((a, b) -> {
                for (OrderByItem item : stmt.orderBy()) {
                    PlsqlAwareEvalContext ca = new PlsqlAwareEvalContext(scope, a, (name, args) -> callFunctionFromPlsql(name, args, scope));
                    PlsqlAwareEvalContext cb = new PlsqlAwareEvalContext(scope, b, (name, args) -> callFunctionFromPlsql(name, args, scope));
                    Value va = db.evaluator().evaluate(item.expression(), ca);
                    Value vb = db.evaluator().evaluate(item.expression(), cb);
                    int cmp = compareForOrder(va, vb);
                    if (cmp != 0) return item.ascending() ? cmp : -cmp;
                }
                return 0;
            });
        }

        List<String> columnNames = new ArrayList<>();
        List<List<Value>> resultRows = new ArrayList<>();
        boolean columnsInitialized = false;
        for (RowEvalContext ctx : ordered) {
            List<String> names = new ArrayList<>();
            List<Value> values = new ArrayList<>();
            PlsqlAwareEvalContext combined = new PlsqlAwareEvalContext(scope, ctx, (name, args) -> callFunctionFromPlsql(name, args, scope));
            projectRowWithContext(stmt.selectItems(), combined, ctx, names, values);
            if (!columnsInitialized) {
                columnNames.addAll(names);
                columnsInitialized = true;
            }
            resultRows.add(values);
        }
        return QueryResult.query(columnNames, resultRows);
    }

    private List<RowEvalContext> buildFromContextsWithScope(SelectStmt stmt, SymbolTable scope) {
        List<RowEvalContext> contexts = new ArrayList<>();
        if (stmt.from() == null) {
            RowEvalContext ctx = new RowEvalContext();
            ctx.setFunctionHandler((name, args) -> callFunctionFromPlsql(name, args, scope));
            contexts.add(ctx);
            return contexts;
        }
        var fromTable = db.catalog().getTable(stmt.from().tableName());
        for (var row : fromTable.rows()) {
            RowEvalContext ctx = new RowEvalContext();
            ctx.setFunctionHandler((name, args) -> callFunctionFromPlsql(name, args, scope));
            ctx.addTable(stmt.from().effectiveName(), fromTable.schema(), row);
            if (stmt.joins() == null || stmt.joins().isEmpty()) {
                contexts.add(ctx);
            } else {
                contexts.addAll(expandJoinsWithScope(ctx, stmt.joins(), 0, scope));
            }
        }
        return contexts;
    }

    private List<RowEvalContext> expandJoinsWithScope(RowEvalContext base, List<JoinClause> joins, int joinIndex, SymbolTable scope) {
        if (joinIndex >= joins.size()) return List.of(base);
        JoinClause join = joins.get(joinIndex);
        var joinTable = db.catalog().getTable(join.table().tableName());
        List<RowEvalContext> result = new ArrayList<>();
        for (var row : joinTable.rows()) {
            RowEvalContext ctx = base.copy();
            ctx.addTable(join.table().effectiveName(), joinTable.schema(), row);
            PlsqlAwareEvalContext combined = new PlsqlAwareEvalContext(scope, ctx, (name, args) -> callFunctionFromPlsql(name, args, scope));
            if (matchesWhere(join.onCondition(), combined)) {
                result.addAll(expandJoinsWithScope(ctx, joins, joinIndex + 1, scope));
            }
        }
        return result;
    }

    private void projectRowWithContext(List<SelectItem> items, EvalContext evalContext, RowEvalContext rowContext, List<String> names, List<Value> values) {
        for (SelectItem item : items) {
            if (item instanceof SelectItem.AllColumns) {
                for (RowEvalContext.ColumnRef ref : rowContext.allColumns()) {
                    names.add(ref.columnName());
                    values.add(ref.value());
                }
            } else if (item instanceof SelectItem.QualifiedAllColumns q) {
                for (RowEvalContext.ColumnRef ref : rowContext.columnsForQualifier(q.qualifier())) {
                    names.add(ref.columnName());
                    values.add(ref.value());
                }
            } else if (item instanceof SelectItem.ExpressionItem exprItem) {
                Value v = db.evaluator().evaluate(exprItem.expression(), evalContext);
                String name = exprItem.alias();
                if (name == null || name.isBlank()) {
                    name = deriveExpressionName(exprItem.expression());
                }
                names.add(name.toUpperCase(Locale.ROOT));
                values.add(v);
            }
        }
    }

    private String deriveExpressionName(Expression expr) {
        if (expr instanceof Expression.IdentifierExpr id) return id.name();
        if (expr instanceof Expression.QualifiedNameExpr q) return q.name();
        if (expr instanceof Expression.FunctionCallExpr fn) return fn.simpleName();
        return "EXPR";
    }

    private int compareForOrder(Value a, Value b) {
        if (a.isNull() && b.isNull()) return 0;
        if (a.isNull()) return 1;
        if (b.isNull()) return -1;
        return Value.compare(a, b);
    }

    private boolean matchesWhere(Expression whereClause, EvalContext ctx) {
        if (whereClause == null) return true;
        Value v = db.evaluator().evaluate(whereClause, ctx);
        if (v.isNull()) return false;
        return v.asBoolean();
    }

    private List<Expression> resolveExpressions(List<Expression> expressions, SymbolTable scope) {
        List<Expression> out = new ArrayList<>();
        for (Expression e : expressions) {
            out.add(literalize(evaluate(e, scope, Map.of()), e.pos()));
        }
        return out;
    }

    private Expression literalize(Value value, SourcePos pos) {
        return new Expression.LiteralExpr(value == null ? Value.nullValue() : value, pos == null ? SourcePos.UNKNOWN : pos);
    }

    private Value evaluate(Expression expr, SymbolTable scope, Map<String, Value> rowColumns) {
        EvalContext ctx = new PlsqlAwareEvalContext(scope, new MapEvalContext(rowColumns), (name, args) -> callFunctionFromPlsql(name, args, scope));
        return db.evaluator().evaluate(expr, ctx);
    }

    private void executeProcedureCall(ProcedureCallStmt call, SymbolTable scope) {
        String qualified = call.qualifiedName().toUpperCase(Locale.ROOT);
        String simple = call.simpleName().toUpperCase(Locale.ROOT);

        // built-in DBMS_OUTPUT.PUT_LINE
        if ("DBMS_OUTPUT.PUT_LINE".equals(qualified) || ("PUT_LINE".equals(simple) && qualified.endsWith("PUT_LINE") && qualified.startsWith("DBMS_OUTPUT"))) {
            if (call.arguments().size() != 1) {
                throw DatabaseException.syntax("DBMS_OUTPUT.PUT_LINE expects 1 argument", call.pos().line(), call.pos().column());
            }
            Value v = evaluate(call.arguments().get(0), scope, Map.of());
            db.dbmsOutput().putLine(v.isNull() ? "" : v.display());
            return;
        }

        // user-defined procedure
        if (db.catalog().hasProcedure(simple)) {
            invokeProcedure(simple, call.arguments(), scope, call.pos());
            return;
        }

        throw new DatabaseException("ORA-06550", "Unknown procedure: " + call.qualifiedName(), call.pos().line(), call.pos().column());
    }

    public void invokeProcedure(String name, List<Expression> argExpressions, SymbolTable callerScope, SourcePos pos) {
        var proc = db.catalog().getProcedure(name);
        invokeCallable(proc.name(), proc.parameters(), proc.body(), argExpressions, callerScope, null, pos);
    }

    public Value invokeFunction(String name, List<Value> argValues) {
        var fn = db.catalog().getFunction(name);
        // Build synthetic literal expressions for args
        List<Expression> argExprs = new ArrayList<>();
        for (Value v : argValues) {
            argExprs.add(new Expression.LiteralExpr(v, SourcePos.UNKNOWN));
        }
        return invokeCallable(fn.name(), fn.parameters(), fn.body(), argExprs, new SymbolTable(), fn.returnType(), SourcePos.UNKNOWN);
    }

    public Value invokeFunction(String name, List<Expression> argExpressions, SymbolTable callerScope, SourcePos pos) {
        var fn = db.catalog().getFunction(name);
        return invokeCallable(fn.name(), fn.parameters(), fn.body(), argExpressions, callerScope, fn.returnType(), pos);
    }

    private Value invokeCallable(String name,
                                 List<ParameterDef> params,
                                 SubprogramBody body,
                                 List<Expression> argExpressions,
                                 SymbolTable callerScope,
                                 DataType returnType,
                                 SourcePos pos) {
        if (params.size() != argExpressions.size()) {
            throw DatabaseException.syntax("Wrong number of arguments for " + name + ": expected " + params.size() + " but got " + argExpressions.size(),
                    pos == null ? -1 : pos.line(), pos == null ? -1 : pos.column());
        }

        SymbolTable calleeScope = new SymbolTable();
        List<ParamBinding> bindings = new ArrayList<>();

        for (int i = 0; i < params.size(); i++) {
            ParameterDef p = params.get(i);
            DataType type = resolveType(p.dataType(), p.typeAnchor(), callerScope);
            Value argValue = evaluate(argExpressions.get(i), callerScope, Map.of());
            Value coerced = coerce(argValue, type);
            if (p.mode() == ParameterDef.ParameterMode.OUT) {
                // OUT params start as NULL
                calleeScope.declare(new Variable(p.name(), type, false, false, Value.nullValue()));
            } else {
                calleeScope.declare(new Variable(p.name(), type, false, false, coerced));
            }
            bindings.add(new ParamBinding(p, argExpressions.get(i)));
        }

        Value returnValue = Value.nullValue();

        if (body instanceof SubprogramBody.JavaCallSpecBody javaBody) {
            // For Java call spec, pass IN/IN OUT values in declared order; OUT values passed as nulls.
            List<Value> javaArgs = new ArrayList<>();
            for (ParameterDef p : params) {
                javaArgs.add(calleeScope.get(p.name()));
            }
            Value result = db.javaCallSpecInvoker().invoke(javaBody.javaName(), javaArgs, db.newCatalogClassLoader());
            if (returnType != null) {
                returnValue = coerce(result, returnType);
            } else {
                returnValue = result;
            }
            // Java call spec cannot mutate OUT params in our model (no OUT mapping metadata in spec string)
        } else if (body instanceof SubprogramBody.PlsqlBody plsqlBody) {
            try {
                executeBlock(plsqlBody.block(), calleeScope);
            } catch (ReturnSignal rs) {
                returnValue = rs.value == null ? Value.nullValue() : rs.value;
            }
            if (returnType != null) {
                returnValue = coerce(returnValue, returnType);
            }
            // write back OUT/IN OUT
            for (int i = 0; i < params.size(); i++) {
                ParameterDef p = params.get(i);
                if (p.mode() == ParameterDef.ParameterMode.OUT || p.mode() == ParameterDef.ParameterMode.IN_OUT) {
                    Expression argExpr = argExpressions.get(i);
                    if (!(argExpr instanceof Expression.IdentifierExpr id)) {
                        throw DatabaseException.syntax("OUT/IN OUT argument must be a variable", pos == null ? -1 : pos.line(), pos == null ? -1 : pos.column());
                    }
                    Variable target = callerScope.resolve(id.name());
                    target.setValue(coerce(calleeScope.get(p.name()), target.type()));
                }
            }
        } else {
            throw DatabaseException.notSupported("Unsupported subprogram body: " + body.getClass().getSimpleName());
        }

        return returnValue;
    }

    private Value callFunctionFromPlsql(String qualifiedName, List<Value> args, SymbolTable scope) {
        String name = qualifiedName.toUpperCase(Locale.ROOT);
        String simple = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1) : name;

        // built-ins first
        try {
            return db.callBuiltinFunction(name, args);
        } catch (DatabaseException e) {
            // if unknown function, try stored function below
            if (!"ORA-03001".equals(e.getCode())) {
                throw e;
            }
        }

        if (db.catalog().hasFunction(simple)) {
            return invokeFunction(simple, args);
        }

        throw DatabaseException.notSupported("Unknown function: " + qualifiedName);
    }

    private Value coerce(Value value, DataType targetType) {
        if (value == null || value.isNull()) return Value.nullValue();
        if (value.type() == targetType) return value;
        try {
            if (targetType == DataType.NUMBER && value instanceof Value.Varchar2Value s) return Value.number(s.value());
            if (targetType == DataType.VARCHAR2 && value instanceof Value.NumberValue n) return Value.varchar2(n.value().toPlainString());
            if (targetType == DataType.VARCHAR2 && value instanceof Value.BooleanValue b) return Value.varchar2(b.display());
            if (targetType == DataType.VARCHAR2 && value instanceof Value.DateValue d) return Value.varchar2(d.display());
            if (targetType == DataType.DATE && value instanceof Value.Varchar2Value s) return Value.dateFromString(s.value());
            if (targetType == DataType.BOOLEAN && value instanceof Value.Varchar2Value s) {
                String t = s.value().trim().toUpperCase(Locale.ROOT);
                if (t.equals("TRUE") || t.equals("1")) return Value.bool(true);
                if (t.equals("FALSE") || t.equals("0")) return Value.bool(false);
            }
        } catch (DatabaseException e) {
            throw e;
        }
        throw DatabaseException.typeMismatch("Cannot convert " + value.typeName() + " to " + targetType);
    }

    private boolean isTrue(Value value) {
        if (value == null || value.isNull()) return false;
        return value.asBoolean();
    }

    private long toLong(Value value, String context) {
        if (value == null || value.isNull()) {
            throw DatabaseException.valueError(context + " cannot be NULL");
        }
        try {
            return value.asNumber().longValueExact();
        } catch (ArithmeticException e) {
            throw DatabaseException.valueError(context + " must be an integer NUMBER");
        }
    }

    // ---------------- helper types ----------------

    private static final class ReturnSignal extends RuntimeException {
        private final Value value;
        private ReturnSignal(Value value) { super(null, null, false, false); this.value = value; }
    }

    private static final class ExitSignal extends RuntimeException {
        private ExitSignal() { super(null, null, false, false); }
    }

    private record ParamBinding(ParameterDef param, Expression argumentExpression) { }

    private static final class CursorRegistry {
        private static final java.util.IdentityHashMap<SymbolTable, Map<String, CursorRuntime>> REGISTRY = new java.util.IdentityHashMap<>();

        static synchronized void register(SymbolTable scope, String name, CursorRuntime cursor) {
            REGISTRY.computeIfAbsent(scope, k -> new HashMap<>()).put(name.toUpperCase(Locale.ROOT), cursor);
        }

        static synchronized CursorRuntime get(SymbolTable scope, String name) {
            String key = name.toUpperCase(Locale.ROOT);
            SymbolTable current = scope;
            while (current != null) {
                Map<String, CursorRuntime> map = REGISTRY.get(current);
                if (map != null && map.containsKey(key)) {
                    return map.get(key);
                }
                current = current.parent();
            }
            throw DatabaseException.invalidCursor("Cursor not found: " + name);
        }
    }

    private record MapEvalContext(Map<String, Value> columns) implements EvalContext {
        @Override
        public Value resolveIdentifier(String name) {
            Value v = columns.get(name.toUpperCase(Locale.ROOT));
            if (v != null) return v;
            throw DatabaseException.columnNotFound(name);
        }

        @Override
        public Value resolveQualified(String qualifier, String name) {
            return resolveIdentifier(name);
        }
    }

    private static final class PlsqlAwareEvalContext implements EvalContext {
        private final SymbolTable scope;
        private final EvalContext rowContext;
        private final java.util.function.BiFunction<String, List<Value>, Value> functionHandler;

        private PlsqlAwareEvalContext(SymbolTable scope, EvalContext rowContext, java.util.function.BiFunction<String, List<Value>, Value> functionHandler) {
            this.scope = scope;
            this.rowContext = rowContext;
            this.functionHandler = functionHandler;
        }

        @Override
        public Value resolveIdentifier(String name) {
            String key = name.toUpperCase(Locale.ROOT);
            // Prefer PL/SQL variables in current scope over row columns? In Oracle column names in SQL win in SQL statements,
            // but in plain expressions variables are visible. We check row context first, then variables.
            try {
                return rowContext.resolveIdentifier(name);
            } catch (DatabaseException ignored) {
                // fall through
            }
            if (scope != null && scope.exists(key)) {
                return scope.get(key);
            }
            throw DatabaseException.columnNotFound(name);
        }

        @Override
        public Value resolveQualified(String qualifier, String name) {
            try {
                return rowContext.resolveQualified(qualifier, name);
            } catch (DatabaseException ignored) {
                // fall through
            }
            if (scope != null && scope.exists(qualifier) && "VALUE".equalsIgnoreCase(name)) {
                return scope.get(qualifier);
            }
            throw DatabaseException.columnNotFound(qualifier + "." + name);
        }

        @Override
        public Value resolveCursorAttribute(String cursorName, String attribute) {
            CursorRuntime cursor = CursorRegistry.get(scope, cursorName);
            return switch (attribute.toUpperCase(Locale.ROOT)) {
                case "FOUND" -> cursor.found();
                case "NOTFOUND" -> cursor.notFound();
                default -> throw DatabaseException.notSupported("Unsupported cursor attribute: " + attribute);
            };
        }

        @Override
        public Value callFunction(String qualifiedName, List<Value> args) {
            return functionHandler.apply(qualifiedName, args);
        }
    }
}
