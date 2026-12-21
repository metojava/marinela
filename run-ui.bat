@echo off
setlocal
cd /d "%~dp0"

set PORT=8080
set DATA_DIR=.plsqldb-data

echo Starting PLSQLDB Web UI/API on http://localhost:%PORT%/ ...
echo Data dir: %DATA_DIR%
call mvn -q -DskipTests exec:java -Dexec.args="--web --port %PORT% --data %DATA_DIR%"
if errorlevel 1 (
  echo.
  echo Failed to start PLSQLDB Web UI/API.
  exit /b 1
)
