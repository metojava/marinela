# Adding Multithreading and Transaction Support to Marinela

A practical build book for the PLSQLDB / Marinela Java database engine

Version 1.0 — December 2026

## About this book

This book explains how multithreading and transaction support were added to **Marinela**, the lightweight Java 21 RDBMS in this repository. It is written as a build log and tutorial: each chapter describes a problem, the design decision, the code that was added, and how the result is tested.

The target reader is a developer who already knows the basics of Java and SQL and wants to understand the implementation rather than only the user-facing syntax.

By the end you will understand:

- why the web server was moved from one platform thread to Java 21 virtual threads;
- how per-table locks allow writes to different tables to run concurrently;
- how `DBMS_OUTPUT` was made thread-local;
- how `BEGIN TRANSACTION`, `COMMIT`, `ROLLBACK`, `SAVEPOINT`, and `ROLLBACK TO SAVEPOINT` were parsed and executed;
- how undo logging, held locks, and persistence interact;
- what the implementation intentionally does **not** do yet.

## Chapter 1 — The starting point

Before these changes, Marinela had a working SQL/PLSQL engine, a CLI, a Swing GUI, and a web/REST mode. The web server used a single executor thread:

```java
this.server.setExecutor(Executors.newSingleThreadExecutor(r -> {
    Thread t = new Thread(r, "plsqldb-web");
    t.setDaemon(false);
    return t;
}));
```

This was safe, but strictly serial. One slow script blocked every other request. The engine also had no transaction statements: each `INSERT`, `UPDATE`, and `DELETE` persisted immediately.

The goal was not to turn Marinela into a full production RDBMS. The goal was to add a small, understandable concurrency and transaction layer with clear rules:

- writes to **different tables** may run at the same time;
- writes to the **same table** are serialized;
- a transaction can be committed or rolled back;
- savepoints can roll back part of a transaction;
- persistence happens only at commit for transactional writes;
- CLI, GUI, and web sessions do not accidentally share transaction state.

## Chapter 2 — The concurrency model

Marinela has one `DatabaseEngine` object per process/session. The engine owns a shared `Catalog`, and the catalog owns the tables. This means concurrency control belongs inside the engine, not in the HTTP layer.

The final model has four parts:

1. **Virtual request threads.** The web server uses one virtual thread per HTTP request.
2. **Table locks.** Each table name maps to a fair `ReentrantLock`.
3. **Global read/write lock.** DDL and catalog-wide operations take the global write lock; table-scoped work takes the global read lock.
4. **Thread-local state.** `DBMS_OUTPUT` and active transaction state are stored per thread.

The important consequence is that locking is table-scoped, not row-scoped. If session A writes to `employees` and session B writes to `departments`, both can proceed. If both write to `employees`, the second waits.

## Chapter 3 — Step 1: virtual threads in the web server

The first change replaced the single platform-thread executor with a virtual-thread executor.

File: `src/main/java/com/plsqldb/cli/WebApp.java`

```java
// Request handler threads are virtual threads (Java 21+). Engine locking in
// DatabaseEngine serializes writes to the same table while allowing writes
// to different tables to proceed concurrently.
this.server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
```

The `synchronized` keywords were removed from `executeScript()` and `catalogJson()`:

```java
private ExecutionResponse executeScript(String script) {
    // ...
}

private String catalogJson() {
    // ...
}
```

Why remove `synchronized`? Because it would serialize all requests again, defeating the purpose of virtual threads. Safety now comes from the engine locks.

Virtual threads are cheap, so a blocked virtual thread waiting for a table lock does not consume a scarce platform thread.

## Chapter 4 — Step 2: thread-local `DBMS_OUTPUT`

`DBMS_OUTPUT` used to be a single `ArrayList<String>`. With concurrent requests, output from two scripts could be mixed. The fix is to store the buffer in a `ThreadLocal`.

File: `src/main/java/com/plsqldb/engine/DbmsOutput.java`

