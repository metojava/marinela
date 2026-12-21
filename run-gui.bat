@echo off
setlocal
cd /d "%~dp0"

echo Starting PLSQLDB (GUI)...
call mvn -q -DskipTests exec:java -Dexec.args="--gui"
if errorlevel 1 (
  echo.
  echo Failed to start PLSQLDB GUI.
  exit /b 1
)
