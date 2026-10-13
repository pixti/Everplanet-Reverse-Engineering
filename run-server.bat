@echo off
rem run-server.bat - build and start the Java server on 127.0.0.1:3392
rem  --country 118 = Korean client value; extra arguments are passed to the server
rem  reference data: ..\EverPlanet (override with --reference-root <path>)
rem  ASCII only (cmd breaks UTF-8 lines)
setlocal
cd /d "%~dp0"
call gradlew.bat installDist -q
if errorlevel 1 goto :fail
call build\install\everplanet-server\bin\everplanet-server.bat --reference-root ..\EverPlanet --country 118 %*
if errorlevel 1 goto :fail
endlocal
exit /b 0
:fail
echo.
echo [ERROR] build or server start failed - see the messages above.
pause
endlocal
exit /b 1
