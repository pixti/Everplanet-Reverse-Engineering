# 실험 B — T2 GameClient → localhost 로그인 서버 (2026-09-29 01:53)

로그: `tools/local_server/logs/client-20260929-015354.log`, 같은 시각대 `login-*.log` / `listen13393-*.log` (T1 실행 후 서버 재시작, 로그 분리)
스크린샷: `analysis/localtest/T2-shot1.png`. 스냅샷: `T2inst-before/after.json` (설치본), `T2F-before/after.json` (F: T2 폴더).
사용자 선택: F: 폴더가 아니라 런처가 평소 실행하는 **설치본**에서 실행 (GameClient.exe 해시 동일, WORK.md 39절).
하지 않은 것: GameClient 패치, HShield 우회(`-noshield` 미사용), EP_INTEGRITY 우회, 파일 변조, 무결성 검사 우회.

사전 정적 확인 (읽기만)
- T2 런처 → GameClient 인자 (T2 캡처 cmdline, 값 마스킹): `"-loginserveraddr:<T2 IP>:3431" "-passport:<TOKEN>"` — `-noshield`/`-login`/`-profile` 없음.
- T2 nmcogame.dll 은 T1 과 해시 다름, `EP_LAUNCH` 문자열 없음 → EP_LAUNCH 검사 없음 (LIKELY, 문자열 부재 기준).
- EP_INTEGRITY=enforce 는 EverPlanetLauncher.exe 의 기능(`.gates` 를 런처 프로세스 환경에만 적재 → 파일 검증/다운로드/격리). GameClient 자체 검사 아님.
- 런처 문자열 `-loginserveraddr:{host}:{port} -passport:{token}`, 게이트 `EP_CLIENT_EXE`, `EP_CLIENT_DIR`, `EP_SERVER_PORT`, `EP_HIDEIP*` 등은 런처 측 설정.

| # | 항목 | 결과 |
|---|---|---|
| 1 | GameClient 경로 | `C:\Program Files (x86)\AsiaSoft\EverPlanet\GameClient.exe` (cwd 동일) |
| 2 | 실행 인자 | `-loginserveraddr:127.0.0.1:3392 -passport:localtest` (런처 형식, 주소만 localhost, 토큰은 임의값) |
| 3 | 환경변수 | 변경 없음 (EP_LAUNCH 미설정) |
| 4 | EP_LAUNCH 검사 | 해당 없음 — 미설정 상태에서도 종료/경고 없이 진행 |
| 5 | TCP | **127.0.0.1:3392 ESTABLISHED** (시작 1.06 s 후, 로딩창 `Patch...` 표시 중) |
| 6 | 서버가 받은 메시지 | **없음** (C→S 0건) |
| 7 | 클라가 받은 메시지 | PcFirstMessage 57 B (서버 송신) |
| 8 | 마지막 프로토콜 단계 | PcFirstMessage 직후. PqSyncTick 도 보내지 않음 |
| 9 | WorldList 수신 | 아니오 |
| 10 | World Select 화면 | 미도달 |
| 11 | 13393 접속 시도 | 없음 |
| 12 | 생성/변경 파일 | 설치본: `HShield\HSUpChk.log` (1000→1250 B), `HShield\supdate.log` (8156→10195 B) — 시작 시각 01:53:55, HShield 업데이트 점검 동작. F: T2 폴더 414 파일 **변화 없음** |
| 13 | 실패 원인 | 클라 오류창 `Login: "Nmco::login-passport\nError='รหัสผ่านไม่ถูกต้อง'"` (= 비밀번호가 올바르지 않음) → 확인 후 종료코드 1. 임의 passport 토큰이 거부된 것으로 보임 |

판정
- [CONFIRMED] T2 도 실행 인자만으로 `-loginserveraddr:127.0.0.1:3392` 를 따라 localhost 에 TCP 연결하고 PcFirstMessage 를 받음. 무결성/런처 검사로 연결 전 종료되지 않음.
- [CONFIRMED] 그 뒤 `Nmco::login-passport` 오류로 로그인 진행 없이 종료. 서버는 C→S 메시지를 하나도 받지 못함.
- [UNKNOWN] passport 검증 위치 (nmcogame.dll 내부 형식 검사 / 외부 인증 / PcFirstMessage 이후 단계) 와, T1 과 달리 PqSyncTick 도 보내지 않은 이유. 우회 금지 범위라 추가 분석 안 함.
- [NOTE] HShield 는 켜진 채 실행됨 (로그 갱신). HSUpdate.exe 자식 프로세스는 이번 확인 시점(오류창 표시 중)에 보이지 않음. HShield 쪽 외부 통신 여부는 관찰 대상 PID 밖이라 미확인.
