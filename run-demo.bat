@echo off
rem Windows launcher for the spring-mcp-guard demo. Requires JDK 8+ on PATH.
rem Put this script next to the demo jar (as in the release zip), then double-click it
rem or run run-demo.bat from cmd/PowerShell. %~dp0 locates the jar relative to this
rem script, so it works from any current directory.
setlocal
set "DIR=%~dp0"

where java >nul 2>nul
if errorlevel 1 (
  echo ERROR: java not found on PATH. Install JDK 8 or newer and retry.
  pause
  exit /b 1
)

set "JAR=%DIR%spring-mcp-guard-demo-0.2.0.jar"
if not exist "%JAR%" (
  rem Fall back to any demo jar sitting next to this script.
  set "JAR="
  for %%F in ("%DIR%spring-mcp-guard-demo-*.jar") do set "JAR=%%F"
)
if not defined JAR (
  echo ERROR: spring-mcp-guard-demo-0.2.0.jar not found next to this script ^(%DIR%^).
  echo Download it from https://github.com/sssjack/spring-mcp-guard/releases ^(v0.2.0^)
  pause
  exit /b 1
)

echo Starting spring-mcp-guard demo: %JAR%
echo Open http://localhost:8080 in your browser (Ctrl+C to stop).
echo If startup fails with "Port 8080 was already in use", stop the other process
echo or pick another port: run-demo.bat --server.port=8081
java -jar "%JAR%" %*
pause
