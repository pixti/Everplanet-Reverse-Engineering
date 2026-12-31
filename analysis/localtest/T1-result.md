# 실험 A — T1 GameClient → localhost 로그인 서버 (2026-09-29 01:46)

로그: `tools/local_server/logs/client-20260929-014649.log`, `login-20260929-014633.log`, `listen13393-20260929-014633.log`
스크린샷: `analysis/localtest/T1-shot1.png` (월드 선택 창). 폴더 스냅샷: `T1-before.json` / `T1-after.json`.
실행: 비관리자 셸 → UAC 승인 → 관리자 권한 `client_probe.py --timeout 240 --kill` (자식 GameClient 에만 EP_LAUNCH 설정). 원본 파일 무수정.

| # | 항목 | 결과 |
|---|---|---|
| 1 | GameClient 경로 | `F:\dev\EverPlanet\EverPlanet_Free_Server\GameClient.exe` (cwd 동일 폴더) |
| 2 | 실행 인자 | `-noshield 1 -login -profile:ep -loginserveraddr:127.0.0.1:3392` |
| 3 | 환경변수 | `EP_LAUNCH=EPX1-9f3a7c21-7b4e-launch-ok` (그 외 변경 없음) |
| 4 | EP_LAUNCH 검사 | **통과** (종료/경고창 없음. 로딩창 `Login...` → `GameDb...` → `Start!` → `EverPlanet Client` 창) |
| 5 | TCP | **127.0.0.1:3392 ESTABLISHED** (프로세스 시작 0.285 s 후) |
| 6 | 서버가 받은 메시지 | PqSyncTick ×8, PqSyncDateTime, PqLogin (104 B), PqWorldList, PqWorldSelect(1) |
| 7 | 클라가 받은 메시지 | PcFirstMessage 57 B, PrSyncTick ×8, PrSyncDateTime, PrLogin 151 B, PrWorldList 36 B, PrWorldSelect 17 B (서버 송신 기준, 클라가 매번 다음 요청을 보냈으므로 파싱 성공으로 판단) |
| 8 | 마지막 프로토콜 단계 | 로그인 서버: PqWorldSelect/PrWorldSelect 완료 → 클라가 로그인 연결 종료 → 월드 서버(13393) 연결에서 첫 패킷 대기 중 실패 |
| 9 | WorldList 수신 | **예** — 화면에 `LocalTest(1)` 월드 표시 (상태 표기 "포화") |
| 10 | World Select 화면 | **도달** (스크린샷 확인), 사용자가 월드 클릭 → PqWorldSelect 전송 |
| 11 | 13393 접속 시도 | **예** — 127.0.0.1:13393 ESTABLISHED. 클라는 아무것도 보내지 않음(서버 선발신 PcFirstMessage 대기). 30 s 후 리스너 종료 → 클라 메시지창 `Connect: "Cannot Connect Server1! (FirstPacket)"` → 확인 후 종료코드 0 |
| 12 | 생성/변경 파일 | T1 폴더 380 파일 **변화 없음** (크기+mtime 재귀 비교). 로그는 `tools/local_server/logs/` 에만 |
| 13 | 실패 원인 | 로그인 단계는 실패 없음. 월드 진입 실패 = 월드 서버 미구현(13393 리스너는 기록만 하고 PcFirstMessage 를 보내지 않음) — 예상된 결과 |

관찰 메모
- [CONFIRMED] 런처 없이 EP_LAUNCH 수동 설정 + `-loginserveraddr:127.0.0.1:3392` 로 T1 GameClient 가 로컬 로그인 서버에 접속, 월드 선택까지 도달 (이번 1회 실행 기준).
- [CONFIRMED] 월드 서버도 서버가 먼저 PcFirstMessage 를 보내야 함 (클라 무송신 + "(FirstPacket)" 오류).
- [NOTE] 이번 PqLogin 은 104 B (loopback 재생 데이터는 50 B). 내용 차이 미분석.
- [NOTE] "포화" 표기는 PrWorldList 의 부하값 필드 영향으로 추정 (UNVERIFIED).
- [NOTE] 13393 연결과 PqWorldSelect 의 선후는 두 로그 기준시각 차이 때문에 ms 단위로 판정 불가. 13393 = 3392+10001 이기도 해서 PrWorldSelect 값 사용인지 기본 규칙인지 미확정 (다른 포트로 재시험하면 구분 가능).
