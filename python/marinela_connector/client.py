import json
import urllib.request
import urllib.error
from dataclasses import dataclass, field
from typing import Any, List, Optional


class MarinelaError(Exception):
    """Error returned by PLSQLDB server or connector."""


@dataclass
class StatementResult:
    message: Optional[str] = None
    error: Optional[str] = None
    update_count: int = -1
    is_query: bool = False
    columns: List[str] = field(default_factory=list)
    rows: List[List[Any]] = field(default_factory=list)
    dbms_output: List[str] = field(default_factory=list)

    @classmethod
    def from_dict(cls, data: dict) -> "StatementResult":
        return cls(
            message=data.get("message"),
            error=data.get("error"),
            update_count=data.get("updateCount", -1),
            is_query=bool(data.get("isQuery", False)),
            columns=list(data.get("columns") or []),
            rows=list(data.get("rows") or []),
            dbms_output=list(data.get("dbmsOutput") or []),
        )


@dataclass
class MarinelaResult:
    ok: bool
    error: Optional[str] = None
    statements: List[StatementResult] = field(default_factory=list)
    dbms_output: List[str] = field(default_factory=list)
    raw: dict = field(default_factory=dict)

    @classmethod
    def from_dict(cls, data: dict) -> "MarinelaResult":
        return cls(
            ok=bool(data.get("ok", False)),
            error=data.get("error"),
            statements=[StatementResult.from_dict(s) for s in (data.get("statements") or [])],
            dbms_output=list(data.get("dbmsOutput") or []),
            raw=data,
        )


class MarinelaClient:
    """Python connector for PLSQLDB Web API.

    Example:
        from marinela_connector import MarinelaClient

        client = MarinelaClient("http://localhost:8080")
        result = client.execute("SELECT * FROM employees;")
        for stmt in result.statements:
            print(stmt.columns)
            print(stmt.rows)
    """

    def __init__(self, base_url: str = "http://localhost:8080", timeout: float = 60.0):
        self.base_url = base_url.rstrip("/")
        self.timeout = timeout

    def health(self) -> bool:
        req = urllib.request.Request(self.base_url + "/api/health", method="GET")
        try:
            with urllib.request.urlopen(req, timeout=self.timeout) as resp:
                body = resp.read().decode("utf-8")
                data = json.loads(body)
                return resp.status == 200 and data.get("status") == "ok"
        except Exception:
            return False

    def execute(self, script: str) -> MarinelaResult:
        payload = json.dumps({"script": script}).encode("utf-8")
        req = urllib.request.Request(
            self.base_url + "/api/execute",
            data=payload,
            method="POST",
            headers={"Content-Type": "application/json"},
        )
        try:
            with urllib.request.urlopen(req, timeout=self.timeout) as resp:
                body = resp.read().decode("utf-8")
        except urllib.error.HTTPError as e:
            body = e.read().decode("utf-8", errors="replace")
            try:
                data = json.loads(body)
                raise MarinelaError(data.get("error") or body) from e
            except json.JSONDecodeError:
                raise MarinelaError(body) from e
        except urllib.error.URLError as e:
            raise MarinelaError(f"Cannot connect to PLSQLDB at {self.base_url}: {e}") from e

        try:
            data = json.loads(body)
        except json.JSONDecodeError as e:
            raise MarinelaError(f"Invalid JSON response: {body}") from e

        result = MarinelaResult.from_dict(data)
        if not result.ok and result.error:
            # Still return result; caller can inspect. Also raise for convenience via execute_strict.
            pass
        return result

    def execute_strict(self, script: str) -> MarinelaResult:
        result = self.execute(script)
        if not result.ok:
            raise MarinelaError(result.error or "Execution failed")
        for stmt in result.statements:
            if stmt.error:
                raise MarinelaError(stmt.error)
        return result
