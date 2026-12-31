# 한국 클라이언트 (F:\dev\EverPlanet\GameClient.exe) 실행 조건 — 런타임 확인 (2026-09-30)

대상: `F:\dev\EverPlanet\GameClient.exe` (build 1842, SHA256 82bbcf10…, 수정 없음 — 시험 전후 해시 동일). 분석 문서의 "K 빌드"와 같은 파일.
시험 방법: `tools/local_server/client_probe.py` 로 exe 를 직접 실행 (작업 폴더 F:\dev\EverPlanet, 환경변수 없음, `__COMPAT_LAYER=RunAsInvoker` = exe 의 requireAdministrator 매니페스트를 파일 수정 없이 invoker 권한으로 실행) + localhost 서버 로그 + 대화상자 문구 (`StringBag.bml.xml` @kr 원문으로 대조).
대화상자 문구가 로그에 깨져 기록되는 문제: 문구는 한국어 StringBag 원문과 글자 수·구조로 대조해 확정.

## 1. 시험 결과
| 인자 | 서버 국가 코드 | 결과 | 상태 |
|---|---|---|---|
| `-login -loginserveraddr:127.0.0.1:3392` | 209 | Mount → Nmco → Patch → localhost 접속 → "서버와 클라이언트의 국가 코드가 다릅니다." (invalidCountryCode) → 종료 코드 1 | CONFIRMED |
| 같음 | **118** | 국가 코드 검사 통과 → **Login 대화상자** (ID / Password / Remeber Password / Use Custom Server) | **CONFIRMED** — 한국 클라이언트 국가 코드 = 118 (0x76). 정적 분석 후보 (상수표 0x76 ↔ 코드페이지 949) 와 일치 |
| 같음 + ID 입력 후 OK (사용자) | 118 | `Nmco::login Error='존재하지 않는 아이디입니다'` | CONFIRMED |
| `-loginserveraddr:127.0.0.1:3392` 만 | 118 | localhost 접속 후 "파일을 직접 실행할 수 없습니다" (webLaunching) | CONFIRMED — `-login` (또는 `-passport:`) 필요 |
| `-login` 만 | 118 | "Connect..." 에서 대기, localhost 접속 없음 (기본 서버 = GameClient.pin 의 주소로 접속 시도) | CONFIRMED — `-loginserveraddr:` 필요 |
| `-passport:LOCALTEST -loginserveraddr:127.0.0.1:3392` (분석용) | 118 | webLaunching 통과 → `Nmco::login-passport Error='패스포트가 맞지 않습니다'` | CONFIRMED |
주의: 이전 실행이 남아 있으면 새 실행은 창 없이 ~5 초 뒤 종료 코드 1 (단일 인스턴스) — 시험 전 남은 프로세스 종료 필요.

## 2. 로그인 단계의 실제 구조 (런타임 + 정적)
- 로그인 대화상자 = 리소스 RT_DIALOG 105: 1002 ID, 1005 Password, 1007 Remeber Password, **1008 Use Custom Server** (런타임에 클라이언트가 **비활성화**, 클릭해도 변화 없음), 1003 주소칸 (비활성).
- OK → `Nmco::login` = `nmcogame.dll` (Nexon 정식 모듈 v2.5.26.0, SHA256 847517a2…, **T2 의 nmcogame.dll 과 동일 파일**) 이 Nexon 외부 서버 (20.194.34.243:80, 52.78.153.209:443, 52.84.150.x:443, 183.110.0.160:80 등) 로 인증 → 서비스 종료로 실패.
- **localhost 서버는 이 단계에서 PcFirstMessage 만 보냈고 클라이언트의 PqLogin 은 한 번도 오지 않음** (서버 로그 c1–c4). 즉 로그인 오류는 localhost 가 아니라 Nexon 인증 결과.
- T1 은 `nmcogame.dll` 이 135 KB 대체 DLL (같은 export 10 개, Nexon 서명 없음) 이라 Nexon 인증 없이 PqLogin 까지 진행됨.
- 실행 시 외부 연결: 위 Nexon 계열 IP 들 (nmcogame / 패치 확인). HShield 폴더 변경은 invoker 권한 실행에서 관찰되지 않음.

## 3. 확인된 필수 실행 조건
| 조건 | 값 | 근거 |
|---|---|---|
| 실행 파일 / 작업 폴더 | F:\dev\EverPlanet\GameClient.exe / F:\dev\EverPlanet | 실행 성공 |
| 인자 | `-login` (또는 `-passport:`) + `-loginserveraddr:127.0.0.1:3392` | 표 1 |
| 환경변수 | 없음 (EP_LAUNCH 불필요 — 원본 nmcogame 에 검사 없음) | 실행 성공 |
| 권한 | manifest requireAdministrator (bat 의 start → UAC) / 시험은 RunAsInvoker 로도 동작 | 실행 성공 |
| 서버 국가 코드 | 118 | 표 1 |
| 로그인 | Nexon 인증 (nmcogame.dll) 통과 필요 — **현재 막힌 지점** | 표 1, §2 |
