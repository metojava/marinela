package com.plsqldb.cli;

import com.plsqldb.ast.Statement;
import com.plsqldb.common.DatabaseException;
import com.plsqldb.common.Value;
import com.plsqldb.engine.DatabaseEngine;
import com.plsqldb.engine.QueryResult;
import com.plsqldb.parser.Parser;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

public final class Repl {

    private final DatabaseEngine engine;
    private final BufferedReader reader;
    private final boolean interactive;

    public Repl(DatabaseEngine engine, BufferedReader reader, boolean interactive) {
        this.engine = engine;
        this.reader = reader;
        this.interactive = interactive;
    }

    public static void main(String[] args) throws Exception {
        Path dataDir = args.length > 0 ? Path.of(args[0]) : Path.of(".plsqldb-data");
        DatabaseEngine engine = new DatabaseEngine(dataDir);
        BufferedReader reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        boolean interactive = System.console() != null;
        new Repl(engine, reader, interactive).run();
    }

    public void run() throws IOException {
        println("PLSQLDB (Java 21) - lightweight SQL/PLSQL engine");
        println("Type 'help' for help, 'exit' to quit.");
        println("Data dir: " + engine.storageManager().dbFile().getParent().toAbsolutePath());
        println("");

        StringBuilder buffer = new StringBuilder();
        boolean inBlock = false;

        while (true) {
            String prompt = buffer.length() == 0 ? "sql> " : (inBlock ? "  -> " : "...> ");
            print(prompt);
            String line = reader.readLine();
            if (line == null) {
                // EOF
                String remaining = buffer.toString().trim();
                if (!remaining.isEmpty()) {
                    executeBuffer(remaining);
                }
                println("Bye.");
                return;
            }

            String trimmed = line.trim();
            if (buffer.length() == 0) {
                if (trimmed.isEmpty()) {
                    continue;
                }
                String upper = trimmed.toUpperCase(Locale.ROOT);
                if (upper.equals("EXIT") || upper.equals("QUIT") || upper.equals("EXIT;") || upper.equals("QUIT;")) {
                    println("Bye.");
                    return;
                }
                if (upper.equals("HELP") || upper.equals("HELP;")) {
                    printHelp();
                    continue;
                }
                if (upper.equals("CLEAR") || upper.equals("CLEAR;")) {
                    engine.dbmsOutput().clear();
                    println("DBMS_OUTPUT cleared.");
                    continue;
                }
                if (upper.equals("SHOW OUTPUT") || upper.equals("SHOW OUTPUT;")) {
                    printDbmsOutput();
                    continue;
                }
            }

            if (trimmed.equals("/")) {
                String source = buffer.toString();
                buffer.setLength(0);
                inBlock = false;
                if (!source.trim().isEmpty()) {
                    executeBuffer(source);
                }
                continue;
            }

            buffer.append(line).append('\n');

            String current = buffer.toString();
            inBlock = looksLikeBlock(current);

            if (shouldTryExecute(current, inBlock)) {
                // Try parse; if it parses, execute. If not, keep buffering.
                ParseAttempt attempt = tryParse(current);
                if (attempt.success()) {
                    buffer.setLength(0);
                    inBlock = false;
                    executeParsed(attempt.statements());
                } else if (!inBlock) {
                    // For plain SQL, a parse error is likely real; report it and reset.
                    // But avoid resetting on obvious incomplete cases.
                    if (isLikelyIncomplete(attempt.error())) {
                        // keep buffering
                    } else {
                        buffer.setLength(0);
                        printError(attempt.error());
                    }
                }
                // if in block and parse fails, keep buffering (waiting for END;/)
            }
        }
    }

    private boolean shouldTryExecute(String buffer, boolean inBlock) {
        String trimmed = buffer.trim();
        if (trimmed.isEmpty()) return false;
        if (trimmed.endsWith(";")) {
            if (!inBlock) {
                return true;
            }
            // in block mode, only try when we see END; at top level of block
            String upper = trimmed.toUpperCase(Locale.ROOT);
            return upper.endsWith("END;") || upper.matches("(?s).*\\bEND\\s+[A-Za-z_][A-Za-z0-9_$#]*\\s*;\\s*$");
        }
        return false;
    }

    private boolean looksLikeBlock(String source) {
        String upper = stripLeadingCommentsAndWhitespace(source).toUpperCase(Locale.ROOT);
        if (upper.startsWith("DECLARE") || upper.startsWith("BEGIN")) return true;
        if (upper.startsWith("CREATE")) {
            // CREATE PROCEDURE/FUNCTION/JAVA SOURCE are block-like (slash-terminated commonly)
            return upper.contains(" PROCEDURE ")
                    || upper.contains(" FUNCTION ")
                    || upper.contains(" JAVA SOURCE ")
                    || upper.matches("(?s)^CREATE\\s+(OR\\s+REPLACE\\s+)?PROCEDURE\\b.*")
                    || upper.matches("(?s)^CREATE\\s+(OR\\s+REPLACE\\s+)?FUNCTION\\b.*")
                    || upper.matches("(?s)^CREATE\\s+(OR\\s+REPLACE\\s+)?(AND\\s+COMPILE\\s+)?JAVA\\s+SOURCE\\b.*");
        }
        return false;
    }

