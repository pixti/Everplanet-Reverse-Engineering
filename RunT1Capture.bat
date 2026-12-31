@echo off
rem ============================================================================
rem  RunT1Capture.bat - play the T1 free server as a normal user while capturing (observation only)
rem  ASCII only: cmd reads .bat files in the console code page, UTF-8 Korean text breaks the parser.
rem
rem  - needs administrator rights (PlayEverPlanet.exe / GameClient.exe run elevated): right-click -> Run as administrator
rem  - tools\nettrace.py: both-direction packets + class names + sockets + marks; no game file is modified,
rem    packets are never altered or injected
rem  - output: analysis\net\T1-<time>\events.jsonl  (analysis\net\CURRENT points at the session)
rem  - marks from any terminal:  py -3.13 tools\nettrace.py mark "text"
rem  - stop: close the game, then Ctrl+C here
rem  - afterwards: py -3.13 tools\nettrace.py decode <session>  /  py -3.13 tools\state_timeline.py <session>
rem  - frida is installed for Python 3.13 only -> py -3.13
rem ============================================================================
setlocal
cd /d F:\dev\EverPlanet
net session >nul 2>&1
if errorlevel 1 (
    echo [ERROR] not elevated - right-click this file and choose "Run as administrator".
    pause
    exit /b 1
)
tasklist /FI "IMAGENAME eq GameClient.exe" | findstr /I "GameClient.exe" >nul
if not errorlevel 1 (
    echo [ERROR] a GameClient.exe is already running ^(e.g. the localhost Korean client^) - close it first.
    tasklist /FI "IMAGENAME eq GameClient.exe"
    pause
    exit /b 1
)
echo [*] T1 capture starting - log in and play normally when PlayEverPlanet.exe opens.
py -3.13 tools\nettrace.py run --set T1 --launcher EverPlanet_Free_Server\PlayEverPlanet.exe
echo.
echo [*] capture ended. session folder:
type analysis\net\CURRENT
echo.
pause
endlocal