```java
public final class DbmsOutput {
    private final ThreadLocal<List<String>> lines = ThreadLocal.withInitial(ArrayList::new);
    private volatile boolean enabled = true;

    public void putLine(String line) {
        if (enabled) {
            lines.get().add(line == null ? "" : line);
        }
    }

    public List<String> drainLines() {
        List<String> current = lines.get();
        List<String> copy = new ArrayList<>(current);
        current.clear();
        return copy;
    }
}
```

`enabled` is `volatile` so enable/disable changes are visible across threads. Each thread drains only its own output buffer.

## Chapter 5 — Step 3: the table lock manager

The core concurrency class is `TableLockManager`.

File: `src/main/java/com/plsqldb/engine/TableLockManager.java`

```java
public final class TableLockManager {

    private final ReentrantReadWriteLock global = new ReentrantReadWriteLock(true);
    private final ConcurrentHashMap<String, ReentrantLock> tableLocks =
            new ConcurrentHashMap<>();

    public AutoCloseable lockGlobal() {
        global.writeLock().lock();
        return global.writeLock()::unlock;
    }

    public AutoCloseable lockGlobalRead() {
        global.readLock().lock();
        return global.readLock()::unlock;
    }

    public AutoCloseable lockTables(Collection<String> tableNames) {
        if (tableNames == null || tableNames.isEmpty()) {
            return lockGlobal();
        }

        Set<String> normalized = new LinkedHashSet<>();
        for (String name : tableNames) {
            if (name != null && !name.isBlank()) {
                normalized.add(name.toUpperCase(Locale.ROOT));
            }
        }
        if (normalized.isEmpty()) {
            return lockGlobal();
        }

        global.readLock().lock();

        List<String> ordered = new ArrayList<>(normalized);
        ordered.sort(Comparator.naturalOrder());

        List<ReentrantLock> acquired = new ArrayList<>(ordered.size());
        try {
            for (String name : ordered) {
                ReentrantLock lock =
                        tableLocks.computeIfAbsent(name, k -> new ReentrantLock(true));
                lock.lock();
                acquired.add(lock);
            }
        } catch (RuntimeException e) {
            for (int i = acquired.size() - 1; i >= 0; i--) {
                acquired.get(i).unlock();
            }
            global.readLock().unlock();
            throw e;
        }

        return () -> {
            for (int i = acquired.size() - 1; i >= 0; i--) {
                acquired.get(i).unlock();
            }
            global.readLock().unlock();
        };
    }
}
```

Key details:

- `ReentrantLock(true)` is a fair lock, so waiting writers are less likely to starve.
- Table names are uppercased so `employees`, `Employees`, and `EMPLOYEES` share one lock.
- Lock names are sorted before acquisition to avoid deadlocks when a statement touches two tables in a join.
- The global read lock prevents DDL from running while table work is in progress.

## Chapter 6 — Step 4: statement-level lock selection

`DatabaseEngine.execute()` decides which locks to take.

For normal statements:

```java
if (isGlobalOperation(statement)) {
    try (AutoCloseable ignored = lockManager.lockGlobal()) {
        return executeInternal(statement);
    }
}

if (statement instanceof SqlStatement sql) {
    try (AutoCloseable ignored = lockManager.lockTables(tablesTouchedBy(sql))) {
        return executeInternal(statement);
    }
}
```

`tablesTouchedBy()` extracts table names from the AST:

```java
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
```

Global operations are DDL, stored program definitions, Java source compilation, and PL/SQL blocks:

```java
private boolean isGlobalOperation(Statement statement) {
    return statement instanceof CreateProcedureStmt
            || statement instanceof CreateFunctionStmt
            || statement instanceof CreateJavaSourceStmt
            || statement instanceof CreateTableStmt
            || statement instanceof DropTableStmt
            || statement instanceof PlsqlBlock;
}
```

## Chapter 7 — Step 5: transaction syntax

Transactions are exposed through SQL-like statements:

