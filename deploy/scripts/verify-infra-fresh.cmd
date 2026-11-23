@echo off
REM Same as verify-infra.cmd but wipes local infra volumes first (verify-infra.sh --fresh).
cd /d "%~dp0..\.."
set "GITBASH=%ProgramFiles%\Git\bin\bash.exe"
"%GITBASH%" deploy/scripts/verify-infra.sh --fresh > deploy\scripts\verify-infra-output.txt 2>&1
type deploy\scripts\verify-infra-output.txt
pause
