@echo off
rem Builds the emulator and starts it. Double-click this file; the window asks for everything else.
setlocal
title MIB2 High emulator
cd /d "%~dp0"

rem A JDK of version 21, 22 or 23. Older ones cannot run the emulator, newer ones cannot keep the car's software away from this PC.
set "JDK="
if defined JAVA_HOME call :try "%JAVA_HOME%"
for %%V in (21 22 23) do for /d %%D in (
    "%ProgramFiles%\Eclipse Adoptium\jdk-%%V*"
    "%LocalAppData%\Programs\Eclipse Adoptium\jdk-%%V*"
    "%ProgramFiles%\Java\jdk-%%V*"
    "%ProgramFiles%\Microsoft\jdk-%%V*"
    "%ProgramFiles%\Amazon Corretto\jdk%%V*"
    "%ProgramFiles%\Zulu\zulu-%%V*"
    "%ProgramFiles%\BellSoft\LibericaJDK-%%V*"
) do call :try "%%~D"
for %%P in (javac.exe) do if not "%%~$PATH:P"=="" for %%Q in ("%%~dp$PATH:P..") do call :try "%%~fQ"
if not defined JDK (
    echo The emulator needs a JDK of version 21, 22 or 23, and none was found on this PC.
    echo Install "Temurin 21 (LTS), JDK" from https://adoptium.net and start this file again.
    pause
    exit /b 1
)

if not exist bin mkdir bin
if not exist logs mkdir logs
echo Building the emulator...
"%JDK%\bin\javac.exe" -nowarn -encoding UTF-8 --add-exports java.base/jdk.internal.org.objectweb.asm=ALL-UNNAMED --add-exports java.base/jdk.internal.org.objectweb.asm.commons=ALL-UNNAMED -d bin src\hgpc\*.java src\emu\*.java src\emu\arm\*.java src\emu\gles\*.java > logs\build.log 2>&1
if errorlevel 1 (
    type logs\build.log
    echo.
    echo The emulator could not be built.
    pause
    exit /b 1
)
start "" "%JDK%\bin\javaw.exe" @emu.args emu.EmuWindow
exit /b 0

:try
if defined JDK exit /b
if not exist "%~1\bin\javac.exe" exit /b
for /f "tokens=2 delims=. " %%V in ('""%~1\bin\javac.exe" -version 2^>^&1"') do for %%W in (21 22 23) do if "%%V"=="%%W" set "JDK=%~1"
exit /b