```sql
BEGIN TRANSACTION;
-- or: START TRANSACTION;

INSERT INTO accounts (id, balance) VALUES (1, 100);
INSERT INTO accounts (id, balance) VALUES (2, 200);

SAVEPOINT before_adjustment;

UPDATE accounts SET balance = 50 WHERE id = 1;

ROLLBACK TO SAVEPOINT before_adjustment;

COMMIT;
```

A full rollback example:

```sql
BEGIN TRANSACTION;
DELETE FROM accounts WHERE id = 2;
UPDATE accounts SET balance = 999 WHERE id = 1;
ROLLBACK;
```

Supported transaction statements:

- `BEGIN TRANSACTION`
- `START TRANSACTION`
- `COMMIT`
- `ROLLBACK`
- `SAVEPOINT name`
- `ROLLBACK TO SAVEPOINT name`

## Chapter 8 — Step 6: lexer, parser, and AST changes

### New token types

File: `src/main/java/com/plsqldb/parser/TokenType.java`

```java
TRANSACTION,
COMMIT,
ROLLBACK,
SAVEPOINT,
START,
TO
```

File: `src/main/java/com/plsqldb/parser/Lexer.java`

```java
KEYWORDS.put("TRANSACTION", TokenType.TRANSACTION);
KEYWORDS.put("COMMIT", TokenType.COMMIT);
KEYWORDS.put("ROLLBACK", TokenType.ROLLBACK);
KEYWORDS.put("SAVEPOINT", TokenType.SAVEPOINT);
KEYWORDS.put("START", TokenType.START);
KEYWORDS.put("TO", TokenType.TO);
```

### New AST node

File: `src/main/java/com/plsqldb/ast/TransactionStmt.java`

```java
public record TransactionStmt(
        Kind kind,
        String savepointName,
        SourcePos pos
) implements SqlStatement {
    public enum Kind {
        BEGIN,
        COMMIT,
        ROLLBACK,
        SAVEPOINT,
        ROLLBACK_TO
    }

    public static TransactionStmt begin(SourcePos pos) {
        return new TransactionStmt(Kind.BEGIN, null, pos);
    }

    public static TransactionStmt commit(SourcePos pos) {
        return new TransactionStmt(Kind.COMMIT, null, pos);
    }

    public static TransactionStmt rollback(SourcePos pos) {
        return new TransactionStmt(Kind.ROLLBACK, null, pos);
    }

    public static TransactionStmt savepoint(String name, SourcePos pos) {
        return new TransactionStmt(Kind.SAVEPOINT, name, pos);
    }

    public static TransactionStmt rollbackTo(String name, SourcePos pos) {
        return new TransactionStmt(Kind.ROLLBACK_TO, name, pos);
    }
}
```

Because `SqlStatement` is sealed, it had to permit the new node:

```java
public sealed interface SqlStatement extends Statement permits
        CreateTableStmt,
        DropTableStmt,
        InsertStmt,
        UpdateStmt,
        DeleteStmt,
        SelectStmt,
        TransactionStmt {
}
```

### Parser changes

`parseTopLevel()` recognizes `BEGIN TRANSACTION` before it treats `BEGIN` as a PL/SQL block:

```java
if (checkSequence(TokenType.BEGIN, TokenType.TRANSACTION)) {
    return parseTransactionStatement();
}
```

`parseTransactionStatement()`:

```java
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
```

## Chapter 9 — Step 7: the transaction undo log

The transaction manager is intentionally small. It records before/after images of rows changed by DML and replays them in reverse on rollback.

File: `src/main/java/com/plsqldb/engine/TransactionManager.java`

