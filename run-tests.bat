@echo off
REM ============================================================
REM  Classroom Inspect - run checks (lint + unit tests)
REM
REM  Double click before every release, or after any change to
REM  date / week / class-order logic.
REM
REM  Steps:
REM    1. lint              -> must print "No issues found."
REM    2. testDebugUnitTest -> must be 0 failed
REM
REM  Requires: JDK + Android SDK + Gradle at C:\android-toolchain
REM
REM  NOTE: keep this file ASCII-only and CRLF. cmd.exe in code page
REM  65001 loses sync on non-ASCII bytes and garbles later lines
REM  (symptom: "'ho' is not recognized as an internal command").
REM ============================================================
chcp 65001 >nul
setlocal

set "JAVA_HOME=C:\android-toolchain\jdk-17.0.21.1+2"
set "ANDROID_HOME=C:\android-toolchain\android-sdk"
set "GRADLE=C:\android-toolchain\gradle-8.9\bin\gradle.bat"
set "PATH=%JAVA_HOME%\bin;%PATH%"

cd /d "%~dp0"

echo.
echo ============================================================
echo  [1/2] lint
echo ============================================================
call "%GRADLE%" lint --console=plain
if errorlevel 1 goto fail

echo.
echo ============================================================
echo  [2/2] unit tests
echo ============================================================
call "%GRADLE%" testDebugUnitTest --console=plain
if errorlevel 1 goto fail

echo.
echo ============================================================
echo  OK - lint clean, all unit tests passed.
echo ============================================================
echo.
echo   lint report : app\build\reports\lint-results-debug.html
echo   test report : app\build\reports\tests\testDebugUnitTest\index.html
echo.
echo   Next: run rebuild-apk.bat to build the APK.
echo.
pause
exit /b 0

:fail
echo.
echo ============================================================
echo  FAILED - see the message above.
echo ============================================================
echo.
echo   Unit test failed? Open the HTML report for the full stack:
echo     app\build\reports\tests\testDebugUnitTest\index.html
echo.
echo   "ClassNotFoundException" with nothing obvious?
echo     app\build.gradle.kts must keep the ASCII classpath staging
echo     block (tasks.withType^<Test^>). Read unit-test guide, section 7.
echo.
pause
exit /b 1
