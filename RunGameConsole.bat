@echo off
rem RunGameConsole.bat - developer GUI of the localhost server (TEST ONLY).
rem Start the server first (RunEverPlanetServer.bat; admin channel 127.0.0.1:3399).
rem ASCII ONLY in this file.
setlocal
cd /d "%~dp0"
set "PY="
if defined EP_PYTHON if exist "%EP_PYTHON%" set PY="%EP_PYTHON%"
if not defined PY if exist "%LOCALAPPDATA%\Programs\Python\Python313\python.exe" set PY="%LOCALAPPDATA%\Programs\Python\Python313\python.exe"
if not defined PY set "PY=python"
if not exist "devdata\csv\maps.csv" %PY% tools\export_data_csv.py
start "" %PY% tools\local_server\game_console.py %*
endlocal