```java
public final class TransactionManager {

    public enum ChangeType { INSERT, UPDATE, DELETE }

    public record UndoEntry(Table table, ChangeType type, Row before, Row after) {}

    private static final class TxState {
        final List<UndoEntry> undo = new ArrayList<>();
        final Deque<NamedSavepoint> savepoints = new ArrayDeque<>();
    }

    private record NamedSavepoint(String name, int undoIndex) {}

    private final ThreadLocal<TxState> current = new ThreadLocal<>();

    public boolean isActive() {
        return current.get() != null;
    }

    public void begin() {
        if (isActive()) {
            throw DatabaseException.internal("Transaction already active");
        }
        current.set(new TxState());
    }

    public void recordInsert(Table table, Row inserted) {
        TxState s = current.get();
        if (s != null) {
            s.undo.add(new UndoEntry(
                    table, ChangeType.INSERT, null, Row.copyOf(inserted)));
        }
    }

    public void recordUpdate(Table table, Row before, Row after) {
        TxState s = current.get();
        if (s != null) {
            s.undo.add(new UndoEntry(
                    table, ChangeType.UPDATE, Row.copyOf(before), Row.copyOf(after)));
        }
    }

    public void recordDelete(Table table, Row deleted) {
        TxState s = current.get();
        if (s != null) {
            s.undo.add(new UndoEntry(
                    table, ChangeType.DELETE, Row.copyOf(deleted), null));
        }
    }
}
```

Rollback replays undo entries in reverse order:

```java
private void undoEntries(TxState s, int fromIndex) {
    List<UndoEntry> entries = s.undo;

    for (int i = entries.size() - 1; i >= fromIndex; i--) {
        UndoEntry e = entries.get(i);
        switch (e.type()) {
            case INSERT -> e.table().deleteRows(List.of(e.after()));
            case UPDATE -> e.table().replaceRow(e.after(), e.before());
            case DELETE -> e.table().insert(e.before());
        }
    }

    while (entries.size() > fromIndex) {
        entries.remove(entries.size() - 1);
    }
}
```

Savepoints store an index into the undo log:

```java
public void savepoint(String name) {
    TxState s = require();
    s.savepoints.push(new NamedSavepoint(name, s.undo.size()));
}

public void rollbackTo(String name) {
    TxState s = require();

    NamedSavepoint target = null;
    for (NamedSavepoint sp : s.savepoints) {
        if (sp.name().equalsIgnoreCase(name)) {
            target = sp;
            break;
        }
    }

    if (target == null) {
        throw DatabaseException.internal("Savepoint not found: " + name);
    }

    undoEntries(s, target.undoIndex());

    while (!s.savepoints.isEmpty() && !s.savepoints.peek().equals(target)) {
        s.savepoints.pop();
    }
}
```

Transaction state is `ThreadLocal`, so a CLI session, GUI run, and web request do not share it.

## Chapter 10 — Step 8: row value equality

Undo replay uses `Row` objects as lookup keys. `Row` previously used identity equality, which broke rollback after copies were made. Value equality was added.

File: `src/main/java/com/plsqldb/storage/Row.java`

```java
@Override
public boolean equals(Object o) {
    if (this == o) return true;
    if (!(o instanceof Row other)) return false;
    return Arrays.equals(values, other.values);
}

@Override
public int hashCode() {
    return Arrays.hashCode(values);
}
```

This allows `table.deleteRows(List.of(copy))` and `table.replaceRow(copyOfAfter, copyOfBefore)` to find the correct row by value.

## Chapter 11 — Step 9: holding locks across a transaction

A normal statement releases its locks as soon as it finishes. A transaction must hold locks until commit or rollback.

File: `src/main/java/com/plsqldb/engine/HeldLocks.java`

```java
final class HeldLocks implements AutoCloseable {
    private final List<AutoCloseable> scopes = new ArrayList<>();
    private final Set<String> tables = new LinkedHashSet<>();

    boolean hasTables(Set<String> normalizedNames) {
        return tables.containsAll(normalizedNames);
    }

    void add(AutoCloseable scope, Set<String> normalizedNames) {
        scopes.add(scope);
        tables.addAll(normalizedNames);
    }

    @Override
    public void close() {
        for (int i = scopes.size() - 1; i >= 0; i--) {
            try {
                scopes.get(i).close();
            } catch (Exception ignored) {
                // lock release should not fail
            }
        }
        scopes.clear();
        tables.clear();
    }
}
```

