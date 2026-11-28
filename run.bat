@echo off
setlocal
cd /d "%~dp0"

set "JAVAC_CMD=javac"
set "JAVA_CMD=java"

where javac >nul 2>nul
if errorlevel 1 (
    if exist "%USERPROFILE%\.jdks\ms-17.0.17\bin\javac.exe" (
        set "JAVAC_CMD=%USERPROFILE%\.jdks\ms-17.0.17\bin\javac.exe"
        set "JAVA_CMD=%USERPROFILE%\.jdks\ms-17.0.17\bin\java.exe"
    ) else (
        echo Could not find javac on PATH or in %USERPROFILE%\.jdks\ms-17.0.17\bin.
        exit /b 1
    )
)

if not exist out mkdir out

echo Compiling Hospital Management System...
"%JAVAC_CMD%" -cp "lib\h2-2.3.232.jar" -d out ^
    src\com\hospital\model\*.java ^
    src\com\hospital\db\*.java ^
    src\com\hospital\dao\*.java ^
    src\com\hospital\concurrent\*.java ^
    src\com\hospital\web\*.java ^
    src\com\hospital\HospitalApp.java

if errorlevel 1 (
    echo Compilation failed.
    exit /b 1
)

echo Running HospitalApp %*
"%JAVA_CMD%" -cp "out;lib\h2-2.3.232.jar" com.hospital.HospitalApp %*
