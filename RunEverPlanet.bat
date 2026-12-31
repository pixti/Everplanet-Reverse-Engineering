@echo off
chcp 65001 >nul
rem ============================================================================
rem  RunEverPlanet.bat - 최종 대상 한국 클라이언트 실행 (localhost 서버 접속)
rem
rem  실행 파일 : F:\dev\EverPlanet\GameClient.exe   (원본, 수정하지 않음)
rem              FileVersion 1,0,0,1842 / SHA256 82bbcf1082c9c7ca...
rem              (분석 문서의 "K 빌드"와 같은 파일임 - korean-client-analysis.md)
rem  작업 폴더 : F:\dev\EverPlanet   (Data\, GameClient.pin, DLL 을 상대 경로로 찾음)
rem  인자      : -login -loginserveraddr:127.0.0.1:3392
rem              - 두 문자열 모두 이 exe 안에 존재 (정적 확인)
rem              - T1 에서 쓰던 -noshield 1 : 이 exe 에 문자열 없음 -> 넣지 않음
rem              - T1 에서 쓰던 -profile:ep : T1 의 Profile\kr\ep.xml 용, 이 폴더에 Profile 없음 -> 넣지 않음
rem  환경변수  : 없음. EP_LAUNCH 는 T1 전용 수정 nmcogame.dll 의 검사이며 이 폴더의
rem              nmcogame.dll (2012 원본) 에는 없음 -> 설정하지 않음
rem  서버      : 먼저 RunEverPlanetServer.bat (127.0.0.1:3392) 를 실행해 두어야 함
rem
rem  주의: 이 exe 는 HShield (HShield\EhSvc.dll, AhnLab 전체 패키지) 초기화 코드를
rem        가상화 영역 안에 가지고 있음 (정적 분석). 실행 시 HShield 서비스/드라이버
rem        설치나 업데이트 시도가 일어날 수 있음. 관리자 권한(UAC) 요청이 뜰 수 있음.
rem        확인 없이 실행하려면:  RunEverPlanet.bat /y
rem ============================================================================
setlocal
cd /d F:\dev\EverPlanet
if not exist "F:\dev\EverPlanet\GameClient.exe" (
    echo [오류] F:\dev\EverPlanet\GameClient.exe 가 없습니다.
    exit /b 1
)
powershell -NoProfile -Command "if (Get-NetTCPConnection -LocalPort 3392 -State Listen -ErrorAction SilentlyContinue) { exit 0 } else { exit 1 }"
if errorlevel 1 (
    echo [오류] 127.0.0.1:3392 에서 대기 중인 서버가 없습니다. 먼저 RunEverPlanetServer.bat 를 실행하십시오.
    echo        서버 없이 실행하면 클라이언트가 "접속 오류 - 서버 점검 등의 사유로 접속할 수 없습니다" 창만 띄웁니다.
    pause
    exit /b 1
)
if /i not "%~1"=="/y" (
    echo 한국 클라이언트 F:\dev\EverPlanet\GameClient.exe 를 localhost 127.0.0.1:3392 로 실행합니다.
    echo 이 클라이언트는 HShield 초기화를 시도할 수 있습니다.
    choice /c YN /m "계속하시겠습니까"
    if errorlevel 2 exit /b 0
)
echo [%date% %time%] start GameClient.exe -login -loginserveraddr:127.0.0.1:3392 (cwd %cd%)
start "" "F:\dev\EverPlanet\GameClient.exe" -login -loginserveraddr:127.0.0.1:3392
endlocal
