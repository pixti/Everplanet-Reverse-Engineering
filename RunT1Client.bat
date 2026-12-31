@echo off
rem RunT1Client.bat - start the T1 Thai reference client against localhost (collision comparison test)
rem   target : F:\dev\EverPlanet\EverPlanet_Free_Server\GameClient.exe  (no file is modified)
rem   args   : -noshield 1 -login -profile:ep -loginserveraddr:127.0.0.1:3392  (same form as the T1 launcher)
rem   env    : EP_LAUNCH = value the T1 nmcogame.dll checks (the launcher sets the same), this window only
rem   server : RunEverPlanetServer.bat --start-map 259  (same as K; the T1 exe ignores the country byte)
rem   RunAsInvoker like RunKShimClient.bat: no UAC elevation, so EP_LAUNCH reaches the client
setlocal
set TARGET=F:\dev\EverPlanet\EverPlanet_Free_Server\GameClient.exe
if not exist "%TARGET%" goto nofile
netstat -ano -p tcp | findstr ":3392" | findstr LISTENING >nul
if errorlevel 1 goto noserver
tasklist /FI "IMAGENAME eq GameClient.exe" | findstr /I "GameClient.exe" >nul
if not errorlevel 1 goto running
set EP_LAUNCH=EPX1-9f3a7c21-7b4e-launch-ok
set __COMPAT_LAYER=RunAsInvoker
echo [%date% %time%] launching T1 GameClient - localhost 127.0.0.1:3392 ...
start "" /D "F:\dev\EverPlanet\EverPlanet_Free_Server" "%TARGET%" -noshield 1 -login -profile:ep -loginserveraddr:127.0.0.1:3392
echo then: python tools\collision\collision_probe_detail.py --list
echo       python tools\collision\collision_probe_detail.py --attach PID --build T1 --duration 90
goto end

:nofile
echo [ERROR] not found: %TARGET%
goto fail
:noserver
echo [ERROR] no server listening on 127.0.0.1:3392 - start RunEverPlanetServer.bat --start-map 259 first
goto fail
:running
echo [ERROR] a GameClient.exe is already running - close it first so the probe attaches to the right one:
tasklist /FI "IMAGENAME eq GameClient.exe"
goto fail
:fail
pause
:end
endlocal