In `DatabaseEngine`, an active transaction keeps the lock scope:

```java
if (transactions.isActive()) {
    if (isTransactionUnsupported(statement)) {
        throw DatabaseException.internal(
                "DDL, stored programs, and PL/SQL blocks are not allowed inside a transaction");
    }

    HeldLocks held = heldLocks.get();
    if (held == null) {
        held = new HeldLocks();
        heldLocks.set(held);
    }

    List<String> names =
            statement instanceof SqlStatement sql ? tablesTouchedBy(sql) : List.of();
    Set<String> normalized = normalize(names);

    if (!held.hasTables(normalized)) {
        AutoCloseable scope = lockManager.lockTables(names);
        held.add(scope, normalized);
    }

    return executeInternal(statement);
}
```

The current implementation intentionally disallows DDL, stored program definitions, and PL/SQL blocks inside a transaction. This avoids lock upgrades and keeps the undo model simple.

## Chapter 12 — Step 10: recording DML changes

Each SQL DML statement records its undo entry before or after changing the table.

### Insert

```java
table.insert(row);
transactions.recordInsert(table, row);
persist();
return QueryResult.updateCount(1, "1 row inserted");
```

### Update

```java
transactions.recordUpdate(table, row, updated);
table.replaceRow(row, updated);
count++;
```

### Delete

```java
for (Row row : toDelete) {
    transactions.recordDelete(table, row);
}

int count = table.deleteRows(toDelete);
```

PL/SQL `UPDATE` and `DELETE` paths were updated too, through `db.transactionManager()`:

```java
db.transactionManager().recordUpdate(table, row, updated);
table.replaceRow(row, updated);
```

```java
for (Row row : toDelete) {
    db.transactionManager().recordDelete(table, row);
}
int count = table.deleteRows(toDelete);
```

## Chapter 13 — Step 11: commit, rollback, and persistence

`persist()` skips disk writes while a transaction is active:

```java
public void persist() {
    if (transactions.isActive()) {
        return;
    }

    persistLock.lock();
    try {
        storageManager.saveCatalog(catalog);
    } finally {
        persistLock.unlock();
    }
}
```

`COMMIT` clears transaction state, then persists once:

```java
case COMMIT -> {
    try {
        transactions.commit();
        persist();
        return QueryResult.message("Transaction committed");
    } finally {
        releaseHeldLocks();
    }
}
```

`ROLLBACK` restores rows and releases locks:

```java
case ROLLBACK -> {
    try {
        transactions.rollback();
        return QueryResult.message("Transaction rolled back");
    } finally {
        releaseHeldLocks();
    }
}
```

`releaseHeldLocks()` closes the scopes held by the transaction:

```java
private void releaseHeldLocks() {
    HeldLocks held = heldLocks.get();
    if (held != null) {
        held.close();
        heldLocks.remove();
    }
}
```

## Chapter 14 — Step 12: session cleanup

Web and GUI runs are treated as independent sessions. If a script starts a transaction but does not commit it, the engine rolls it back at the end of the run.

In `WebApp.executeScript()`:

```java
engine.rollbackActiveTransaction();
```

In `GuiApp.runScript()`:

```java
} finally {
    // Each GUI run is an independent session: discard uncommitted work and
    // release any locks held by an unfinished transaction.
    engine.rollbackActiveTransaction();
}
```

The CLI REPL is different: it is one long-lived user session, so an open transaction remains open until the user enters `COMMIT` or `ROLLBACK`.

## Chapter 15 — Step 13: testing

The new tests live in:

`src/test/java/com/plsqldb/engine/TransactionTest.java`

