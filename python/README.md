# marinela-connector (Python)

Python client for the PLSQLDB Web API.

## Install (local)

```bash
cd python
pip install -e .
```

## Usage

```python
from marinela_connector import MarinelaClient

client = MarinelaClient("http://localhost:8080")
result = client.execute("""
CREATE TABLE employees (id NUMBER, name VARCHAR2(50));
INSERT INTO employees (id, name) VALUES (1, 'Alice');
SELECT id, name FROM employees;
""")

for stmt in result.statements:
    if stmt.columns:
        print(stmt.columns)
        for row in stmt.rows:
            print(row)
    if stmt.dbms_output:
        for line in stmt.dbms_output:
            print("DBMS_OUTPUT>", line)
    if stmt.error:
        print("ERROR:", stmt.error)
```
