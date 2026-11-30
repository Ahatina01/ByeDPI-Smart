@echo off
rem Downloads pinned native dependencies of ByeDPI Smart (Windows).
rem Requires curl and tar, both bundled with Windows 10 1803+.

setlocal enabledelayedexpansion

set "ROOT=%~dp0.."
set "APP_DIR=%ROOT%\app\src\main"
set "CPP_DIR=%APP_DIR%\cpp\byedpi"
set "JNI_DIR=%APP_DIR%\jni\hev-socks5-tunnel"

set "BYEDPI_REPO=hufrea/byedpi"
set "BYEDPI_SHA=ba532298de7b28cfe854aea83d061369d13ca290"
set "HEV_REPO=heiher/hev-socks5-tunnel"
set "HEV_SHA=4d6c334dbfb68a79d1970c2744e62d09f71df12f"
set "CORE_REPO=heiher/hev-socks5-core"
set "CORE_SHA=4be2e62"
set "TASKS_REPO=heiher/hev-task-system"
set "TASKS_SHA=8d83bbb"
set "LWIP_REPO=heiher/lwip"
set "LWIP_SHA=07dbf16"
set "YAML_REPO=heiher/yaml"
set "YAML_SHA=efa3611"

call :fetch %BYEDPI_REPO% %BYEDPI_SHA% "%CPP_DIR%" || goto :fail
call :fetch %HEV_REPO% %HEV_SHA% "%JNI_DIR%" || goto :fail
call :fetch %CORE_REPO% %CORE_SHA% "%JNI_DIR%\src\core" || goto :fail
call :fetch %TASKS_REPO% %TASKS_SHA% "%JNI_DIR%\third-part\hev-task-system" || goto :fail
call :fetch %LWIP_REPO% %LWIP_SHA% "%JNI_DIR%\third-part\lwip" || goto :fail
call :fetch %YAML_REPO% %YAML_SHA% "%JNI_DIR%\third-part\yaml" || goto :fail

echo Native dependencies are in place.
exit /b 0

:fetch
setlocal
set "REPO=%~1"
set "SHA=%~2"
set "DEST=%~3"
if exist "%DEST%\.fetched-sha" (
    for /f "usebackq delims=" %%i in ("%DEST%\.fetched-sha") do set "CURRENT=%%i"
    if "!CURRENT!"=="%SHA%" (
        echo Skip %REPO% @ %SHA% ^(already fetched^)
        exit /b 0
    )
)
echo Fetching %REPO% @ %SHA% -^> %DEST%
set "TMP=%TEMP%\byedpi-deps-%RANDOM%%RANDOM%"
mkdir "%TMP%"
curl -fsSL "https://codeload.github.com/%REPO%/tar.gz/%SHA%" | tar -xz -C "%TMP%"
for /f "delims=" %%i in ('dir /b "%TMP%"') do set "SRC=%%i"
if exist "%DEST%" rmdir /s /q "%DEST%"
for %%d in ("%DEST%") do if not exist "%%~dpd" mkdir "%%~dpd"
move "%TMP%\%SRC%" "%DEST%" >nul
rmdir /s /q "%TMP%"
echo %SHA%> "%DEST%\.fetched-sha"
exit /b 0

:fail
echo Failed to fetch native dependencies.
exit /b 1