```java
@Test
void commitAndRollback() {
    DatabaseEngine engine = new DatabaseEngine(tempDir);
    exec(engine, "CREATE TABLE t (id NUMBER); INSERT INTO t (id) VALUES (1);");

    exec(engine, "BEGIN TRANSACTION; INSERT INTO t (id) VALUES (2); COMMIT;");
    assertEquals(List.of("1", "2"), selectIds(engine));

    exec(engine,
        "BEGIN TRANSACTION; " +
        "INSERT INTO t (id) VALUES (3); " +
        "DELETE FROM t WHERE id = 1; " +
        "UPDATE t SET id = 20 WHERE id = 2; " +
        "ROLLBACK;");

    assertEquals(List.of("1", "2"), selectIds(engine));
}
```

Savepoint test:

```java
@Test
void savepointRollback() {
    DatabaseEngine engine = new DatabaseEngine(tempDir);
    exec(engine, "CREATE TABLE t (id NUMBER); INSERT INTO t (id) VALUES (1);");

    exec(engine,
        "BEGIN TRANSACTION; " +
        "INSERT INTO t (id) VALUES (2); " +
        "SAVEPOINT s1; " +
        "INSERT INTO t (id) VALUES (3); " +
        "ROLLBACK TO SAVEPOINT s1; " +
        "COMMIT;");

    assertEquals(List.of("1", "2"), selectIds(engine));
}
```

Run all tests:

```bash
mvn -q test
```

The full suite passes with 18 tests after these changes.

## Chapter 16 — Using the new features

### CLI

```bash
mvn -q -DskipTests exec:java "-Dexec.args=--cli"
```

Then type:

```sql
CREATE TABLE demo (id NUMBER, name VARCHAR2(50));

BEGIN TRANSACTION;
INSERT INTO demo (id, name) VALUES (1, 'Alice');
INSERT INTO demo (id, name) VALUES (2, 'Bob');
SAVEPOINT s1;
UPDATE demo SET name = 'Bobby' WHERE id = 2;
ROLLBACK TO SAVEPOINT s1;
COMMIT;

SELECT id, name FROM demo ORDER BY id;
```

### Web API

Start the web mode:

```bash
mvn -q -DskipTests exec:java "-Dexec.args=--web --port 8080 --data .plsqldb-data"
```

Execute a committed transaction:

```bash
curl -X POST http://localhost:8080/api/execute ^
  -H "Content-Type: application/json" ^
  -d "{\"script\":\"BEGIN TRANSACTION; INSERT INTO demo (id, name) VALUES (3, 'Carol'); COMMIT;\"}"
```

Execute an uncommitted transaction:

```bash
curl -X POST http://localhost:8080/api/execute ^
  -H "Content-Type: application/json" ^
  -d "{\"script\":\"BEGIN TRANSACTION; INSERT INTO demo (id, name) VALUES (4, 'Dave');\"}"
```

The second script does not leave data behind, because the web request boundary rolls back uncommitted work.

### Java connector

```java
try (MarinelaConnector client = new MarinelaConnector("http://localhost:8080")) {
    MarinelaResult result = client.execute("""
        BEGIN TRANSACTION;
        INSERT INTO demo (id, name) VALUES (5, 'Eve');
        COMMIT;
        """);
    System.out.println(result.ok);
}
```

### Python connector

```python
from marinela_connector import MarinelaClient

client = MarinelaClient("http://localhost:8080")
result = client.execute("""
BEGIN TRANSACTION;
INSERT INTO demo (id, name) VALUES (6, 'Frank');
COMMIT;
""")

for stmt in result.statements:
    print(stmt.message)
```

## Chapter 17 — Files changed

New files:

- `src/main/java/com/plsqldb/engine/TableLockManager.java`
- `src/main/java/com/plsqldb/engine/TransactionManager.java`
- `src/main/java/com/plsqldb/engine/HeldLocks.java`
- `src/main/java/com/plsqldb/ast/TransactionStmt.java`
- `src/test/java/com/plsqldb/engine/TransactionTest.java`

Modified files:

