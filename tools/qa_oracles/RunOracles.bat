@echo off
chcp 65001 >nul
setlocal
echo [EverPlanet QA Oracles] 5대 정밀 검증 오라클 통합 실행 중...
python "%~dp0run_all_oracles.py" %*
endlocal
