@echo off
chcp 65001 >nul
title EverPlanet Pipeline Control Dashboard (127.0.0.1:3380)
echo [EverPlanet] Starting Local Autonomous Pipeline Control Dashboard...
echo   URL: http://127.0.0.1:3380
python "%~dp0server.py" --port 3380 --open-browser %*
if errorlevel 1 (
    echo.
    echo [ERROR] Dashboard server exited with an error.
    pause
)
