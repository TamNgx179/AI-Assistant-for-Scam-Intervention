@echo off
REM Windows launcher for deploy/scripts/verify-infra.sh (needs Git for Windows and Docker Desktop).
REM Double-click it, or run it from cmd/PowerShell. Output is also saved to verify-infra-output.txt.
cd /d "%~dp0..\.."
set "GITBASH=%ProgramFiles%\Git\bin\bash.exe"
if not exist "%GITBASH%" (
  echo Git Bash not found at "%GITBASH%". Install Git for Windows.
  pause
  exit /b 2
)
"%GITBASH%" deploy/scripts/verify-infra.sh > deploy\scripts\verify-infra-output.txt 2>&1
set RC=%ERRORLEVEL%
type deploy\scripts\verify-infra-output.txt
echo.
echo exit code %RC%
pause
exit /b %RC%