    private String stripLeadingCommentsAndWhitespace(String s) {
        int i = 0;
        while (i < s.length()) {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
            if (i + 1 < s.length() && s.charAt(i) == '-' && s.charAt(i + 1) == '-') {
                while (i < s.length() && s.charAt(i) != '\n') i++;
                continue;
            }
            if (i + 1 < s.length() && s.charAt(i) == '/' && s.charAt(i + 1) == '*') {
                i += 2;
                while (i + 1 < s.length() && !(s.charAt(i) == '*' && s.charAt(i + 1) == '/')) i++;
                if (i + 1 < s.length()) i += 2;
                continue;
            }
            break;
        }
        return s.substring(Math.min(i, s.length()));
    }

    private ParseAttempt tryParse(String source) {
        try {
            List<Statement> statements = Parser.parseScript(source);
            return ParseAttempt.ok(statements);
        } catch (DatabaseException e) {
            return ParseAttempt.error(e);
        } catch (RuntimeException e) {
            return ParseAttempt.error(new DatabaseException("PLS-00103", e.getMessage() == null ? e.toString() : e.getMessage()));
        }
    }

    private boolean isLikelyIncomplete(DatabaseException e) {
        String msg = e.getMessage() == null ? "" : e.getMessage().toLowerCase(Locale.ROOT);
        return msg.contains("expected ';'")
                || msg.contains("expected end")
                || msg.contains("expected then")
                || msg.contains("expected loop")
                || msg.contains("unterminated");
    }

    private void executeBuffer(String source) {
        ParseAttempt attempt = tryParse(source);
        if (!attempt.success()) {
            printError(attempt.error());
            return;
        }
        executeParsed(attempt.statements());
    }

    private void executeParsed(List<Statement> statements) {
        for (Statement stmt : statements) {
            try {
                QueryResult result = engine.execute(stmt);
                printResult(result);
                printDbmsOutput();
            } catch (DatabaseException e) {
                printError(e);
            } catch (RuntimeException e) {
                String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                printError(DatabaseException.internal(msg, e));
            }
        }
    }

    private void printResult(QueryResult result) {
        if (result == null) {
            println("(no result)");
            return;
        }
        if (result.message() != null && result.columns().isEmpty()) {
            println(result.message());
            return;
        }
        if (!result.columns().isEmpty() || result.isQuery()) {
            printQueryResult(result);
            return;
        }
        if (result.updateCount() >= 0) {
            println(result.updateCount() + " row(s) affected");
            return;
        }
        println("OK");
    }

    private void printQueryResult(QueryResult result) {
        List<String> cols = result.columns();
        List<List<Value>> rows = result.rows();
        int[] widths = new int[cols.size()];
        for (int i = 0; i < cols.size(); i++) {
            widths[i] = cols.get(i) == null ? 4 : cols.get(i).length();
        }
        for (List<Value> row : rows) {
            for (int i = 0; i < cols.size(); i++) {
                String cell = i < row.size() ? display(row.get(i)) : "NULL";
                widths[i] = Math.max(widths[i], cell.length());
            }
        }

        if (!cols.isEmpty()) {
            println(formatRow(cols, widths));
            println(separator(widths));
        }
        for (List<Value> row : rows) {
            List<String> cells = new java.util.ArrayList<>();
            for (int i = 0; i < cols.size(); i++) {
                cells.add(i < row.size() ? display(row.get(i)) : "NULL");
            }
            println(formatRow(cells, widths));
        }
        println(rows.size() + " row(s) selected");
    }

    private String display(Value value) {
        if (value == null || value.isNull()) return "NULL";
        return value.display();
    }

    private String formatRow(List<String> cells, int[] widths) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < widths.length; i++) {
            if (i > 0) sb.append(" | ");
            String cell = i < cells.size() && cells.get(i) != null ? cells.get(i) : "";
            sb.append(padRight(cell, widths[i]));
        }
        return sb.toString();
    }

    private String separator(int[] widths) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < widths.length; i++) {
            if (i > 0) sb.append("-+-");
            sb.append("-".repeat(Math.max(1, widths[i])));
        }
        return sb.toString();
    }

    private String padRight(String s, int width) {
        if (s.length() >= width) return s;
        return s + " ".repeat(width - s.length());
    }

    private void printDbmsOutput() {
        List<String> lines = engine.dbmsOutput().drainLines();
        for (String line : lines) {
            println("DBMS_OUTPUT> " + line);
        }
    }

    private void printHelp() {
        println("Commands:");
        println("  help                 Show this help");
        println("  exit | quit          Exit the REPL");
        println("  clear                Clear DBMS_OUTPUT buffer");
        println("  show output          Show DBMS_OUTPUT buffer");
        println("");
        println("Execution:");
        println("  SQL statements end with ';'");
        println("  PL/SQL blocks and CREATE PROCEDURE/FUNCTION/JAVA SOURCE can end with '/' on its own line");
        println("  Multi-line input is supported");
    }

    private void printError(DatabaseException e) {
        println("ERROR: " + e.getMessage());
    }

    private void print(String s) {
        System.out.print(s);
        System.out.flush();
    }

    private void println(String s) {
        System.out.println(s);
    }

    private record ParseAttempt(List<Statement> statements, DatabaseException error) {
        static ParseAttempt ok(List<Statement> statements) { return new ParseAttempt(statements, null); }
        static ParseAttempt error(DatabaseException error) { return new ParseAttempt(null, error); }
        boolean success() { return error == null; }
    }
}
