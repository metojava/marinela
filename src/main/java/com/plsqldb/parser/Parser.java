package com.plsqldb.parser;

import com.plsqldb.ast.*;
import com.plsqldb.common.DataType;
import com.plsqldb.common.DatabaseException;
import com.plsqldb.common.Value;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class Parser {
    private final List<Token> tokens;
    private int current = 0;

    public Parser(List<Token> tokens) {
        this.tokens = tokens;
    }

    public static List<Statement> parseScript(String source) {
        Lexer lexer = new Lexer(source);
        List<Token> tokens = lexer.lex();
        Parser parser = new Parser(tokens);
        return parser.parseScript();
    }

    public List<Statement> parseScript() {
        List<Statement> statements = new ArrayList<>();
        while (!isAtEnd()) {
            if (match(TokenType.SEMICOLON)) {
                continue; // empty statement
            }
            if (isSlashTerminator()) {
                advance(); // consume '/'
                continue;
            }
            statements.add(parseTopLevel());
        }
        return statements;
    }

    private Statement parseTopLevel() {
        if (checkSequence(TokenType.BEGIN, TokenType.TRANSACTION)) {
            return parseTransactionStatement();
        }
        if (check(TokenType.DECLARE) || check(TokenType.BEGIN)) {
            PlsqlBlock block = parsePlsqlBlock();
            consumeOptionalStatementTerminatorAfterBlock();
            return block;
        }
        if (check(TokenType.CREATE)) {
            return parseCreate();
        }
        if (isSqlStart()) {
            SqlStatement sql = parseSqlStatement();
            consumeStatementSemicolon();
            return sql;
        }
        throw error(peek(), "Expected SQL statement or PL/SQL block");
    }

    private Statement parseCreate() {
        if (looksLikeCreateProcedure()) {
            CreateProcedureStmt proc = parseCreateProcedure();
            consumeOptionalStatementTerminatorAfterBlock();
            return proc;
        }
        if (looksLikeCreateFunction()) {
            CreateFunctionStmt fn = parseCreateFunction();
            consumeOptionalStatementTerminatorAfterBlock();
            return fn;
        }
        if (looksLikeCreateJavaSource()) {
            CreateJavaSourceStmt js = parseCreateJavaSource();
            consumeOptionalStatementTerminatorAfterBlock();
            return js;
        }
        if (looksLikeCreateTable()) {
            SqlStatement stmt = parseCreateTable();
            consumeStatementSemicolon();
            return stmt;
        }
        throw error(peek(), "Unsupported CREATE statement");
    }

    private boolean isSqlStart() {
        return check(TokenType.SELECT) || check(TokenType.INSERT) || check(TokenType.UPDATE)
                || check(TokenType.DELETE) || check(TokenType.DROP)
                || check(TokenType.START) || check(TokenType.COMMIT) || check(TokenType.ROLLBACK)
                || check(TokenType.SAVEPOINT);
    }

    private SqlStatement parseSqlStatement() {
        if (check(TokenType.START) || check(TokenType.COMMIT) || check(TokenType.ROLLBACK) || check(TokenType.SAVEPOINT)) {
            return parseTransactionStatement();
        }
        if (check(TokenType.SELECT)) return parseSelectStatement();
        if (check(TokenType.INSERT)) return parseInsertStatement();
        if (check(TokenType.UPDATE)) return parseUpdateStatement();
        if (check(TokenType.DELETE)) return parseDeleteStatement();
        if (check(TokenType.DROP)) return parseDropTable();
        if (check(TokenType.CREATE)) return parseCreateTable();
        throw error(peek(), "Expected SQL statement");
    }

    // ---------------- TRANSACTIONS ----------------

    private TransactionStmt parseTransactionStatement() {
        Token start = peek();
        if (match(TokenType.BEGIN) || match(TokenType.START)) {
            consume(TokenType.TRANSACTION, "Expected TRANSACTION after BEGIN/START");
            return TransactionStmt.begin(pos(start));
        }
        if (match(TokenType.COMMIT)) {
            return TransactionStmt.commit(pos(start));
        }
        if (match(TokenType.ROLLBACK)) {
            if (match(TokenType.TO)) {
                consume(TokenType.SAVEPOINT, "Expected SAVEPOINT after ROLLBACK TO");
                String name = consumeIdentifierText("Expected savepoint name");
                return TransactionStmt.rollbackTo(name, pos(start));
            }
            return TransactionStmt.rollback(pos(start));
        }
        if (match(TokenType.SAVEPOINT)) {
            String name = consumeIdentifierText("Expected savepoint name");
            return TransactionStmt.savepoint(name, pos(start));
        }
        throw error(peek(), "Expected transaction statement");
    }

    private String consumeIdentifierText(String message) {
        if (check(TokenType.IDENTIFIER)) {
            return identifierValue(advance());
        }
        throw error(peek(), message);
    }

    // ---------------- CREATE TABLE / DROP TABLE ----------------

    private boolean looksLikeCreateTable() {
        // CREATE [OR REPLACE]? TABLE ...  (but OR REPLACE TABLE is not valid; handle CREATE TABLE)
        return checkSequence(TokenType.CREATE, TokenType.TABLE)
                || checkSequence(TokenType.CREATE, TokenType.OR, TokenType.REPLACE, TokenType.TABLE);
    }

    private CreateTableStmt parseCreateTable() {
        Token create = consume(TokenType.CREATE, "Expected CREATE");
        if (match(TokenType.OR)) {
            consume(TokenType.REPLACE, "Expected REPLACE after OR");
        }
        consume(TokenType.TABLE, "Expected TABLE");
        String tableName = parseIdentifierName("Expected table name");
        consume(TokenType.LPAREN, "Expected '(' after table name");
        List<ColumnDefinition> columns = new ArrayList<>();
        do {
            columns.add(parseColumnDefinition());
        } while (match(TokenType.COMMA));
        consume(TokenType.RPAREN, "Expected ')' after column definitions");
        return new CreateTableStmt(tableName, columns, pos(create));
    }

    private ColumnDefinition parseColumnDefinition() {
        Token nameTok = consumeIdentifierLike("Expected column name");
        String name = identifierValue(nameTok);
        DataType type = parseDataType();
        Integer length = null;
        if (match(TokenType.LPAREN)) {
            Token lenTok = consume(TokenType.NUMBER_LITERAL, "Expected column length");
            length = parseInteger(lenTok);
            consume(TokenType.RPAREN, "Expected ')' after column length");
        }
        Expression defaultValue = null;
        boolean nullable = true;
        boolean notNullSeen = false;
        // parse optional clauses in any order (DEFAULT / NOT NULL / NULL)
        boolean parsing = true;
        while (parsing) {
            if (match(TokenType.DEFAULT)) {
                defaultValue = parseExpression();
            } else if (match(TokenType.NOT)) {
                consume(TokenType.NULL, "Expected NULL after NOT");
                nullable = false;
                notNullSeen = true;
            } else if (match(TokenType.NULL)) {
                if (notNullSeen) {
                    throw error(previous(), "Conflicting NULL/NOT NULL constraint");
                }
                nullable = true;
            } else {
                parsing = false;
            }
        }
        return new ColumnDefinition(name, type, length, nullable, defaultValue);
    }

    private DropTableStmt parseDropTable() {
        Token drop = consume(TokenType.DROP, "Expected DROP");
        consume(TokenType.TABLE, "Expected TABLE");
        boolean ifExists = false;
        if (match(TokenType.IF)) {
            consume(TokenType.EXISTS, "Expected EXISTS after IF");
            ifExists = true;
        }
        String name = parseIdentifierName("Expected table name");
        return new DropTableStmt(name, ifExists, pos(drop));
    }

    // ---------------- INSERT / UPDATE / DELETE ----------------

    private InsertStmt parseInsertStatement() {
        Token insert = consume(TokenType.INSERT, "Expected INSERT");
        consume(TokenType.INTO, "Expected INTO");
        String tableName = parseIdentifierName("Expected table name");
        List<String> columns = new ArrayList<>();
        if (match(TokenType.LPAREN)) {
            if (!check(TokenType.RPAREN)) {
                do {
                    columns.add(parseIdentifierName("Expected column name"));
                } while (match(TokenType.COMMA));
            }
            consume(TokenType.RPAREN, "Expected ')' after column list");
        }
        consume(TokenType.VALUES, "Expected VALUES");
        consume(TokenType.LPAREN, "Expected '(' before VALUES list");
        List<Expression> values = new ArrayList<>();
        if (!check(TokenType.RPAREN)) {
            do {
                values.add(parseExpression());
            } while (match(TokenType.COMMA));
        }
        consume(TokenType.RPAREN, "Expected ')' after VALUES list");
        return new InsertStmt(tableName, columns, values, pos(insert));
    }

    private UpdateStmt parseUpdateStatement() {
        Token update = consume(TokenType.UPDATE, "Expected UPDATE");
        String tableName = parseIdentifierName("Expected table name");
        consume(TokenType.SET, "Expected SET");
        List<AssignItem> assignments = new ArrayList<>();
        do {
            Token colTok = consumeIdentifierLike("Expected column name");
            consume(TokenType.EQ, "Expected '=' in assignment");
            Expression value = parseExpression();
            assignments.add(new AssignItem(identifierValue(colTok), value, pos(colTok)));
        } while (match(TokenType.COMMA));
        Expression where = null;
        if (match(TokenType.WHERE)) {
            where = parseExpression();
        }
        return new UpdateStmt(tableName, assignments, where, pos(update));
    }

    private DeleteStmt parseDeleteStatement() {
        Token delete = consume(TokenType.DELETE, "Expected DELETE");
        if (match(TokenType.FROM)) {
            // optional FROM
        }
        String tableName = parseIdentifierName("Expected table name");
        Expression where = null;
        if (match(TokenType.WHERE)) {
            where = parseExpression();
        }
        return new DeleteStmt(tableName, where, pos(delete));
    }

    // ---------------- SELECT ----------------

    private SelectStmt parseSelectStatement() {
        Token selectTok = consume(TokenType.SELECT, "Expected SELECT");
        List<SelectItem> items = new ArrayList<>();
        do {
            items.add(parseSelectItem());
        } while (match(TokenType.COMMA));

        List<String> intoVars = new ArrayList<>();
        if (match(TokenType.INTO)) {
            do {
                intoVars.add(parseIdentifierName("Expected variable name in INTO clause"));
            } while (match(TokenType.COMMA));
        }

        TableRef from = null;
        List<JoinClause> joins = new ArrayList<>();
        if (match(TokenType.FROM)) {
            from = parseTableRef();
            while (match(TokenType.INNER)) {
                consume(TokenType.JOIN, "Expected JOIN after INNER");
                TableRef joinTable = parseTableRef();
                consume(TokenType.ON, "Expected ON in JOIN clause");
                Expression on = parseExpression();
                joins.add(new JoinClause(JoinClause.JoinType.INNER, joinTable, on, joinTable.pos()));
            }
        }

        Expression where = null;
        if (match(TokenType.WHERE)) {
            where = parseExpression();
        }

        List<OrderByItem> orderBy = new ArrayList<>();
        if (match(TokenType.ORDER)) {
            consume(TokenType.BY, "Expected BY after ORDER");
            do {
                Expression expr = parseExpression();
                boolean asc = true;
                if (match(TokenType.ASC)) {
                    asc = true;
                } else if (match(TokenType.DESC)) {
                    asc = false;
                }
                orderBy.add(new OrderByItem(expr, asc, pos(selectTok)));
            } while (match(TokenType.COMMA));
        }

        return new SelectStmt(items, intoVars, from, joins, where, orderBy, pos(selectTok));
    }

    private SelectItem parseSelectItem() {
        if (match(TokenType.STAR)) {
            return new SelectItem.AllColumns(pos(previous()));
        }
        // qualified.*
        if (check(TokenType.IDENTIFIER) && checkNext(TokenType.DOT) && checkNextNext(TokenType.STAR)) {
            Token qualifier = advance(); // identifier
            advance(); // dot
            Token star = advance(); // star
            return new SelectItem.QualifiedAllColumns(identifierValue(qualifier), pos(star));
        }
        Expression expr = parseExpression();
        String alias = null;
        if (match(TokenType.AS)) {
            alias = parseIdentifierName("Expected alias after AS");
        } else if (canStartIdentifierAlias()) {
            // alias without AS (but avoid keywords that start clauses)
            alias = parseIdentifierName("Expected alias");
        }
        return new SelectItem.ExpressionItem(expr, alias);
    }

    private boolean canStartIdentifierAlias() {
        if (!check(TokenType.IDENTIFIER)) return false;
        // avoid clause keywords that could appear as identifier tokens in this position
        String upper = peek().lexeme().toUpperCase(Locale.ROOT);
        return !upper.equals("FROM") && !upper.equals("WHERE") && !upper.equals("ORDER")
                && !upper.equals("INNER") && !upper.equals("JOIN") && !upper.equals("INTO")
                && !upper.equals("ON") && !upper.equals("SET") && !upper.equals("VALUES")
                && !upper.equals("WHEN") && !upper.equals("THEN") && !upper.equals("END")
                && !upper.equals("ELSE") && !upper.equals("ELSIF") && !upper.equals("LOOP");
    }

    private TableRef parseTableRef() {
        Token nameTok = consumeIdentifierLike("Expected table name");
        String tableName = identifierValue(nameTok);
        String alias = null;
        if (match(TokenType.AS)) {
            alias = parseIdentifierName("Expected table alias");
        } else if (check(TokenType.IDENTIFIER) && !isClauseKeyword(peek())) {
            alias = parseIdentifierName("Expected table alias");
        }
        return new TableRef(tableName, alias, pos(nameTok));
    }

    private boolean isClauseKeyword(Token token) {
        return switch (token.type()) {
            case WHERE, ORDER, INNER, JOIN, ON, SET, VALUES, INTO, WHEN, THEN, END, ELSE, ELSIF, LOOP -> true;
            default -> false;
        };
    }

    // ---------------- PL/SQL BLOCK ----------------

    private PlsqlBlock parsePlsqlBlock() {
        Token start = peek();
        List<PlsqlDeclaration> declarations = new ArrayList<>();
        if (match(TokenType.DECLARE)) {
            while (!check(TokenType.BEGIN) && !isAtEnd()) {
                declarations.add(parseDeclaration());
            }
        }
        consume(TokenType.BEGIN, "Expected BEGIN");
        List<PlsqlStatement> body = parsePlsqlStatementList(TokenType.END, TokenType.EXCEPTION);
        List<ExceptionHandler> handlers = new ArrayList<>();
        if (match(TokenType.EXCEPTION)) {
            while (!check(TokenType.END) && !isAtEnd()) {
                handlers.add(parseExceptionHandler());
            }
        }
        consume(TokenType.END, "Expected END");
        if (check(TokenType.IDENTIFIER)) {
            advance(); // optional end label
        }
        // semicolon consumed by caller when appropriate
        return new PlsqlBlock(null, declarations, body, handlers, pos(start));
    }

    private PlsqlDeclaration parseDeclaration() {
        if (check(TokenType.CURSOR)) {
            return parseCursorDeclaration();
        }
        return parseVariableDeclaration();
    }

    private PlsqlDeclaration.CursorDecl parseCursorDeclaration() {
        Token cursorTok = consume(TokenType.CURSOR, "Expected CURSOR");
        String name = parseIdentifierName("Expected cursor name");
        consume(TokenType.IS, "Expected IS in cursor declaration");
        SelectStmt query = parseSelectStatement();
        consume(TokenType.SEMICOLON, "Expected ';' after cursor declaration");
        return new PlsqlDeclaration.CursorDecl(name, query, pos(cursorTok));
    }

    private PlsqlDeclaration.VariableDecl parseVariableDeclaration() {
        Token nameTok = consumeIdentifierLike("Expected variable name");
        String name = identifierValue(nameTok);
        boolean constant = false;
        if (match(TokenType.CONSTANT)) {
            constant = true;
        }
        DataType type = null;
        Integer length = null;
        String typeAnchor = null;
        if (isTypeAnchorAhead()) {
            typeAnchor = parseTypeAnchor();
        } else {
            type = parseDataType();
            if (match(TokenType.LPAREN)) {
                Token len = consume(TokenType.NUMBER_LITERAL, "Expected length");
                length = parseInteger(len);
                consume(TokenType.RPAREN, "Expected ')' after length");
            }
        }
        boolean notNull = false;
        if (match(TokenType.NOT)) {
            consume(TokenType.NULL, "Expected NULL after NOT");
            notNull = true;
        }
        Expression defaultValue = null;
        if (match(TokenType.ASSIGN) || match(TokenType.DEFAULT)) {
            defaultValue = parseExpression();
        }
        consume(TokenType.SEMICOLON, "Expected ';' after variable declaration");
        return new PlsqlDeclaration.VariableDecl(name, type, length, typeAnchor, constant, defaultValue, notNull, pos(nameTok));
    }

    private boolean isTypeAnchorAhead() {
        // identifier%TYPE or identifier.identifier%TYPE
        if (!check(TokenType.IDENTIFIER)) return false;
        if (checkNext(TokenType.PERCENT)) return true;
        return checkNext(TokenType.DOT) && checkNextNext(TokenType.IDENTIFIER) && checkNextNextNext(TokenType.PERCENT);
    }

    private String parseTypeAnchor() {
        String first = parseIdentifierName("Expected identifier for %TYPE anchor");
        StringBuilder sb = new StringBuilder(first);
        if (match(TokenType.DOT)) {
            sb.append('.').append(parseIdentifierName("Expected identifier after '.' in %TYPE anchor"));
        }
        consume(TokenType.PERCENT, "Expected '%' in type anchor");
        consume(TokenType.TYPE, "Expected TYPE after '%'");
        return sb.toString();
    }

    private ExceptionHandler parseExceptionHandler() {
        Token whenTok = consume(TokenType.WHEN, "Expected WHEN");
        String exName;
        if (match(TokenType.NO_DATA_FOUND)) exName = "NO_DATA_FOUND";
        else if (match(TokenType.TOO_MANY_ROWS)) exName = "TOO_MANY_ROWS";
        else if (match(TokenType.ZERO_DIVIDE)) exName = "ZERO_DIVIDE";
        else if (match(TokenType.OTHERS)) exName = "OTHERS";
        else exName = parseIdentifierName("Expected exception name");
        consume(TokenType.THEN, "Expected THEN in exception handler");
        List<PlsqlStatement> stmts = parsePlsqlStatementList(TokenType.END, TokenType.WHEN);
        return new ExceptionHandler(exName, stmts, pos(whenTok));
    }

    private List<PlsqlStatement> parsePlsqlStatementList(TokenType... terminators) {
        List<PlsqlStatement> list = new ArrayList<>();
        while (!isAtEnd() && !checkAny(terminators)) {
            list.add(parsePlsqlStatement());
        }
        return list;
    }

    private PlsqlStatement parsePlsqlStatement() {
        if (check(TokenType.NULL) && checkNext(TokenType.SEMICOLON)) {
            Token t = advance();
            consume(TokenType.SEMICOLON, "Expected ';' after NULL");
            return new NullStmt(pos(t));
        }
        if (check(TokenType.BEGIN) || check(TokenType.DECLARE)) {
            Token start = peek();
            PlsqlBlock block = parsePlsqlBlock();
            consume(TokenType.SEMICOLON, "Expected ';' after nested block END");
            return new NestedBlockStmt(block, pos(start));
        }
        if (check(TokenType.IF)) return parseIfStatement();
        if (check(TokenType.LOOP)) return parseLoopStatement();
        if (check(TokenType.WHILE)) return parseWhileStatement();
        if (check(TokenType.FOR)) return parseForStatement();
        if (check(TokenType.EXIT)) return parseExitWhenStatement();
        if (check(TokenType.RETURN)) return parseReturnStatement();
        if (check(TokenType.OPEN)) return parseOpenCursorStatement();
        if (check(TokenType.FETCH)) return parseFetchCursorStatement();
        if (check(TokenType.CLOSE)) return parseCloseCursorStatement();
        if (isSqlStartInPlsql()) {
            Token start = peek();
            SqlStatement sql = parseSqlStatement();
            consume(TokenType.SEMICOLON, "Expected ';' after SQL statement in PL/SQL block");
            if (sql instanceof SelectStmt select && !select.isSelectInto()) {
                throw error(start, "SELECT inside PL/SQL must use INTO");
            }
            return new SqlExecStmt(sql, pos(start));
        }
        // assignment or procedure call
        return parseAssignmentOrProcedureCall();
    }

    private boolean isSqlStartInPlsql() {
        return check(TokenType.SELECT) || check(TokenType.INSERT) || check(TokenType.UPDATE) || check(TokenType.DELETE);
    }

    private PlsqlStatement parseIfStatement() {
        Token ifTok = consume(TokenType.IF, "Expected IF");
        Expression condition = parseExpression();
        consume(TokenType.THEN, "Expected THEN");
        List<PlsqlStatement> thenBranch = parsePlsqlStatementList(TokenType.ELSIF, TokenType.ELSE, TokenType.END);
        List<IfStmt.ElsifBranch> elsifBranches = new ArrayList<>();
        while (match(TokenType.ELSIF)) {
            Expression elsifCond = parseExpression();
            consume(TokenType.THEN, "Expected THEN after ELSIF condition");
            List<PlsqlStatement> elsifBody = parsePlsqlStatementList(TokenType.ELSIF, TokenType.ELSE, TokenType.END);
            elsifBranches.add(new IfStmt.ElsifBranch(elsifCond, elsifBody));
        }
        List<PlsqlStatement> elseBranch = new ArrayList<>();
        if (match(TokenType.ELSE)) {
            elseBranch = parsePlsqlStatementList(TokenType.END);
        }
        consume(TokenType.END, "Expected END IF");
        consume(TokenType.IF, "Expected IF after END");
        consume(TokenType.SEMICOLON, "Expected ';' after END IF");
        return new IfStmt(condition, thenBranch, elsifBranches, elseBranch, pos(ifTok));
    }

    private PlsqlStatement parseLoopStatement() {
        Token loopTok = consume(TokenType.LOOP, "Expected LOOP");
        List<PlsqlStatement> body = parsePlsqlStatementList(TokenType.END);
        consume(TokenType.END, "Expected END LOOP");
        consume(TokenType.LOOP, "Expected LOOP after END");
        consume(TokenType.SEMICOLON, "Expected ';' after END LOOP");
        return new LoopStmt(body, pos(loopTok));
    }

    private PlsqlStatement parseWhileStatement() {
        Token whileTok = consume(TokenType.WHILE, "Expected WHILE");
        Expression condition = parseExpression();
        consume(TokenType.LOOP, "Expected LOOP");
        List<PlsqlStatement> body = parsePlsqlStatementList(TokenType.END);
        consume(TokenType.END, "Expected END LOOP");
        consume(TokenType.LOOP, "Expected LOOP after END");
        consume(TokenType.SEMICOLON, "Expected ';' after END LOOP");
        return new WhileStmt(condition, body, pos(whileTok));
    }

    private PlsqlStatement parseForStatement() {
        Token forTok = consume(TokenType.FOR, "Expected FOR");
        String var = parseIdentifierName("Expected loop variable name");
        consume(TokenType.IN, "Expected IN");
        boolean reverse = match(TokenType.REVERSE);
        Expression lower = parseExpression();
        consume(TokenType.DOT_DOT, "Expected '..' in FOR range");
        Expression upper = parseExpression();
        consume(TokenType.LOOP, "Expected LOOP");
        List<PlsqlStatement> body = parsePlsqlStatementList(TokenType.END);
        consume(TokenType.END, "Expected END LOOP");
        consume(TokenType.LOOP, "Expected LOOP after END");
        consume(TokenType.SEMICOLON, "Expected ';' after END LOOP");
        return new ForStmt(var, lower, upper, reverse, body, pos(forTok));
    }

    private PlsqlStatement parseExitWhenStatement() {
        Token exitTok = consume(TokenType.EXIT, "Expected EXIT");
        consume(TokenType.WHEN, "Expected WHEN after EXIT");
        Expression condition = parseExpression();
        consume(TokenType.SEMICOLON, "Expected ';' after EXIT WHEN");
        return new ExitWhenStmt(condition, pos(exitTok));
    }

    private PlsqlStatement parseReturnStatement() {
        Token retTok = consume(TokenType.RETURN, "Expected RETURN");
        Expression value = null;
        if (!check(TokenType.SEMICOLON)) {
            value = parseExpression();
        }
        consume(TokenType.SEMICOLON, "Expected ';' after RETURN");
        return new ReturnStmt(value, pos(retTok));
    }

    private PlsqlStatement parseOpenCursorStatement() {
        Token t = consume(TokenType.OPEN, "Expected OPEN");
        String name = parseIdentifierName("Expected cursor name");
        consume(TokenType.SEMICOLON, "Expected ';' after OPEN");
        return new OpenCursorStmt(name, pos(t));
    }

    private PlsqlStatement parseFetchCursorStatement() {
        Token t = consume(TokenType.FETCH, "Expected FETCH");
        String name = parseIdentifierName("Expected cursor name");
        consume(TokenType.INTO, "Expected INTO in FETCH");
        List<String> targets = new ArrayList<>();
        do {
            targets.add(parseIdentifierName("Expected target variable"));
        } while (match(TokenType.COMMA));
        consume(TokenType.SEMICOLON, "Expected ';' after FETCH");
        return new FetchCursorStmt(name, targets, pos(t));
    }

    private PlsqlStatement parseCloseCursorStatement() {
        Token t = consume(TokenType.CLOSE, "Expected CLOSE");
        String name = parseIdentifierName("Expected cursor name");
        consume(TokenType.SEMICOLON, "Expected ';' after CLOSE");
        return new CloseCursorStmt(name, pos(t));
    }

    private PlsqlStatement parseAssignmentOrProcedureCall() {
        Token start = peek();
        List<String> nameParts = parseQualifiedNameParts("Expected identifier");
        if (match(TokenType.ASSIGN)) {
            if (nameParts.size() != 1) {
                throw error(start, "Assignment target must be a simple variable name");
            }
            Expression value = parseExpression();
            consume(TokenType.SEMICOLON, "Expected ';' after assignment");
            return new AssignmentStmt(nameParts.get(0), value, pos(start));
        }
        if (match(TokenType.LPAREN)) {
            List<Expression> args = new ArrayList<>();
            if (!check(TokenType.RPAREN)) {
                do {
                    args.add(parseExpression());
                } while (match(TokenType.COMMA));
            }
            consume(TokenType.RPAREN, "Expected ')' after procedure arguments");
            consume(TokenType.SEMICOLON, "Expected ';' after procedure call");
            return new ProcedureCallStmt(nameParts, args, pos(start));
        }
        throw error(start, "Expected ':=' or procedure call after identifier");
    }
    // ---------------- CREATE PROCEDURE / FUNCTION / JAVA SOURCE ----------------

    private boolean looksLikeCreateProcedure() {
        int i = current;
        if (!isAt(i, TokenType.CREATE)) return false;
        i++;
        if (isAt(i, TokenType.OR)) { i++; if (!isAt(i, TokenType.REPLACE)) return false; i++; }
        return isAt(i, TokenType.PROCEDURE);
    }

    private boolean looksLikeCreateFunction() {
        int i = current;
        if (!isAt(i, TokenType.CREATE)) return false;
        i++;
        if (isAt(i, TokenType.OR)) { i++; if (!isAt(i, TokenType.REPLACE)) return false; i++; }
        return isAt(i, TokenType.FUNCTION);
    }

    private boolean looksLikeCreateJavaSource() {
        int i = current;
        if (!isAt(i, TokenType.CREATE)) return false;
        i++;
        if (isAt(i, TokenType.OR)) { i++; if (!isAt(i, TokenType.REPLACE)) return false; i++; }
        if (isAt(i, TokenType.AND)) { i++; if (!isAt(i, TokenType.COMPILE)) return false; i++; }
        return isAt(i, TokenType.JAVA) && isAt(i + 1, TokenType.SOURCE);
    }

    private CreateProcedureStmt parseCreateProcedure() {
        Token create = consume(TokenType.CREATE, "Expected CREATE");
        boolean orReplace = matchOrReplace();
        consume(TokenType.PROCEDURE, "Expected PROCEDURE");
        String name = parseIdentifierName("Expected procedure name");
        List<ParameterDef> params = parseOptionalParameters();
        consumeAsOrIs();
        SubprogramBody body = parseSubprogramBody();
        return new CreateProcedureStmt(orReplace, name, params, body, pos(create));
    }

    private CreateFunctionStmt parseCreateFunction() {
        Token create = consume(TokenType.CREATE, "Expected CREATE");
        boolean orReplace = matchOrReplace();
        consume(TokenType.FUNCTION, "Expected FUNCTION");
        String name = parseIdentifierName("Expected function name");
        List<ParameterDef> params = parseOptionalParameters();
        consume(TokenType.RETURN, "Expected RETURN");
        DataType returnType = parseDataType();
        Integer returnLength = null;
        if (match(TokenType.LPAREN)) {
            Token len = consume(TokenType.NUMBER_LITERAL, "Expected return type length");
            returnLength = parseInteger(len);
            consume(TokenType.RPAREN, "Expected ')' after return type length");
        }
        consumeAsOrIs();
        SubprogramBody body = parseSubprogramBody();
        return new CreateFunctionStmt(orReplace, name, params, returnType, returnLength, body, pos(create));
    }

    private boolean matchOrReplace() {
        if (match(TokenType.OR)) {
            consume(TokenType.REPLACE, "Expected REPLACE after OR");
            return true;
        }
        return false;
    }

    private void consumeAsOrIs() {
        if (match(TokenType.AS) || match(TokenType.IS)) {
            return;
        }
        throw error(peek(), "Expected AS or IS");
    }

    private List<ParameterDef> parseOptionalParameters() {
        List<ParameterDef> params = new ArrayList<>();
        if (match(TokenType.LPAREN)) {
            if (!check(TokenType.RPAREN)) {
                do {
                    params.add(parseParameterDef());
                } while (match(TokenType.COMMA));
            }
            consume(TokenType.RPAREN, "Expected ')' after parameters");
        }
        return params;
    }

    private ParameterDef parseParameterDef() {
        String name = parseIdentifierName("Expected parameter name");
        ParameterDef.ParameterMode mode = ParameterDef.ParameterMode.IN;
        if (match(TokenType.IN)) {
            if (match(TokenType.OUT)) {
                mode = ParameterDef.ParameterMode.IN_OUT;
            } else {
                mode = ParameterDef.ParameterMode.IN;
            }
        } else if (match(TokenType.OUT)) {
            mode = ParameterDef.ParameterMode.OUT;
        }
        DataType type = null;
        Integer length = null;
        String typeAnchor = null;
        if (isTypeAnchorAhead()) {
            typeAnchor = parseTypeAnchor();
        } else {
            type = parseDataType();
            if (match(TokenType.LPAREN)) {
                Token len = consume(TokenType.NUMBER_LITERAL, "Expected parameter length");
                length = parseInteger(len);
                consume(TokenType.RPAREN, "Expected ')' after parameter length");
            }
        }
        return new ParameterDef(name, mode, type, length, typeAnchor);
    }

    private SubprogramBody parseSubprogramBody() {
        if (match(TokenType.LANGUAGE)) {
            consume(TokenType.JAVA, "Expected JAVA after LANGUAGE");
            consume(TokenType.NAME, "Expected NAME after LANGUAGE JAVA");
            Token nameTok = consume(TokenType.STRING_LITERAL, "Expected Java call spec string");
            return new SubprogramBody.JavaCallSpecBody((String) nameTok.literal(), pos(nameTok));
        }
        PlsqlBlock block = parsePlsqlBlock();
        return new SubprogramBody.PlsqlBody(block);
    }

    private CreateJavaSourceStmt parseCreateJavaSource() {
        Token create = consume(TokenType.CREATE, "Expected CREATE");
        boolean orReplace = matchOrReplace();
        if (match(TokenType.AND)) {
            consume(TokenType.COMPILE, "Expected COMPILE after AND");
        }
        consume(TokenType.JAVA, "Expected JAVA");
        consume(TokenType.SOURCE, "Expected SOURCE");
        consume(TokenType.NAMED, "Expected NAMED");
        Token nameTok = consumeStringOrIdentifier("Expected Java source name string or identifier");
        consume(TokenType.AS, "Expected AS before Java source");
        Token sourceTok = consume(TokenType.STRING_LITERAL, "Expected Java source string");
        return new CreateJavaSourceStmt(orReplace, stringTokenValue(nameTok), (String) sourceTok.literal(), pos(create));
    }

    // ---------------- Expressions ----------------

    private Expression parseExpression() {
        return parseOr();
    }

    private Expression parseOr() {
        Expression expr = parseAnd();
        while (match(TokenType.OR)) {
            Token op = previous();
            Expression right = parseAnd();
            expr = new Expression.BinaryExpr(expr, Expression.BinaryOperator.OR, right, pos(op));
        }
        return expr;
    }

    private Expression parseAnd() {
        Expression expr = parseNot();
        while (match(TokenType.AND)) {
            Token op = previous();
            Expression right = parseNot();
            expr = new Expression.BinaryExpr(expr, Expression.BinaryOperator.AND, right, pos(op));
        }
        return expr;
    }

    private Expression parseNot() {
        if (match(TokenType.NOT)) {
            Token op = previous();
            Expression right = parseNot();
            return new Expression.UnaryExpr(Expression.UnaryOperator.NOT, right, pos(op));
        }
        return parseComparison();
    }

    private Expression parseComparison() {
        Expression expr = parseAdditive();
        if (match(TokenType.EQ, TokenType.NEQ, TokenType.LT, TokenType.LTE, TokenType.GT, TokenType.GTE)) {
            Token op = previous();
            Expression right = parseAdditive();
            Expression.BinaryOperator bop = switch (op.type()) {
                case EQ -> Expression.BinaryOperator.EQ;
                case NEQ -> Expression.BinaryOperator.NEQ;
                case LT -> Expression.BinaryOperator.LT;
                case LTE -> Expression.BinaryOperator.LTE;
                case GT -> Expression.BinaryOperator.GT;
                case GTE -> Expression.BinaryOperator.GTE;
                default -> throw error(op, "Unknown comparison operator");
            };
            return new Expression.BinaryExpr(expr, bop, right, pos(op));
        }
        if (match(TokenType.IS)) {
            boolean negated = match(TokenType.NOT);
            consume(TokenType.NULL, "Expected NULL after IS");
            return new Expression.IsNullExpr(expr, negated, pos(previous()));
        }
        return expr;
    }

    private Expression parseAdditive() {
        Expression expr = parseMultiplicative();
        while (match(TokenType.PLUS, TokenType.MINUS, TokenType.CONCAT)) {
            Token op = previous();
            Expression right = parseMultiplicative();
            Expression.BinaryOperator bop = switch (op.type()) {
                case PLUS -> Expression.BinaryOperator.ADD;
                case MINUS -> Expression.BinaryOperator.SUBTRACT;
                case CONCAT -> Expression.BinaryOperator.CONCAT;
                default -> throw error(op, "Unknown additive operator");
            };
            expr = new Expression.BinaryExpr(expr, bop, right, pos(op));
        }
        return expr;
    }

    private Expression parseMultiplicative() {
        Expression expr = parseUnary();
        while (match(TokenType.STAR, TokenType.SLASH)) {
            Token op = previous();
            // avoid consuming '/' as division when it's a script terminator on a new line by itself
            // (parser context already prevents this in statement positions; in expressions it's division)
            Expression right = parseUnary();
            Expression.BinaryOperator bop = op.type() == TokenType.STAR ? Expression.BinaryOperator.MULTIPLY : Expression.BinaryOperator.DIVIDE;
            expr = new Expression.BinaryExpr(expr, bop, right, pos(op));
        }
        return expr;
    }

    private Expression parseUnary() {
        if (match(TokenType.MINUS)) {
            Token op = previous();
            return new Expression.UnaryExpr(Expression.UnaryOperator.NEGATE, parseUnary(), pos(op));
        }
        if (match(TokenType.PLUS)) {
            Token op = previous();
            return new Expression.UnaryExpr(Expression.UnaryOperator.PLUS, parseUnary(), pos(op));
        }
        return parsePrimary();
    }

    private Expression parsePrimary() {
        if (match(TokenType.NUMBER_LITERAL)) {
            Token t = previous();
            return new Expression.LiteralExpr(Value.number(new BigDecimal((String) t.literal())), pos(t));
        }
        if (match(TokenType.STRING_LITERAL)) {
            Token t = previous();
            return new Expression.LiteralExpr(Value.varchar2((String) t.literal()), pos(t));
        }
        if (match(TokenType.TRUE)) {
            Token t = previous();
            return new Expression.LiteralExpr(Value.bool(true), pos(t));
        }
        if (match(TokenType.FALSE)) {
            Token t = previous();
            return new Expression.LiteralExpr(Value.bool(false), pos(t));
        }
        if (match(TokenType.NULL)) {
            Token t = previous();
            return new Expression.LiteralExpr(Value.nullValue(), pos(t));
        }
        if (match(TokenType.LPAREN)) {
            Expression expr = parseExpression();
            consume(TokenType.RPAREN, "Expected ')' after expression");
            return expr;
        }
        if (checkIdentifierLike()) {
            return parseIdentifierOrFunctionOrCursorAttribute();
        }
        throw error(peek(), "Expected expression");
    }

    private Expression parseIdentifierOrFunctionOrCursorAttribute() {
        Token first = consumeIdentifierLike("Expected identifier");
        String firstName = identifierValue(first);

        // Cursor attribute: name%FOUND / name%NOTFOUND
        if (match(TokenType.PERCENT)) {
            Token attrTok = consumeIdentifierLike("Expected cursor attribute name after '%'");
            String attr = identifierValue(attrTok).toUpperCase(Locale.ROOT);
            if ("FOUND".equals(attr)) {
                return new Expression.CursorAttributeExpr(firstName, Expression.CursorAttribute.FOUND, pos(first));
            }
            if ("NOTFOUND".equals(attr)) {
                return new Expression.CursorAttributeExpr(firstName, Expression.CursorAttribute.NOTFOUND, pos(first));
            }
            throw error(attrTok, "Expected cursor attribute FOUND or NOTFOUND after '%'");
        }

        if (match(TokenType.DOT)) {
            Token second = consumeIdentifierLike("Expected identifier after '.'");
            String secondName = identifierValue(second);
            if (match(TokenType.LPAREN)) {
                List<Expression> args = parseFunctionArgs();
                consume(TokenType.RPAREN, "Expected ')' after function arguments");
                return new Expression.FunctionCallExpr(List.of(firstName, secondName), args, false, pos(first));
            }
            return new Expression.QualifiedNameExpr(firstName, secondName, pos(first));
        }

        if (match(TokenType.LPAREN)) {
            List<Expression> args = parseFunctionArgs();
            consume(TokenType.RPAREN, "Expected ')' after function arguments");
            return new Expression.FunctionCallExpr(List.of(firstName), args, false, pos(first));
        }

        return new Expression.IdentifierExpr(firstName, pos(first));
    }

    private List<Expression> parseFunctionArgs() {
        List<Expression> args = new ArrayList<>();
        if (check(TokenType.RPAREN)) {
            return args;
        }
        // DISTINCT not fully supported semantically but parseable
        if (match(TokenType.DISTINCT)) {
            // ignore for now; represent by leaving marker not needed
        }
        do {
            args.add(parseExpression());
        } while (match(TokenType.COMMA));
        return args;
    }

    // ---------------- Helpers ----------------

    private DataType parseDataType() {
        Token t = advance();
        return switch (t.type()) {
            case IDENTIFIER -> DataType.fromSqlName(t.lexeme());
            default -> {
                // allow keywords that might be used as type names in some forms
                String name = t.lexeme();
                try {
                    yield DataType.fromSqlName(name);
                } catch (DatabaseException e) {
                    throw error(t, "Expected data type but got " + t.lexeme());
                }
            }
        };
    }

    private List<String> parseQualifiedNameParts(String message) {
        List<String> parts = new ArrayList<>();
        parts.add(parseIdentifierName(message));
        while (match(TokenType.DOT)) {
            // don't consume if next is '*' in select context; caller handles, but here we only use for names
            parts.add(parseIdentifierName("Expected identifier after '.'"));
        }
        return parts;
    }

    private String parseIdentifierName(String message) {
        Token t = consumeIdentifierLike(message);
        return identifierValue(t);
    }

    private String identifierValue(Token token) {
        if (token.literal() != null && token.type() == TokenType.IDENTIFIER) {
            return token.literal(); // preserves quoted identifier value or original identifier text
        }
        return token.lexeme();
    }

    private String stringTokenValue(Token token) {
        if (token.type() == TokenType.STRING_LITERAL) {
            return (String) token.literal();
        }
        return identifierValue(token);
    }

    private Token consumeStringOrIdentifier(String message) {
        if (check(TokenType.STRING_LITERAL) || checkIdentifierLike()) {
            return advance();
        }
        throw error(peek(), message);
    }

    private Token consumeIdentifierLike(String message) {
        if (checkIdentifierLike()) return advance();
        throw error(peek(), message);
    }

    private boolean checkIdentifierLike() {
        if (isAtEnd()) return false;
        return switch (peek().type()) {
            case IDENTIFIER, NAME, TYPE, SOURCE, JAVA, REPLACE, COMPILE, LANGUAGE, NAMED, PROCEDURE, FUNCTION -> true;
            default -> false;
        };
    }

    private int parseInteger(Token token) {
        try {
            return Integer.parseInt(token.lexeme());
        } catch (NumberFormatException e) {
            throw error(token, "Expected integer literal");
        }
    }

    private void consumeStatementSemicolon() {
        if (match(TokenType.SEMICOLON)) return;
        // allow EOF as end of single statement
        if (isAtEnd()) return;
        // allow slash terminator in some contexts
        if (isSlashTerminator()) return;
        throw error(peek(), "Expected ';' after statement");
    }

    private void consumeOptionalStatementTerminatorAfterBlock() {
        if (match(TokenType.SEMICOLON)) return;
        if (isSlashTerminator()) { advance(); return; }
        if (isAtEnd()) return;
        // tolerate missing terminator if next is a new statement start
    }

    private boolean isSlashTerminator() {
        return check(TokenType.SLASH);
    }

    private boolean checkSequence(TokenType... types) {
        for (int i = 0; i < types.length; i++) {
            if (!isAt(current + i, types[i])) return false;
        }
        return true;
    }

    private boolean isAt(int index, TokenType type) {
        if (index < 0 || index >= tokens.size()) return false;
        return tokens.get(index).type() == type;
    }

    private boolean checkNextNextNext(TokenType type) {
        return isAt(current + 3, type);
    }

    private boolean match(TokenType... types) {
        for (TokenType type : types) {
            if (check(type)) {
                advance();
                return true;
            }
        }
        return false;
    }

    private Token consume(TokenType type, String message) {
        if (check(type)) return advance();
        throw error(peek(), message);
    }

    private boolean check(TokenType type) {
        if (isAtEnd()) return type == TokenType.EOF;
        return peek().type() == type;
    }

    private boolean checkAny(TokenType... types) {
        for (TokenType type : types) {
            if (check(type)) return true;
        }
        return false;
    }

    private boolean checkNext(TokenType type) {
        return isAt(current + 1, type);
    }

    private boolean checkNextNext(TokenType type) {
        return isAt(current + 2, type);
    }

    private Token advance() {
        if (!isAtEnd()) current++;
        return previous();
    }

    private boolean isAtEnd() {
        return peek().type() == TokenType.EOF;
    }

    private Token peek() {
        return tokens.get(current);
    }

    private Token previous() {
        return tokens.get(current - 1);
    }

    private static SourcePos pos(Token token) {
        return new SourcePos(token.line(), token.column());
    }

    private static SourcePos pos(int line, int column) {
        return new SourcePos(line, column);
    }

    private static DatabaseException error(Token token, String message) {
        return DatabaseException.syntax(message + " at '" + token.lexeme() + "'", token.line(), token.column());
    }
}
