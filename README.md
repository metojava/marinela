# PLSQLDB (Marinela)

A lightweight RDBMS built from scratch in Java 21 (Maven) with:

- SQL execution (`CREATE TABLE`, `DROP TABLE`, `INSERT`, `UPDATE`, `DELETE`, `SELECT`, `INNER JOIN`, `ORDER BY`, `SELECT ... INTO`)
- An Oracle-style PL/SQL subset (anonymous blocks, variables/constants, `IF`, `LOOP/WHILE/FOR`, cursors, exceptions, procedures/functions, `DBMS_OUTPUT.PUT_LINE`)
- Java stored procedures (`CREATE OR REPLACE AND COMPILE JAVA SOURCE ...` + PL/SQL call specs / `AS LANGUAGE JAVA NAME ...`)
- In-memory tables with disk persistence
- CLI, Swing GUI, and an optional REST API + HTML web UI
- Java and Python connectors (for the REST API)

No heavy external runtime dependencies are used (JUnit 5 is test-only). The web UI is served by the JDK built-in `com.sun.net.httpserver.HttpServer`.

## Requirements

- Java 21+
- Maven 3.9+

## Build

```powershell
mvn clean package
```

Compile only:

```powershell
mvn -DskipTests compile
```

Run tests:

```powershell
mvn test
```

## Run

The main launcher is `com.plsqldb.cli.Main`.

Modes:

- `--cli` (default): interactive REPL
- `--gui`: Swing desktop GUI
- `--web`: REST API + HTML web UI (optional, only runs when requested)

### Maven (recommended during development)

```powershell
# CLI / REPL (no GUI)
mvn -q -DskipTests exec:java "-Dexec.args=--cli"

# GUI
mvn -q -DskipTests exec:java "-Dexec.args=--gui"

# Web UI + REST API
mvn -q -DskipTests exec:java "-Dexec.args=--web --port 8080 --data .plsqldb-data"
```

Open the web UI at: `http://localhost:8080/`

### Java (after compile)

```powershell
# CLI
java -cp target/classes com.plsqldb.cli.Main --cli

# GUI (optional data directory argument)
java -cp target/classes com.plsqldb.cli.Main --gui .plsqldb-data

# Web (optional port + data directory)
java -cp target/classes com.plsqldb.cli.Main --web --port 8080 --data .plsqldb-data
```

### Packaged jar

```powershell
java -jar target/plsqldb-1.0.0-SNAPSHOT.jar --cli
java -jar target/plsqldb-1.0.0-SNAPSHOT.jar --gui
java -jar target/plsqldb-1.0.0-SNAPSHOT.jar --web --port 8080 --data .plsqldb-data
```

## Data persistence

- Default data directory: `.plsqldb-data`
- Catalog file: `<dataDir>/catalog.db`
- Data is persisted to disk (atomic file replace) when schema/data changes are committed by the engine.

You can point CLI/GUI/Web to a different data directory to isolate databases.

## SQL and PL/SQL usage notes

- SQL statements end with `;`
- PL/SQL blocks and `CREATE ... PROCEDURE/FUNCTION/JAVA SOURCE` program units should be terminated with a `/` line (Oracle-style), especially in scripts/REPL multi-statement execution.
- Supported types: `NUMBER` (BigDecimal), `VARCHAR2` (String), `BOOLEAN`, `DATE` (`LocalDateTime`)
- Built-in PL/SQL exceptions include: `NO_DATA_FOUND`, `TOO_MANY_ROWS`, `ZERO_DIVIDE`, `OTHERS`
- `DBMS_OUTPUT.PUT_LINE(...)` output is captured and shown in CLI/GUI/Web responses

For the supported grammar, see `docs/grammar.ebnf`.

## Example script

```sql
CREATE TABLE employees (id NUMBER, name VARCHAR2(50), salary NUMBER);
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
/
```

## GUI

The Swing GUI (`--gui`) provides:

- SQL/PLSQL editor
- Run script (`Ctrl+Enter`)
- Output/messages and `DBMS_OUTPUT`
- Result table for the last query result
- Open/save script files
- Data directory selection

## Web UI / REST API

Start the server:

```powershell
mvn -q -DskipTests exec:java "-Dexec.args=--web --port 8080 --data .plsqldb-data"
```

Endpoints:

- `GET /` - HTML web UI
- `GET /api/health` - health check (`{"status":"ok"}`)
- `POST /api/execute` - execute a SQL/PLSQL script

### Execute API

Request:

