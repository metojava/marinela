package com.plsqldb.cli;

import com.plsqldb.ast.Statement;
import com.plsqldb.common.DatabaseException;
import com.plsqldb.common.Value;
import com.plsqldb.engine.DatabaseEngine;
import com.plsqldb.engine.QueryResult;
import com.plsqldb.parser.Parser;
import com.plsqldb.storage.ColumnMeta;
import com.plsqldb.storage.Table;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

public final class WebApp {

    private final DatabaseEngine engine;
    private final HttpServer server;
    private final int port;

    public WebApp(DatabaseEngine engine, int port) throws IOException {
        this.engine = engine;
        this.port = port;
        this.server = HttpServer.create(new InetSocketAddress(port), 0);
        this.server.createContext("/", this::handleIndex);
        this.server.createContext("/api/execute", this::handleExecute);
        this.server.createContext("/api/health", this::handleHealth);
        this.server.createContext("/api/catalog", this::handleCatalog);
        // Request handler threads are virtual threads (Java 21+). Engine locking in
        // DatabaseEngine serializes writes to the same table while allowing writes
        // to different tables to proceed concurrently.
        this.server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
    }

    public static void main(String[] args) throws Exception {
        int port = 8080;
        Path dataDir = Path.of(".plsqldb-data");
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if ("--port".equals(arg) && i + 1 < args.length) {
                port = Integer.parseInt(args[++i]);
            } else if ("--data".equals(arg) && i + 1 < args.length) {
                dataDir = Path.of(args[++i]);
            } else if (!arg.startsWith("--") && dataDir.equals(Path.of(".plsqldb-data"))) {
                // allow positional data dir
                dataDir = Path.of(arg);
            } else if (arg.startsWith("--port=")) {
                port = Integer.parseInt(arg.substring("--port=".length()));
            } else if (arg.startsWith("--data=")) {
                dataDir = Path.of(arg.substring("--data=".length()));
            }
        }

