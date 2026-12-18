@echo off
chcp 65001 >nul
set "JAVA_HOME=%USERPROFILE%\OneDrive\Документы\GitHub\jdk-17.0.21.1+2"
cd /d "%~dp0"
cmd /k gradlew runClient
