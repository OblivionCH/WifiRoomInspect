@echo off
REM ============================================================
REM  Classroom Inspect - rebuild APK
REM  Double click this file after editing rooms.json or code.
REM  Requires: JDK + Android SDK + Gradle already installed at
REM            C:\android-toolchain (see README.md)
REM
REM  Tip: run run-tests.bat first (lint + unit tests, ~1 min).
REM       Building without it is how bugs reach the phone.
REM ============================================================
chcp 65001 >nul
setlocal

set "JAVA_HOME=C:\android-toolchain\jdk-17.0.21.1+2"
set "ANDROID_HOME=C:\android-toolchain\android-sdk"
set "GRADLE=C:\android-toolchain\gradle-8.9\bin\gradle.bat"
set "PATH=%JAVA_HOME%\bin;%PATH%"

cd /d "%~dp0"

echo.
echo [1/3] Building release APK ...
call "%GRADLE%" assembleRelease --no-daemon --console=plain
if errorlevel 1 goto fail

echo.
echo [2/3] Copying APK to apk\ folder ...
if not exist "apk" mkdir "apk"
copy /y "app\build\outputs\apk\release\app-release.apk" "apk\app-release.apk" >nul

echo.
echo [3/3] Done.
echo.
echo   APK: %~dp0apk\app-release.apk
echo.
pause
exit /b 0

:fail
echo.
echo BUILD FAILED. Send the error above for help.
pause
exit /b 1
