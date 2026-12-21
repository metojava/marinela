@echo off
setlocal
cd /d "%~dp0"

echo Starting PLSQLDB (CLI)...
call mvn -q -DskipTests exec:java -Dexec.args="--cli"
if errorlevel 1 (
  echo.
  echo Failed to start PLSQLDB CLI.
  exit /b 1
)