```json
{
  "script": "SELECT id, name FROM employees ORDER BY id;"
}
```

Example (`curl`):

```bash
curl -X POST http://localhost:8080/api/execute \
  -H "Content-Type: application/json" \
  -d "{\"script\":\"SELECT 1 AS one FROM dual;\"}"
```

Response shape (simplified):

```json
{
  "ok": true,
  "error": null,
  "dbmsOutput": [],
  "statements": [
    {
      "message": null,
      "error": null,
      "updateCount": -1,
      "isQuery": true,
      "columns": ["ID", "NAME"],
      "rows": [["1", "Alice"]],
      "dbmsOutput": []
    }
  ]
}
```

Notes:

- The API executes scripts using the same parser/engine as the CLI and GUI.
- On execution errors, the response includes `ok: false` and an `error` message (and may include partial statement results collected before failure).

## Java connector

A simple Java REST connector is included:

- Source: `src/main/java/com/plsqldb/connector/MarinelaConnector.java`
- Jar: `dist/marinela-java-connector.jar`

The connector talks to the running web API (`/api/execute`, `/api/health`).

### Build the connector jar

```powershell
mvn -DskipTests compile
jar --create --file dist/marinela-java-connector.jar -C target/classes com/plsqldb/connector
```

### Java usage example

```java
import com.plsqldb.connector.MarinelaConnector;
import com.plsqldb.connector.MarinelaResult;

public class Demo {
    public static void main(String[] args) throws Exception {
        try (MarinelaConnector client = new MarinelaConnector("http://localhost:8080")) {
            System.out.println("Health: " + client.health());

            MarinelaResult result = client.execute("SELECT id, name FROM employees ORDER BY id;");
            System.out.println("ok=" + result.ok + " error=" + result.error);

            for (MarinelaResult.StatementResult stmt : result.statements) {
                if (stmt.error != null) {
                    System.out.println("ERROR: " + stmt.error);
                }
                if (!stmt.columns.isEmpty()) {
                    System.out.println(stmt.columns);
                    for (var row : stmt.rows) {
                        System.out.println(row);
                    }
                }
                if (stmt.message != null) {
                    System.out.println(stmt.message);
                }
                for (String line : stmt.dbmsOutput) {
                    System.out.println("DBMS_OUTPUT> " + line);
                }
            }
        }
    }
}
```

Compile/run with the connector jar on the classpath (and make sure the web server is running).

## Python connector

A local Python package is included under `python/`.

### Install (local)

```powershell
cd python
pip install -e .
```

### Python usage example

```python
from marinela_connector import MarinelaClient

client = MarinelaClient("http://localhost:8080")
print("health:", client.health())

result = client.execute("""
CREATE TABLE employees (id NUMBER, name VARCHAR2(50));
INSERT INTO employees (id, name) VALUES (1, 'Alice');
SELECT id, name FROM employees;
""")

for stmt in result.statements:
    if stmt.error:
        print("ERROR:", stmt.error)
    if stmt.columns:
        print(stmt.columns)
        for row in stmt.rows:
            print(row)
    for line in stmt.dbms_output:
        print("DBMS_OUTPUT>", line)
```

The Python connector uses only the standard library (`urllib`) and calls the same REST API.

## Project layout

- `src/main/java/com/plsqldb/ast` - AST nodes
- `src/main/java/com/plsqldb/parser` - lexer/parser
- `src/main/java/com/plsqldb/storage` - in-memory tables + disk persistence
- `src/main/java/com/plsqldb/engine` - SQL/engine facade
- `src/main/java/com/plsqldb/jvm` - Java source compilation and call-spec invocation
- `src/main/java/com/plsqldb/cli` - REPL, GUI, web server, launcher
- `src/main/java/com/plsqldb/connector` - Java REST connector
- `python/marinela_connector` - Python REST connector package
- `docs/grammar.ebnf` - grammar reference
- `dist/marinela-java-connector.jar` - prebuilt connector jar (connector classes)

## Notes / limitations

- This is a lightweight educational/custom RDBMS, not a full Oracle-compatible database.
- SQL/PLSQL support is limited to the implemented subset (see grammar and tests for concrete examples).
- The web server has no authentication; expose it only in trusted environments.
- Web requests are handled with Java 21 virtual threads. Writes to **different tables** can run concurrently; writes/updates to the **same table** are serialized by a per-table lock. PL/SQL blocks, DDL/catalog changes, and persistence are globally serialized for safety.
- `DBMS_OUTPUT` is thread-local, so output from concurrent requests is not mixed.
