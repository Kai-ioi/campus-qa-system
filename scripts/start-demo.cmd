@echo off
setlocal
cd /d "%~dp0"
where java >nul 2>&1
if errorlevel 1 (
  echo Java 21 is required. Please check PATH.
  pause
  exit /b 1
)
if not defined PORT set PORT=8080
echo Campus QA v0.1.0 - local course demo
echo Open http://127.0.0.1:%PORT%/ after startup. Press Ctrl+C to stop.
java -jar "campus-qa-0.1.0.jar" --server.address=127.0.0.1
if errorlevel 1 pause
