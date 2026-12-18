@echo off
setlocal
chcp 65001 >nul
for %%J in ("%~dp0jdk-17.0.21.1+2" "%USERPROFILE%\OneDrive\Документы\GitHub\jdk-17.0.21.1+2" "%USERPROFILE%\Downloads\jdk-17.0.21.1+2") do (
    if exist "%%~J\bin\javac.exe" (
        set "JAVA_HOME=%%~J"
        goto launch
    )
)
:launch
pushd "%~dp0" || exit /b 1
call gradlew.bat runClient %*
set "clientExitCode=%errorlevel%"
popd
pause
exit /b %clientExitCode%
