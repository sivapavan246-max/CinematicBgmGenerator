@echo off
setlocal

rem === Cinematic BGM Note Generator - Startup Script ===
rem Requires: JDK 17+, MySQL 8+ running on localhost:3306

set "TOOLS_DIR=%~dp0..\..\.tools"

rem Use local portable JDK if available, otherwise system JDK
if exist "%TOOLS_DIR%\jdk-17\bin\java.exe" (
    set "JAVA_HOME=%TOOLS_DIR%\jdk-17"
    set "PATH=%TOOLS_DIR%\jdk-17\bin;%PATH%"
    echo Using portable JDK: %TOOLS_DIR%\jdk-17
) else (
    echo Using system JDK from JAVA_HOME=%JAVA_HOME%
)

rem MySQL connection defaults (override via environment variables)
if "%DB_URL%"=="" set "DB_URL=jdbc:mysql://localhost:3306/cinematic_bgm?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC"
if "%DB_USERNAME%"=="" set "DB_USERNAME=your_db_username"
if "%DB_PASSWORD%"=="" set "DB_PASSWORD=your_db_password"
if "%SERVER_PORT%"=="" set "SERVER_PORT=8080"

echo.
echo ============================================
echo   Cinematic BGM Note Generator
echo   Spring Boot + MySQL + Tone.js
echo ============================================
echo   Server Port: %SERVER_PORT%
echo   Database: %DB_URL%
echo   DB User: %DB_USERNAME%
echo ============================================
echo.

java -jar "%~dp0..\target\cinematic-bgm-generator-1.0.0.jar"
