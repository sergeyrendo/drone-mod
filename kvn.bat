@echo off
setlocal
pushd "%~dp0" || exit /b 1
rem Prefer a project-local toolchain if present. Otherwise use JAVA_HOME and PATH.
for /d %%J in (".gradle\tools\jdk-21*") do if exist "%%~fJ\bin\javac.exe" set "JAVA_HOME=%%~fJ"
if exist ".gradle\tools\cargo\bin\cargo.exe" (
    set "CARGO_HOME=%CD%\.gradle\tools\cargo"
    set "RUSTUP_HOME=%CD%\.gradle\tools\rustup"
    set "PATH=%CD%\.gradle\tools\cargo\bin;%PATH%"
)
call gradlew.bat %*
set "result=%errorlevel%"
popd
exit /b %result%
