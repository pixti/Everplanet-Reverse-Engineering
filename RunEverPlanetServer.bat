@echo off
rem ============================================================================
rem  RunEverPlanetServer.bat - start the localhost server (tools\local_server\ep_server.py)
rem
rem  - listens on 127.0.0.1:3392, map entry snapshots (--entry-batch zone)
rem  - log: tools\local_server\logs\ep-<date-time>.log (every packet)
rem  - --country 118 = Korean client value (209 = T1/T2 Thai reference, ep_server default)
rem  - --uncaptured-maps: maps without a capture can be entered (needed by "!warp" test commands)
rem  - extra arguments are passed to the server; close this window or Ctrl+C to stop it
rem
rem  Portable (2026-10-05):
rem  - working folder = the folder of this .bat (%~dp0), no fixed F:\dev\EverPlanet path
rem  - Python search order: env EP_PYTHON -> %LOCALAPPDATA%\Programs\Python\Python313\python.exe
rem    -> py -3 -> python  (Python 3 required; without numpy the server runs with collision OFF)
rem  - on failure the window stays open and shows the reason
rem  - ASCII ONLY in this file: cmd breaks UTF-8 Korean lines (even rem lines) into bogus commands
rem ============================================================================
setlocal
cd /d "%~dp0"

if not exist "tools\local_server\ep_server.py" (
    echo [ERROR] tools\local_server\ep_server.py not found under "%CD%".
    echo         Copy the whole EverPlanet folder ^(tools, analysis, extracted^), not only this .bat file.
    goto :fail
)
if not exist "extracted\official\GameDb" (
    echo [ERROR] extracted\official\GameDb not found under "%CD%" - the game data folder is required.
    goto :fail
)
if not exist "analysis\catalog" (
    echo [ERROR] analysis\catalog not found under "%CD%" - the analysis data folder is required.
    goto :fail
)

set "PY="
if defined EP_PYTHON if exist "%EP_PYTHON%" set PY="%EP_PYTHON%"
if not defined PY if exist "%LOCALAPPDATA%\Programs\Python\Python313\python.exe" set PY="%LOCALAPPDATA%\Programs\Python\Python313\python.exe"
if not defined PY (
    py -3 -c "import sys" >nul 2>&1
    if not errorlevel 1 set "PY=py -3"
)
if not defined PY (
    python -c "import sys; sys.exit(0 if sys.version_info[0] == 3 else 1)" >nul 2>&1
    if not errorlevel 1 set "PY=python"
)
if not defined PY (
    echo [ERROR] Python 3 not found.
    echo         Install Python 3 from https://www.python.org/downloads/ ^(check "Add python.exe to PATH"^),
    echo         or set EP_PYTHON to the full path of python.exe.
    goto :fail
)

echo [INFO] folder : %CD%
echo [INFO] python : %PY%
%PY% -c "import sys; print('[INFO] version: ' + sys.version.split()[0])"
%PY% -c "import numpy" >nul 2>&1
if errorlevel 1 echo [WARN] numpy not installed: server runs, collision is OFF.  ^(install: %PY% -m pip install numpy^)

%PY% tools\local_server\ep_server.py --entry-batch zone --country 118 --uncaptured-maps %*
if errorlevel 1 (
    echo.
    echo [ERROR] server exited with code %errorlevel%. See the messages above
    echo         and the newest file in tools\local_server\logs\.
    goto :fail
)
endlocal
exit /b 0

:fail
echo.
pause
endlocal
exit /b 1
