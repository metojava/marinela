package com.plsqldb.parser;

import com.plsqldb.common.DatabaseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class Lexer {
    private static final Map<String, TokenType> KEYWORDS = new HashMap<>();

    static {
        KEYWORDS.put("CREATE", TokenType.CREATE);
        KEYWORDS.put("OR", TokenType.OR);
        KEYWORDS.put("REPLACE", TokenType.REPLACE);
        KEYWORDS.put("AND", TokenType.AND);
        KEYWORDS.put("COMPILE", TokenType.COMPILE);
        KEYWORDS.put("JAVA", TokenType.JAVA);
        KEYWORDS.put("SOURCE", TokenType.SOURCE);
        KEYWORDS.put("NAMED", TokenType.NAMED);
        KEYWORDS.put("AS", TokenType.AS);
        KEYWORDS.put("LANGUAGE", TokenType.LANGUAGE);
        KEYWORDS.put("NAME", TokenType.NAME);
        KEYWORDS.put("TABLE", TokenType.TABLE);
        KEYWORDS.put("DROP", TokenType.DROP);
        KEYWORDS.put("IF", TokenType.IF);
        KEYWORDS.put("EXISTS", TokenType.EXISTS);
        KEYWORDS.put("INSERT", TokenType.INSERT);
        KEYWORDS.put("INTO", TokenType.INTO);
        KEYWORDS.put("VALUES", TokenType.VALUES);
        KEYWORDS.put("UPDATE", TokenType.UPDATE);
        KEYWORDS.put("SET", TokenType.SET);
        KEYWORDS.put("DELETE", TokenType.DELETE);
        KEYWORDS.put("FROM", TokenType.FROM);
        KEYWORDS.put("SELECT", TokenType.SELECT);
        KEYWORDS.put("WHERE", TokenType.WHERE);
        KEYWORDS.put("ORDER", TokenType.ORDER);
        KEYWORDS.put("BY", TokenType.BY);
        KEYWORDS.put("ASC", TokenType.ASC);
        KEYWORDS.put("DESC", TokenType.DESC);
        KEYWORDS.put("INNER", TokenType.INNER);
        KEYWORDS.put("JOIN", TokenType.JOIN);
        KEYWORDS.put("ON", TokenType.ON);
        KEYWORDS.put("NOT", TokenType.NOT);
        KEYWORDS.put("NULL", TokenType.NULL);
        KEYWORDS.put("TRUE", TokenType.TRUE);
        KEYWORDS.put("FALSE", TokenType.FALSE);
        KEYWORDS.put("DEFAULT", TokenType.DEFAULT);
        KEYWORDS.put("IS", TokenType.IS);
        KEYWORDS.put("DECLARE", TokenType.DECLARE);
        KEYWORDS.put("BEGIN", TokenType.BEGIN);
        KEYWORDS.put("END", TokenType.END);
        KEYWORDS.put("EXCEPTION", TokenType.EXCEPTION);
        KEYWORDS.put("WHEN", TokenType.WHEN);
        KEYWORDS.put("THEN", TokenType.THEN);
        KEYWORDS.put("ELSIF", TokenType.ELSIF);
        KEYWORDS.put("ELSE", TokenType.ELSE);
        KEYWORDS.put("LOOP", TokenType.LOOP);
        KEYWORDS.put("EXIT", TokenType.EXIT);
        KEYWORDS.put("WHILE", TokenType.WHILE);
        KEYWORDS.put("FOR", TokenType.FOR);
        KEYWORDS.put("IN", TokenType.IN);
        KEYWORDS.put("REVERSE", TokenType.REVERSE);
        KEYWORDS.put("RETURN", TokenType.RETURN);
        KEYWORDS.put("CURSOR", TokenType.CURSOR);
        KEYWORDS.put("OPEN", TokenType.OPEN);
        KEYWORDS.put("FETCH", TokenType.FETCH);
        KEYWORDS.put("CLOSE", TokenType.CLOSE);
        KEYWORDS.put("PROCEDURE", TokenType.PROCEDURE);
        KEYWORDS.put("FUNCTION", TokenType.FUNCTION);
        KEYWORDS.put("OUT", TokenType.OUT);
        KEYWORDS.put("CONSTANT", TokenType.CONSTANT);
        KEYWORDS.put("TYPE", TokenType.TYPE);
        KEYWORDS.put("NO_DATA_FOUND", TokenType.NO_DATA_FOUND);
        KEYWORDS.put("TOO_MANY_ROWS", TokenType.TOO_MANY_ROWS);
        KEYWORDS.put("ZERO_DIVIDE", TokenType.ZERO_DIVIDE);
        KEYWORDS.put("OTHERS", TokenType.OTHERS);
        KEYWORDS.put("DISTINCT", TokenType.DISTINCT);
        KEYWORDS.put("TRANSACTION", TokenType.TRANSACTION);
        KEYWORDS.put("COMMIT", TokenType.COMMIT);
        KEYWORDS.put("ROLLBACK", TokenType.ROLLBACK);
        KEYWORDS.put("SAVEPOINT", TokenType.SAVEPOINT);
        KEYWORDS.put("START", TokenType.START);
        KEYWORDS.put("TO", TokenType.TO);
    }

    private final String source;
    private final List<Token> tokens = new ArrayList<>();
    private int start = 0;
    private int current = 0;
    private int line = 1;
    private int column = 1;
    private int startLine = 1;
    private int startColumn = 1;

    public Lexer(String source) {
        this.source = source == null ? "" : source;
    }

    public List<Token> lex() {
        while (!isAtEnd()) {
            start = current;
            startLine = line;
            startColumn = column;
            scanToken();
        }
        tokens.add(new Token(TokenType.EOF, "", null, line, column));
        return tokens;
    }

    private void scanToken() {
        char c = advance();
        switch (c) {
            case '(' -> add(TokenType.LPAREN);
            case ')' -> add(TokenType.RPAREN);
            case ',' -> add(TokenType.COMMA);
            case ';' -> add(TokenType.SEMICOLON);
            case '+' -> add(TokenType.PLUS);
            case '*' -> add(TokenType.STAR);
            case '%' -> add(TokenType.PERCENT);
            case '=' -> add(TokenType.EQ);
            case '.' -> {
                if (match('.')) {
                    add(TokenType.DOT_DOT);
                } else {
                    add(TokenType.DOT);
                }
            }
            case ':' -> {
                if (match('=')) {
                    add(TokenType.ASSIGN);
                } else {
                    add(TokenType.COLON);
                }
            }
            case '|' -> {
                if (match('|')) {
                    add(TokenType.CONCAT);
                } else {
                    throw DatabaseException.syntax("Unexpected character '|'", startLine, startColumn);
                }
            }
            case '<' -> {
                if (match('>')) {
                    add(TokenType.NEQ);
                } else if (match('=')) {
                    add(TokenType.LTE);
                } else {
                    add(TokenType.LT);
                }
            }
            case '>' -> {
                if (match('=')) {
                    add(TokenType.GTE);
                } else {
                    add(TokenType.GT);
                }
            }
            case '!' -> {
                if (match('=')) {
                    add(TokenType.NEQ);
                } else {
                    throw DatabaseException.syntax("Unexpected character '!'", startLine, startColumn);
                }
            }
            case '-' -> {
                if (match('-')) {
                    lineComment();
                } else {
                    add(TokenType.MINUS);
                }
            }
            case '/' -> {
                if (match('*')) {
                    blockComment();
                } else {
                    add(TokenType.SLASH);
                }
            }
            case '\'' -> string();
            case '"' -> quotedIdentifier();
            case ' ', '\r', '\t', '\n' -> {
                // whitespace already consumed by advance() line/col tracking
            }
            default -> {
                if (isDigit(c)) {
                    number();
                } else if (isIdentifierStart(c)) {
                    identifier();
                } else {
                    throw DatabaseException.syntax("Unexpected character '" + c + "'", startLine, startColumn);
                }
            }
        }
    }

    private void lineComment() {
        while (!isAtEnd() && peek() != '\n') {
            advance();
        }
    }

    private void blockComment() {
        int depthLine = startLine;
        int depthColumn = startColumn;
        while (!isAtEnd()) {
            if (peek() == '*' && peekNext() == '/') {
                advance(); // *
                advance(); // /
                return;
            }
            advance();
        }
        throw DatabaseException.syntax("Unterminated block comment", depthLine, depthColumn);
    }

    private void string() {
        StringBuilder sb = new StringBuilder();
        while (!isAtEnd()) {
            char c = advance();
            if (c == '\'') {
                if (match('\'')) {
                    sb.append('\''); // escaped quote
                } else {
                    add(TokenType.STRING_LITERAL, sb.toString());
                    return;
                }
            } else {
                sb.append(c);
            }
        }
        throw DatabaseException.syntax("Unterminated string literal", startLine, startColumn);
    }

    private void quotedIdentifier() {
        StringBuilder sb = new StringBuilder();
        while (!isAtEnd()) {
            char c = advance();
            if (c == '"') {
                if (match('"')) {
                    sb.append('"');
                } else {
                    String value = sb.toString();
                    add(TokenType.IDENTIFIER, value);
                    return;
                }
            } else {
                sb.append(c);
            }
        }
        throw DatabaseException.syntax("Unterminated quoted identifier", startLine, startColumn);
    }

    private void number() {
        while (isDigit(peek())) {
            advance();
        }
        if (peek() == '.' && isDigit(peekNext())) {
            advance(); // dot
            while (isDigit(peek())) {
                advance();
            }
        }
        add(TokenType.NUMBER_LITERAL, source.substring(start, current));
    }

    private void identifier() {
        while (isIdentifierPart(peek())) {
            advance();
        }
        String text = source.substring(start, current);
        String upper = text.toUpperCase(Locale.ROOT);
        TokenType type = KEYWORDS.getOrDefault(upper, TokenType.IDENTIFIER);
        // For keywords, keep lexeme as original text; literal can be upper.
        add(type, type == TokenType.IDENTIFIER ? text : upper);
    }

    private boolean match(char expected) {
        if (isAtEnd()) return false;
        if (source.charAt(current) != expected) return false;
        advance();
        return true;
    }

    private char peek() {
        if (isAtEnd()) return '\0';
        return source.charAt(current);
    }

    private char peekNext() {
        if (current + 1 >= source.length()) return '\0';
        return source.charAt(current + 1);
    }

    private boolean isAtEnd() {
        return current >= source.length();
    }

    private char advance() {
        char c = source.charAt(current++);
        if (c == '\n') {
            line++;
            column = 1;
        } else {
            column++;
        }
        return c;
    }

    private void add(TokenType type) {
        add(type, null);
    }

    private void add(TokenType type, String literal) {
        String lexeme = source.substring(start, current);
        tokens.add(new Token(type, lexeme, literal, startLine, startColumn));
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isIdentifierStart(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || c == '_' || c == '$' || c == '#';
    }

    private static boolean isIdentifierPart(char c) {
        return isIdentifierStart(c) || isDigit(c);
    }
}
