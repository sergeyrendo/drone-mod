@echo off
call "%~dp0kvn.bat" runClient %*
set "clientExitCode=%errorlevel%"
pause
exit /b %clientExitCode%
