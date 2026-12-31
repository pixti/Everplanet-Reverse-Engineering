# GameConsole (개발용 GUI) · 데이터 CSV — 2026-10-05

TEST ONLY 도구. 실서버 기능이 아니며, 상태 표시는 기존 증거 수준을 그대로 쓴다.

## 2026-10-06 변경 (사용자 요청)
- **게임 채팅 `!` 명령 전부 삭제.** 남은 것은 `!콘솔` 하나 = GameConsole 창 열기 (서버 관리 포트로, 이미 열려 있으면 다시 안 엶). 다른 `!…` 는 보통 채팅으로 에코.
- **'[서버]' 채팅 알림 삭제.** 명령 응답 줄은 서버 로그 (`ADMIN>`) 와 GUI 로그 칸에만.
- 열기: ① 게임 채팅 `!콘솔` ② `RunGameConsole.bat` ③ `python tools/local_server/game_console.py --port 3399`.
- 새 메뉴 **위치 · 지역** (0.5 초 실시간, 관리 op `live`, 로그 안 남김): 현재 X/Y/Z (클라 PuChaPosNotify), 맵·HP·MP·버프, 클라가 보고한 지역 (PuChaEsNotify), 이 맵의 MoRegion 원 목록 (지역 ID·이름·반경·중심·거리·EventSpace·버프 효과), 좌표 입력 이동 (현재 맵), 선택 지역 중심 채우기, 지역 바로 밖으로 이동, 좌표 복사. 왼쪽 패널에도 X/Y/Z·지역 ID 상시 표시.
- HP / MP 조절 묶음 (전투 시뮬 · 위치 · 지역 페이지): 값 설정 (GameAdmin.set_hp_mp, op set_hp_mp, HP 1~최대 / MP 0~최대, HP/MP 아카이브 T1 형식), HP 10·30·50 %, MP 0·10·30·50 %, HP 피해, 전체 회복 — 포션 테스트용.
- selftest part31 갱신 (채팅 명령 없음 · PdChaSay 안 감 · `!콘솔` · live).

## 실행
1. 서버: `RunEverPlanetServer.bat` (관리 채널 127.0.0.1:3399 자동, 끄기 `--admin-port 0`)
2. GUI: `RunGameConsole.bat` (= `python tools/local_server/game_console.py`, CSV 없으면 먼저 생성)
3. CSV 다시 만들기: `python tools/export_data_csv.py` (출력 devdata/csv) (GUI 왼쪽 [데이터 다시 생성] 도 같음)

## 구조 — 채팅 명령과 GUI 가 같은 함수
```
게임 채팅 '!이동 260' → Conn._chat_command (문자열 파싱만) ┐
GameConsole [이동]   → admin_server (JSON) ─────────────────┴→ admin_service.GameAdmin.warp(260) → PdChaMoveZone
```
| 파일 | 역할 |
|---|---|
| tools/local_server/admin_service.py | **GameAdmin** — 모든 테스트 명령의 유일한 구현 (warp, unstuck, position, add_exp, add_marble, damage, die, heal, give_item, state, save, spawn_monster, aggro_nearest, dungeon_enter, planet_enter, status) |
| tools/local_server/admin_server.py | 관리 채널 (127.0.0.1, JSON 한 줄), 현재 게임 접속(Shared.game_conn)의 GameAdmin 호출, '[서버]' 응답 줄을 돌려줌. combat_sim(계산만), log_tail |
| tools/local_server/ep_server.py | `!` 명령 = 파서만 남김 (응답 문구·동작 그대로), `_say_server` 가 관리 채널 호출이면 응답 줄도 수집 |
| tools/local_server/game_console.py | tkinter GUI: 왼쪽 메뉴 + 오른쪽 (검색 → 분류 → 표 (최대 800행 표시, 열 클릭 정렬) → 선택 상세 → 실행 버튼) |
| tools/export_data_csv.py | CSV 생성기 (원본·카탈로그·서버 규칙에서 생성, 손으로 고치지 않음) |
| RunGameConsole.bat | GUI 실행 (ASCII) |

## CSV (devdata/csv - 원본 클라 Data 폴더와 겹치지 않게 분리; Windows 는 data = Data)
maps 455 · dungeons 78 · portals 682 · reactors 2,861 · items 22,943 · npcs 1,154 · monsters 1,668 · skills 4,415 · quests 2,337 · buffs 4,636 · titles 305 · achievements 533 · professions 67 · jobs 56 · events 95
network: request_packets 336 · request_audit 336 · response_packets 441 · summary.json
- 요청 패킷 수는 고정값이 아니라 proto-catalog 의 Pq/Pu 를 세어 냄 (현재 **336**; 다른 접두사로 클라가 보낸 클래스는 캡처에 0건 → 338 이 될 근거 없음). 관측 96 · 처리 86 · 관측·미처리 10 · 미관측 240.
- 맵 상태: 구현됨 (T1 스냅샷) 7 · 구현됨 (--uncaptured-maps 필요) 200 · 던전 입장 경로 228 · 미구현 (숫자 ID 규칙 UNKNOWN, 이벤트맵·아레나) 17 · 미구현 3
- 던전: 구현 완료/K 실기 확인 1 (i1) · DunNormal 일반 규칙/K 실기 미확인 70 · 이동만 7

## GUI 기능별 상태
| 메뉴 | 동작 | 상태 |
|---|---|---|
| 맵 이동 | 지역 버튼·검색·이동·좌표 이동 | 구현 완료 / **K 실기 확인** (GUI → 260 이동) |
| 던전 이동 | 던전 목록·입장 (= 포탈 입장 함수) | 구현 완료 / K 실기 미확인 (GUI 경유) |
| 몬스터 만들기 | 검색·현재 위치 생성·좌표 생성·어그로 | 구현 완료 / **K 실기 확인** (토토 방랑자 생성 → 선공) |
| 아이템 만들기 | 검색·분류·ID 직접 입력·생성 | 구현 완료 / **K 실기 확인** (서버 응답·로그) |
| 끼인 위치 | 맵 입구 / #start 재배치 | 구현 완료 / K 실기 미확인 (PuStuckOut 원본 의미 UNKNOWN, 대체 기능) |
| 직업 변경 | 직업 목록·현재 값 | **미구현** (정식 전직·강제 변경 모두 버튼 비활성) |
| 마이 플래닛 | 입장 / 나머지 상태 표시 | 입장 구현 완료 (GUI 경유 K 미확인), 나머지 클라 UI 전용·미구현 표시 |
| 전투 시뮬 | 계산만 (피팅 모델) / 실제 피해·사망·회복·어그로 | 계산 = 피팅 모델 (공식 UNKNOWN), 부활은 클라 창 |
| 이벤트 | events.csv | 데이터만 (서버 구현 0) |
| 데이터/패킷 | 통합 검색 12개 표, 코드 위치·관련 데이터·분석 문서 | 구현 완료 |
| ETC | 상태·위치·회복·저장·!마블·!경험치·!상태·채팅 명령 실행·서버 로그 | 구현 완료 |

## 검증
- selftest part31: `!이동 260` 과 GUI warp 의 PdChaMoveZone 바이트 동일, 좌표 이동 동일, `!아이템` 과 GUI item 결과 동일, 마블·경험치·회복·피해 같은 패킷, 테스트 몬스터 PcMonsterAppear 원본 리더 통과, 소켓 왕복, CSV 요청 수 = proto-catalog.
- selftest 1~31 ALL OK.