- `src/main/java/com/plsqldb/ast/SqlStatement.java`
- `src/main/java/com/plsqldb/parser/TokenType.java`
- `src/main/java/com/plsqldb/parser/Lexer.java`
- `src/main/java/com/plsqldb/parser/Parser.java`
- `src/main/java/com/plsqldb/engine/DatabaseEngine.java`
- `src/main/java/com/plsqldb/engine/PlsqlEngine.java`
- `src/main/java/com/plsqldb/engine/DbmsOutput.java`
- `src/main/java/com/plsqldb/storage/Row.java`
- `src/main/java/com/plsqldb/cli/WebApp.java`
- `src/main/java/com/plsqldb/cli/GuiApp.java`
- `README.md`

## Chapter 18 — Bugs found and fixed during implementation

### Sealed interface error

`TransactionStmt` initially failed to compile because `SqlStatement` is sealed. Fix: add `TransactionStmt` to the `permits` clause.

### Missing imports

Adding `Set`, `Row`, and transaction AST imports caused initial compile errors. Fix: explicit imports in `DatabaseEngine` and `PlsqlEngine`.

### Rollback could not find rows

Undo replay used copied `Row` objects, but `Row` used identity equality. Fix: implement value-based `equals()` and `hashCode()`.

### Uncommitted data could be persisted

DML called `persist()` even inside a transaction. Fix: skip persistence while `transactions.isActive()`, then persist at commit.

### Lock upgrade deadlock risk

A PL/SQL block inside a transaction would need a global write lock while the transaction already held a global read lock. Fix: disallow PL/SQL blocks inside transactions for now.

### GUI transaction leak

Each GUI run uses a background thread. An uncommitted transaction would leave locks held after the thread ended. Fix: call `rollbackActiveTransaction()` in a `finally` block.

## Chapter 19 — Current limitations

This is a lightweight transaction model, not a full ACID RDBMS implementation.

Important limitations:

- No MVCC and no read-committed snapshots. Isolation is achieved with locks.
- Locks are table-level, not row-level.
- `SELECT` inside a transaction also holds its table locks until commit or rollback.
- DDL, stored procedures/functions, Java source compilation, and PL/SQL blocks are not allowed inside a transaction.
- No distributed transactions.
- No write-ahead log or crash recovery beyond atomic catalog file replacement.
- Web transactions cannot span multiple HTTP requests; each request is a session boundary.
- CLI transactions remain open until explicitly committed or rolled back.
- Savepoint names are case-insensitive and stored as a stack index.
- Concurrent commits are serialized through `persistLock`.

## Chapter 20 — Possible next improvements

A production-quality evolution would add:

1. row-level locking or MVCC;
2. WAL and redo/undo recovery logs;
3. explicit isolation levels;
4. transactions spanning REST sessions via a session token;
5. deadlock detection and timeout metrics;
6. lock monitoring endpoints;
7. autocommit configuration;
8. savepoint nesting with better name validation;
9. crash-safe commits;
10. integration with connector APIs for explicit transaction handles.

## Appendix A — Quick reference

### Transaction SQL

```sql
BEGIN TRANSACTION;
START TRANSACTION;
COMMIT;
ROLLBACK;
SAVEPOINT name;
ROLLBACK TO SAVEPOINT name;
```

### Concurrency rules

- Different tables: concurrent.
- Same table: serialized.
- DDL/catalog changes: globally serialized.
- PL/SQL blocks: globally serialized.
- `DBMS_OUTPUT`: per-thread.
- Web/GUI run without `COMMIT`: rolled back at request/run end.
- CLI transaction without `COMMIT`: stays open until user commits or rolls back.

### Build and test

```bash
mvn -q -DskipTests compile
mvn -q test
```

### Run modes

```bash
mvn -q -DskipTests exec:java "-Dexec.args=--cli"
mvn -q -DskipTests exec:java "-Dexec.args=--gui"
mvn -q -DskipTests exec:java "-Dexec.args=--web --port 8080 --data .plsqldb-data"
```
