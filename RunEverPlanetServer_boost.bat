@echo off
chcp 65001 >nul
setlocal
echo ==================================================
echo  EverPlanet local server - test stat override
echo ==================================================
echo.
echo [EXP] current character accumulated EXP = 335
set /p EXP_SET=New EXP (Enter=50000000, type 0 to skip):
if "%EXP_SET%"=="" set EXP_SET=50000000
echo.
echo [MARBLE] type the marble amount you SEE on screen, then the new value.
set /p MARBLE_FIND=Current marble on screen (Enter=skip):
if not "%MARBLE_FIND%"=="" set /p MARBLE_SET=New marble value:
echo.
echo [MOVE SPEED] float. only if you know the current value.
set /p MOVESPEED_FIND=Current move-speed value (Enter=skip):
if not "%MOVESPEED_FIND%"=="" set /p MOVESPEED_SET=New move-speed value:
echo.

set ARGS=--entry-batch zone --country 118 --log-name kshim-boost
if not "%EXP_SET%"=="0" set ARGS=%ARGS% --exp-find 335 --exp-set %EXP_SET%
if not "%MARBLE_FIND%"=="" set ARGS=%ARGS% --marble-find %MARBLE_FIND% --marble-set %MARBLE_SET%
if not "%MOVESPEED_FIND%"=="" set ARGS=%ARGS% --movespeed-find %MOVESPEED_FIND% --movespeed-set %MOVESPEED_SET%

netstat -ano -p tcp | findstr ":3392" | findstr LISTENING >nul
if not errorlevel 1 (
    echo.
    echo [ERROR] port 3392 is already in use.
    echo Another server is running. Close the OTHER server window first,
    echo then run ONLY this boost server. Do not run two servers at once.
    echo.
    pause
    exit /b 1
)
cd /d F:\dev\EverPlanet
echo [server] python tools\local_server\ep_server.py %ARGS%
echo (keep this window open while playing; close it or Ctrl+C to stop)
echo.
python tools\local_server\ep_server.py %ARGS%
echo.
echo (server stopped)
pause
endlocal