        DatabaseEngine engine = new DatabaseEngine(dataDir);
        WebApp app = new WebApp(engine, port);
        app.start();
        System.out.println("PLSQLDB Web UI running at http://localhost:" + app.port + "/");
        System.out.println("Data dir: " + engine.storageManager().dbFile().getParent().toAbsolutePath());
        System.out.println("Press Ctrl+C to stop.");
    }

    public void start() {
        server.start();
    }

    public void stop() {
        server.stop(0);
    }

    public int port() {
        return port;
    }

    private void handleIndex(HttpExchange exchange) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
            return;
        }
        byte[] bytes = INDEX_HTML.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private void handleHealth(HttpExchange exchange) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
            return;
        }
        sendJson(exchange, 200, "{\"status\":\"ok\"}");
    }

    private void handleCatalog(HttpExchange exchange) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
            return;
        }
        try {
            String json = catalogJson();
            sendJson(exchange, 200, json);
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.toString() : e.getMessage();
            sendJson(exchange, 500, "{\"ok\":false,\"error\":" + jsonString(msg) + "}");
        }
    }

    private String catalogJson() {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"ok\":true,\"tables\":[");
        boolean firstTable = true;
        for (Table t : engine.catalog().tables().values()) {
            if (!firstTable) sb.append(",");
            firstTable = false;
            sb.append("{\"name\":").append(jsonString(t.name()));
            sb.append(",\"schema\":").append(jsonString("MAIN"));
            sb.append(",\"type\":").append(jsonString("table"));
            sb.append(",\"columns\":[");
            boolean firstCol = true;
            for (ColumnMeta c : t.schema().columns()) {
                if (!firstCol) sb.append(",");
                firstCol = false;
                sb.append("{\"name\":").append(jsonString(c.name()));
                sb.append(",\"type\":").append(jsonString(c.type() + (c.length() != null ? "(" + c.length() + ")" : "")));
                sb.append(",\"nullable\":").append(c.nullable());
                sb.append(",\"default\":").append(jsonString(c.defaultValue() == null ? null : String.valueOf(c.defaultValue())));
                sb.append(",\"pk\":false");
                sb.append("}");
            }
            sb.append("]}");
        }
        sb.append("]}");
        return sb.toString();
    }

    private void handleExecute(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendJson(exchange, 405, "{\"error\":\"Method not allowed\"}");
            return;
        }
        try {
            String body = readBody(exchange.getRequestBody());
            String script = extractJsonStringField(body, "script");
            if (script == null) {
                script = body; // allow raw script body as fallback
            }
            ExecutionResponse response = executeScript(script);
            sendJson(exchange, 200, response.toJson());
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.toString() : e.getMessage();
            sendJson(exchange, 500, "{\"ok\":false,\"error\":" + jsonString(msg) + "}");
        }
    }

    private ExecutionResponse executeScript(String script) {
        ExecutionResponse response = new ExecutionResponse();
        if (script == null || script.trim().isEmpty()) {
            response.error = "Script is empty";
            response.ok = false;
            return response;
        }
        try {
            List<Statement> statements = Parser.parseScript(script);
            for (Statement stmt : statements) {
                try {
                    QueryResult result = engine.execute(stmt);
                    StatementResult sr = new StatementResult();
                    if (result != null) {
                        sr.message = result.message();
                        sr.updateCount = result.updateCount();
                        sr.columns = new ArrayList<>(result.columns());
                        for (List<Value> row : result.rows()) {
                            List<String> outRow = new ArrayList<>();
                            for (Value v : row) {
                                outRow.add(v == null || v.isNull() ? null : v.display());
                            }
                            sr.rows.add(outRow);
                        }
                        sr.isQuery = !result.columns().isEmpty() || result.isQuery();
                    }
                    // drain dbms output per statement
                    sr.dbmsOutput.addAll(engine.dbmsOutput().drainLines());
                    response.statements.add(sr);
                } catch (DatabaseException ex) {
                    response.ok = false;
                    response.error = ex.getMessage();
                    response.statements.add(errorStatementResult(ex.getMessage()));
                    return response;
                } catch (RuntimeException ex) {
                    String msg = ex.getMessage() == null ? ex.toString() : ex.getMessage();
                    response.ok = false;
                    response.error = msg;
                    response.statements.add(errorStatementResult(msg));
                    return response;
                }
            }
            response.ok = true;
        } catch (DatabaseException ex) {
            response.ok = false;
            response.error = ex.getMessage();
        } catch (RuntimeException ex) {
            response.ok = false;
            response.error = ex.getMessage() == null ? ex.toString() : ex.getMessage();
        }
        // drain any remaining output
        List<String> remaining = engine.dbmsOutput().drainLines();
        if (!remaining.isEmpty()) {
            response.dbmsOutput.addAll(remaining);
        }
        // Each HTTP request is an independent session: discard uncommitted work.
        engine.rollbackActiveTransaction();
        return response;
    }

    private StatementResult errorStatementResult(String message) {
        StatementResult sr = new StatementResult();
        sr.error = message;
        sr.dbmsOutput.addAll(engine.dbmsOutput().drainLines());
        return sr;
    }

    private static String readBody(InputStream is) throws IOException {
        byte[] bytes = is.readAllBytes();
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static void sendJson(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        exchange.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type");
        exchange.getResponseHeaders().set("Access-Control-Allow-Methods", "GET,POST,OPTIONS");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    // Minimal JSON string field extractor for {"script":"..."}
    private static String extractJsonStringField(String json, String field) {
        if (json == null) return null;
        String needle = "\"" + field + "\"";
        int i = json.indexOf(needle);
        if (i < 0) return null;
        int colon = json.indexOf(':', i + needle.length());
        if (colon < 0) return null;
        int p = colon + 1;
        while (p < json.length() && Character.isWhitespace(json.charAt(p))) p++;
        if (p >= json.length() || json.charAt(p) != '"') return null;
        p++; // skip opening quote
        StringBuilder sb = new StringBuilder();
        while (p < json.length()) {
            char c = json.charAt(p++);
            if (c == '"') {
                return sb.toString();
            }
            if (c == '\\') {
                if (p >= json.length()) break;
                char e = json.charAt(p++);
                switch (e) {
                    case '"' -> sb.append('"');
                    case '\\' -> sb.append('\\');
                    case '/' -> sb.append('/');
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'u' -> {
                        if (p + 4 <= json.length()) {
                            String hex = json.substring(p, p + 4);
                            try {
                                sb.append((char) Integer.parseInt(hex, 16));
                            } catch (NumberFormatException ignored) {
                                sb.append("\\u").append(hex);
                            }
                            p += 4;
                        }
                    }
                    default -> sb.append(e);
                }
            } else {
                sb.append(c);
            }
        }
        return null;
    }

    private static String jsonString(String s) {
        if (s == null) return "null";
        StringBuilder sb = new StringBuilder();
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    private static String jsonArrayOfStrings(List<String> items) {
        StringBuilder sb = new StringBuilder();
        sb.append("[");
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append(jsonString(items.get(i)));
        }
        sb.append("]");
        return sb.toString();
    }

    private static final class StatementResult {
        String message;
        String error;
        int updateCount = -1;
        boolean isQuery;
        List<String> columns = new ArrayList<>();
        List<List<String>> rows = new ArrayList<>();
        List<String> dbmsOutput = new ArrayList<>();

        String toJson() {
            StringBuilder sb = new StringBuilder();
            sb.append("{");
            sb.append("\"message\":").append(jsonString(message)).append(",");
            sb.append("\"error\":").append(jsonString(error)).append(",");
            sb.append("\"updateCount\":").append(updateCount).append(",");
            sb.append("\"isQuery\":").append(isQuery).append(",");
            sb.append("\"columns\":").append(jsonArrayOfStrings(columns)).append(",");
            sb.append("\"rows\":[");
            for (int r = 0; r < rows.size(); r++) {
                if (r > 0) sb.append(",");
                sb.append(jsonArrayOfStrings(rows.get(r)));
            }
            sb.append("],");
            sb.append("\"dbmsOutput\":").append(jsonArrayOfStrings(dbmsOutput));
            sb.append("}");
            return sb.toString();
        }
    }

    private static final class ExecutionResponse {
        boolean ok;
        String error;
        List<StatementResult> statements = new ArrayList<>();
        List<String> dbmsOutput = new ArrayList<>();

        String toJson() {
            StringBuilder sb = new StringBuilder();
            sb.append("{");
            sb.append("\"ok\":").append(ok).append(",");
            sb.append("\"error\":").append(jsonString(error)).append(",");
            sb.append("\"dbmsOutput\":").append(jsonArrayOfStrings(dbmsOutput)).append(",");
            sb.append("\"statements\":[");
            for (int i = 0; i < statements.size(); i++) {
                if (i > 0) sb.append(",");
                sb.append(statements.get(i).toJson());
            }
            sb.append("]");
            sb.append("}");
            return sb.toString();
        }
    }

    private static final String INDEX_HTML = """
<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>PLSQLDB Web UI</title>
  <style>
    :root {
      --bg: #f5f7fb; --panel: #ffffff; --text: #1f2937; --muted: #374151;
      --border: #dbe2ea; --accent: #2563eb; --accent-hover: #1d4ed8;
      --secondary: #6b7280; --secondary-hover: #4b5563;
      --header-bg: #1e3a5f; --header-text: #ffffff;
      --editor-bg: #ffffff; --editor-text: #1f2937; --th-bg: #eff6ff;
      --code-size: 14px;
      --tok-keyword: #7c3aed; --tok-string: #047857; --tok-comment: #6b7280;
      --tok-number: #b45309; --tok-type: #0e7490; --tok-op: #334155;
      --tok-ident: #9a3412; --tok-builtin: #be123c;
      --error: #b91c1c; --ok: #166534;
    }
    body[data-theme="midnight"] {
      --bg: #0f172a; --panel: #1e293b; --text: #e2e8f0; --muted: #94a3b8;
      --border: #334155; --accent: #3b82f6; --accent-hover: #60a5fa;
      --secondary: #475569; --secondary-hover: #64748b;
      --header-bg: #020617; --header-text: #f8fafc;
      --editor-bg: #0b1220; --editor-text: #e2e8f0; --th-bg: #1e293b;
      --tok-keyword: #c084fc; --tok-string: #34d399; --tok-comment: #64748b;
      --tok-number: #fbbf24; --tok-type: #22d3ee; --tok-op: #cbd5e1;
      --tok-ident: #fb923c; --tok-builtin: #f472b6;
      --error: #f87171; --ok: #4ade80;
    }
    body[data-theme="solarized"] {
      --bg: #002b36; --panel: #073642; --text: #93a1a1; --muted: #839496;
      --border: #0b4a56; --accent: #268bd2; --accent-hover: #2aa198;
      --secondary: #586e75; --secondary-hover: #657b83;
      --header-bg: #001f27; --header-text: #eee8d5;
      --editor-bg: #002b36; --editor-text: #93a1a1; --th-bg: #073642;
      --tok-keyword: #859900; --tok-string: #2aa198; --tok-comment: #586e75;
      --tok-number: #d33682; --tok-type: #b58900; --tok-op: #93a1a1;
      --tok-ident: #cb4b16; --tok-builtin: #268bd2;
      --error: #dc322f; --ok: #859900;
    }
    body[data-theme="monokai"] {
      --bg: #272822; --panel: #2f3129; --text: #f8f8f2; --muted: #cfcfc2;
      --border: #49483e; --accent: #f92672; --accent-hover: #fd971f;
      --secondary: #49483e; --secondary-hover: #75715e;
      --header-bg: #1e1f1c; --header-text: #f8f8f2;
      --editor-bg: #272822; --editor-text: #f8f8f2; --th-bg: #3e3d32;
      --tok-keyword: #f92672; --tok-string: #e6db74; --tok-comment: #75715e;
      --tok-number: #ae81ff; --tok-type: #66d9ef; --tok-op: #f8f8f2;
      --tok-ident: #fd971f; --tok-builtin: #a6e22e;
      --error: #f92672; --ok: #a6e22e;
    }
    * { box-sizing: border-box; }
    body { font-family: Arial, sans-serif; margin: 0; background: var(--bg); color: var(--text); }
    header { background: var(--header-bg); color: var(--header-text); padding: 14px 20px; }
    header h1 { margin: 0; font-size: 20px; }
    header p { margin: 4px 0 0; font-size: 13px; opacity: 0.9; }
    .container { padding: 16px; max-width: 1400px; margin: 0 auto; }
    .toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 10px; flex-wrap: wrap; }
    .toolbar.viewbar { margin-bottom: 12px; font-size: 13px; color: var(--muted); }
    .toolbar.viewbar label { display: inline-flex; gap: 6px; align-items: center; }
    .toolbar.viewbar select { padding: 5px 8px; border-radius: 6px; border: 1px solid var(--border); background: var(--panel); color: var(--text); font-size: 13px; }
    button { background: var(--accent); color: #fff; border: none; padding: 9px 14px; border-radius: 6px; cursor: pointer; font-size: 14px; }
    button:hover { background: var(--accent-hover); }
    button.secondary { background: var(--secondary); }
    button.secondary:hover { background: var(--secondary-hover); }
    .status { margin-left: auto; font-size: 13px; color: var(--muted); }
    .layout { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
    .panel { background: var(--panel); border: 1px solid var(--border); border-radius: 8px; padding: 12px; min-width: 0; }
    .panel h2 { margin: 0 0 8px; font-size: 14px; color: var(--muted); }
    .editor-wrap { position: relative; height: 420px; border: 1px solid var(--border); border-radius: 6px; overflow: hidden; background: var(--editor-bg); }
    .editor-wrap textarea, .editor-wrap .highlight {
      position: absolute; inset: 0; margin: 0; padding: 10px;
      font-family: Consolas, "Cascadia Code", "Courier New", monospace;
      font-size: var(--code-size); line-height: 1.5; tab-size: 4;
      white-space: pre; overflow: auto; border: 0; box-sizing: border-box;
    }
    .editor-wrap .highlight { pointer-events: none; color: var(--editor-text); background: transparent; overflow: hidden; }
    .editor-wrap textarea { resize: none; background: transparent; color: transparent; caret-color: var(--editor-text); outline: none; }
    .editor-wrap textarea::selection { background: rgba(37, 99, 235, 0.35); }
    .tok-keyword { color: var(--tok-keyword); font-weight: bold; }
    .tok-string { color: var(--tok-string); }
    .tok-comment { color: var(--tok-comment); font-style: italic; }
    .tok-number { color: var(--tok-number); }
    .tok-type { color: var(--tok-type); }
    .tok-op { color: var(--tok-op); }
    .tok-ident { color: var(--tok-ident); }
    .tok-builtin { color: var(--tok-builtin); font-weight: bold; }
    pre { margin: 0; white-space: pre-wrap; word-break: break-word; font-family: Consolas, monospace; font-size: calc(var(--code-size) - 1px); min-height: 180px; max-height: 360px; overflow: auto; background: var(--editor-bg); color: var(--text); border: 1px solid var(--border); border-radius: 6px; padding: 10px; }
    .table-wrap { overflow: auto; max-height: 360px; border: 1px solid var(--border); border-radius: 6px; background: var(--panel); }
    table { border-collapse: collapse; width: 100%; font-size: calc(var(--code-size) - 1px); }
    th, td { border-bottom: 1px solid var(--border); padding: 6px 8px; text-align: left; vertical-align: top; font-family: Consolas, monospace; }
    th { background: var(--th-bg); position: sticky; top: 0; }
    .error { color: var(--error); font-weight: bold; }
    .ok { color: var(--ok); }
    @media (max-width: 1000px) { .layout { grid-template-columns: 1fr; } .editor-wrap { height: 280px; } }
  </style>
</head>
<body data-theme="light">
  <header>
    <h1>PLSQLDB Web UI</h1>
    <p>Lightweight SQL / PL/SQL / Java Stored Procedure engine (REST API + HTML page)</p>
  </header>
  <div class="container">
    <div class="toolbar">
      <button onclick="runScript()">Run Script (Ctrl+Enter)</button>
      <button class="secondary" onclick="clearOutput()">Clear Output</button>
      <button class="secondary" onclick="loadSample()">Load Sample</button>
      <span class="status" id="status">Ready</span>
    </div>
    <div class="toolbar viewbar">
      <label>Palette
        <select id="theme">
          <option value="light">Marinela Light</option>
          <option value="midnight">Midnight</option>
          <option value="solarized">Solarized Dark</option>
          <option value="monokai">Monokai</option>
        </select>
      </label>
      <label>Font size
        <select id="fontSize">
          <option>11</option><option>12</option><option>13</option>
          <option selected>14</option><option>16</option><option>18</option>
          <option>20</option><option>22</option><option>24</option>
        </select>
      </label>
    </div>
    <div class="layout">
      <div class="panel">
        <h2>SQL / PL/SQL Script</h2>
        <div class="editor-wrap">
          <pre id="highlight" class="highlight" aria-hidden="true"><code id="highlightCode"></code></pre>
          <textarea id="script" spellcheck="false" wrap="off"></textarea>
        </div>
      </div>
      <div class="panel">
        <h2>Messages / DBMS_OUTPUT</h2>
        <pre id="output"></pre>
        <h2 style="margin-top:12px;">Last Query Result</h2>
        <div class="table-wrap">
          <table id="resultTable"><thead></thead><tbody></tbody></table>
        </div>
      </div>
    </div>
  </div>
<script>
const sample = `CREATE TABLE employees (id NUMBER, name VARCHAR2(50), salary NUMBER);
INSERT INTO employees (id, name, salary) VALUES (1, 'Alice', 100);
INSERT INTO employees (id, name, salary) VALUES (2, 'Bob', 150);
INSERT INTO employees (id, name, salary) VALUES (3, 'Carol', 120);

SELECT id, name, salary FROM employees ORDER BY id;

CREATE OR REPLACE AND COMPILE JAVA SOURCE NAMED "MathUtil" AS
'public class MathUtil { public static int add(int a, int b) { return a + b; } }'
/

CREATE OR REPLACE FUNCTION java_add(a NUMBER, b NUMBER) RETURN NUMBER
AS LANGUAGE JAVA NAME 'MathUtil.add(int, int) return int';
/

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
    DBMS_OUTPUT.PUT_LINE(v_name || ' => ' || v_salary);
  END LOOP;
  CLOSE c;
  DBMS_OUTPUT.PUT_LINE('TOTAL=' || v_total);
  DBMS_OUTPUT.PUT_LINE('JAVA_ADD=' || java_add(20, 22));
END;
/`;

const scriptEl = document.getElementById('script');
const highlightEl = document.getElementById('highlight');
const highlightCode = document.getElementById('highlightCode');
const themeSelect = document.getElementById('theme');
const fontSelect = document.getElementById('fontSize');

const SQL_KEYWORDS = new Set(('SELECT FROM WHERE INSERT INTO VALUES UPDATE SET DELETE CREATE TABLE DROP IF EXISTS ORDER BY ASC DESC INNER JOIN ON NOT NULL TRUE FALSE DEFAULT IS DECLARE BEGIN END EXCEPTION WHEN THEN ELSIF ELSE LOOP EXIT WHILE FOR IN REVERSE RETURN CURSOR OPEN FETCH CLOSE PROCEDURE FUNCTION OUT CONSTANT TYPE AS LANGUAGE JAVA NAME COMPILE OR REPLACE AND COMMIT ROLLBACK TRANSACTION SAVEPOINT START TO DISTINCT OTHERS').split(' '));
const SQL_TYPES = new Set(('NUMBER VARCHAR2 VARCHAR CHAR BOOLEAN DATE INTEGER INT').split(' '));

function escapeHtml(s) {
  return s.replace(/[&<>]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;' }[c]));
}

function highlightSql(src) {
  const re = /(\\/\\*[\\s\\S]*?\\*\\/)|(--[^\\n]*)|('(?:[^']|'')*')|("(?:[^"]|"")*")|([0-9]+(?:\\.[0-9]+)?)|([A-Za-z_][A-Za-z0-9_$#]*)|([ \\t\\r\\n]+)|([^A-Za-z0-9_ \\t\\r\\n])/g;
  let out = '';
  let m;
  while ((m = re.exec(src)) !== null) {
    if (m[0].length === 0) { re.lastIndex++; continue; }
    const text = m[0];
    let cls = '';
    if (m[1] || m[2]) cls = 'tok-comment';
    else if (m[3]) cls = 'tok-string';
    else if (m[4]) cls = 'tok-ident';
    else if (m[5]) cls = 'tok-number';
    else if (m[6]) {
      const upper = text.toUpperCase();
      if (SQL_KEYWORDS.has(upper)) cls = 'tok-keyword';
      else if (SQL_TYPES.has(upper)) cls = 'tok-type';
      else if (upper.startsWith('DBMS_')) cls = 'tok-builtin';
    } else if (m[8]) {
      cls = 'tok-op';
    }
    const esc = escapeHtml(text);
    out += cls ? `<span class="${cls}">${esc}</span>` : esc;
  }
  return out;
}

function updateHighlight() {
  highlightCode.innerHTML = highlightSql(scriptEl.value) + '\\n';
}

scriptEl.addEventListener('input', updateHighlight);
scriptEl.addEventListener('scroll', () => {
  highlightEl.scrollTop = scriptEl.scrollTop;
  highlightEl.scrollLeft = scriptEl.scrollLeft;
});
scriptEl.addEventListener('keydown', (e) => {
  if (e.key === 'Tab') {
    e.preventDefault();
    scriptEl.setRangeText('  ', scriptEl.selectionStart, scriptEl.selectionEnd, 'end');
    updateHighlight();
  }
});

function applyTheme(name) {
  document.body.dataset.theme = name;
  themeSelect.value = name;
}
function applyFontSize(px) {
  document.documentElement.style.setProperty('--code-size', px + 'px');
  fontSelect.value = px;
}
themeSelect.addEventListener('change', () => {
  applyTheme(themeSelect.value);
  try { localStorage.setItem('marinela-theme', themeSelect.value); } catch (e) {}
});
fontSelect.addEventListener('change', () => {
  applyFontSize(fontSelect.value);
  try { localStorage.setItem('marinela-font', fontSelect.value); } catch (e) {}
});
try {
  applyTheme(localStorage.getItem('marinela-theme') || 'light');
  applyFontSize(localStorage.getItem('marinela-font') || '14');
} catch (e) {
  applyTheme('light');
  applyFontSize('14');
}

scriptEl.value = sample;
updateHighlight();

function setStatus(text) { document.getElementById('status').textContent = text; }
function appendOutput(text, cls) {
  const out = document.getElementById('output');
  const prefix = out.textContent ? '\\n' : '';
  out.textContent += prefix + text;
  out.scrollTop = out.scrollHeight;
}
function clearOutput() {
  document.getElementById('output').textContent = '';
  renderTable([], []);
  setStatus('Cleared');
}
function loadSample() { scriptEl.value = sample; updateHighlight(); setStatus('Sample loaded'); }

function renderTable(columns, rows) {
  const thead = document.querySelector('#resultTable thead');
  const tbody = document.querySelector('#resultTable tbody');
  thead.innerHTML = '';
  tbody.innerHTML = '';
  if (!columns || columns.length === 0) return;
  const trh = document.createElement('tr');
  columns.forEach(c => { const th = document.createElement('th'); th.textContent = c; trh.appendChild(th); });
  thead.appendChild(trh);
  (rows || []).forEach(row => {
    const tr = document.createElement('tr');
    columns.forEach((_, i) => {
      const td = document.createElement('td');
      const v = row[i];
      td.textContent = (v === null || v === undefined) ? 'NULL' : String(v);
      tr.appendChild(td);
    });
    tbody.appendChild(tr);
  });
}

async function runScript() {
  const script = document.getElementById('script').value;
  setStatus('Running...');
  appendOutput('--- EXECUTE ---');
  try {
    const res = await fetch('/api/execute', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ script })
    });
    const data = await res.json();
    let lastQuery = null;
    (data.statements || []).forEach((stmt, idx) => {
      if (stmt.error) appendOutput('ERROR: ' + stmt.error);
      else if (stmt.message) appendOutput(stmt.message);
      else if (stmt.columns && stmt.columns.length > 0) { appendOutput('Query returned ' + (stmt.rows ? stmt.rows.length : 0) + ' row(s).'); lastQuery = stmt; }
      else if (stmt.updateCount >= 0) appendOutput((stmt.updateCount) + ' row(s) affected');
      (stmt.dbmsOutput || []).forEach(line => appendOutput('DBMS_OUTPUT> ' + line));
    });
    (data.dbmsOutput || []).forEach(line => appendOutput('DBMS_OUTPUT> ' + line));
    if (data.error) appendOutput('ERROR: ' + data.error);
    if (lastQuery) renderTable(lastQuery.columns, lastQuery.rows);
    setStatus(data.ok ? 'Done' : 'Error');
  } catch (e) {
    appendOutput('ERROR: ' + e.message);
    setStatus('Error');
  }
}

document.addEventListener('keydown', (e) => {
  if ((e.ctrlKey || e.metaKey) && e.key === 'Enter') { e.preventDefault(); runScript(); }
});
</script>
</body>
</html>
""";
}
