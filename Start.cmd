@echo off
setlocal
cd /d "%~dp0"
set "APP=platform-server\target\boardgame-platform.jar"
set "JVM=java"
if defined JAVA_HOME set "JVM=%JAVA_HOME%\bin\java.exe"
if not exist "%APP%" (
    echo Building BoardgamePlatform...
    call mvn -B -ntp verify
    if errorlevel 1 goto failed
)
if /I "%~1"=="lan" (
    echo BoardgamePlatform - LAN mode - http://127.0.0.1:3231
    echo Use on trusted networks only. Press Ctrl+C to stop.
    "%JVM%" -jar "%APP%" --spring.profiles.active=lan
) else (
    echo BoardgamePlatform - http://127.0.0.1:8080
    echo Press Ctrl+C to stop.
    "%JVM%" -jar "%APP%"
)
if errorlevel 1 goto failed
exit /b 0
:failed
echo Startup failed. Check JDK 21, Maven and the port shown above.
pause
exit /b 1
