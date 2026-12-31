@echo off
rem ============================================================================
rem  RunKShimClient.bat - start the Korean client with the local nmcogame shim
rem  (EverPlanet_KShim) against the localhost server 127.0.0.1:3392.
rem
rem  Portable (2026-10-05): no fixed F:\dev path. KShim folder search order:
rem    1. env EP_KSHIM_DIR
rem    2. ..\EverPlanet_KShim   (folder next to this one - the usual layout)
rem    3. .\EverPlanet_KShim    (folder inside this one)
rem  A folder counts only if it holds GameClient.exe AND nmcogame.orig.dll (the
rem  backup made when the shim was deployed) - so the original client with the
rem  Nexon nmcogame.dll is never started by mistake.
rem  Start the server first (RunEverPlanetServer.bat).
rem  ASCII ONLY in this file: cmd breaks UTF-8 Korean lines into bogus commands.
rem ============================================================================
setlocal
cd /d "%~dp0"

set "KDIR="
if defined EP_KSHIM_DIR call :try "%EP_KSHIM_DIR%"
if not defined KDIR call :try "%~dp0..\EverPlanet_KShim"
if not defined KDIR call :try "%~dp0EverPlanet_KShim"
if not defined KDIR (
    echo [ERROR] KShim client folder not found.
    echo         Looked for GameClient.exe + nmcogame.orig.dll in:
    if defined EP_KSHIM_DIR echo           %EP_KSHIM_DIR%
    echo           %~dp0..\EverPlanet_KShim
    echo           %~dp0EverPlanet_KShim
    echo         Copy the EverPlanet_KShim folder next to this folder,
    echo         or set EP_KSHIM_DIR to its full path.
    goto :fail
)

netstat -ano -p tcp | findstr ":3392" | findstr LISTENING >nul
if errorlevel 1 (
    echo [ERROR] no server listening on 127.0.0.1:3392.
    echo         Start the server first: RunEverPlanetServer.bat
    goto :fail
)

set __COMPAT_LAYER=RunAsInvoker
echo [INFO] client : %KDIR%\GameClient.exe
echo [%date% %time%] launching KShim GameClient (localhost 127.0.0.1:3392) ...
start "" /D "%KDIR%" "%KDIR%\GameClient.exe" -login -loginserveraddr:127.0.0.1:3392
endlocal
exit /b 0

:try
if exist "%~f1\GameClient.exe" if exist "%~f1\nmcogame.orig.dll" set "KDIR=%~f1"
exit /b 0

:fail
echo.
pause
endlocal
exit /b 1
