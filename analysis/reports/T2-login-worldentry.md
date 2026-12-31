# T2 로그인 → 서버 선택 → 캐릭터 선택 → 월드 진입 (실서버 캡처 분석)

- 세트: **T2 전용** (T1 결과와 혼합 금지). 세션 `analysis/net/T2-20260928-205605` (원본 `events.jsonl`/`decoded.jsonl` 은 로컬 전용, 계정 정보 포함 가능)
- 자동 보고서: `analysis/net/T2-20260928-205605/report.md` (`python tools/net_analyze.py <세션>`)
- 재현: 관리자 PowerShell `python tools/nettrace.py run --set T2 --wait GameClient.exe` → 런처로 정상 로그인 →
  `python tools/nettrace.py mark "..."` → 종료 후 `python tools/nettrace.py decode <세션>` → `python tools/net_analyze.py <세션>`
- 표기: 서버 주소 비기록(운영자 EP_HIDEIP). `<masked>` = 계정/인증/티켓/캐릭터 식별 값.

## 0. 캡처 유효성

| 항목 | 결과 | 상태 |
|---|---|---|
| 실행 exe | `C:\Program Files (x86)\AsiaSoft\EverPlanet\GameClient.exe` (런처가 설치 경로에서 실행) | CONFIRMED |
| 설치본 vs `EverPlanet_Free_Server_2` | 414 파일 중 HShield 로그 2개(HSUpChk.log, supdate.log)만 다름, GameClient.exe 동일 해시 `faf285ea…` | CONFIRMED |
| 코드 주소 | 메모리 코드가 T1 언패킹 exe와 훅 6곳 모두 바이트 일치 (`code-match`, 대기 0ms) → T2 언패킹 후 주소 = T1 | CONFIRMED (6곳 한정) |
| 디코딩 | 843개 중 837 성공, RTTI 클래스명 = 페이로드 해시 클래스 100% 일치. 실패 6 = PrChangeQuickSlot (에뮬레이터 런타임 전역 문제) | CONFIRMED |
| T2 폴더 변경 | 캡처 전후 `EverPlanet_Free_Server_2` 해시 불변 | CONFIRMED |
| 프로세스 | EverPlanetLauncher.exe → (부모 미기록 pid) → GameClient.exe → HSUpdate.exe (HackShield 업데이터 실행) | CONFIRMED (관측) |
| 소켓 | connect 2회 (로그인 서버 → 월드 서버), closesocket 6회 | CONFIRMED |
| mark | 사용자 입력 시각 기준이라 실제보다 늦음: 월드 데이터는 "캐릭터 선택" 구간 안에서 이미 모두 수신 | NOTE |

## 1. 접두사 ↔ 방향 (실측 59 클래스, 843 패킷)

| 접두사 | C2S | S2C | 결론 |
|---|---|---|---|
| Pq | 31 | 0 | **C2S 요청** — CONFIRMED (관측 범위) |
| Pr | 0 | 50 | **S2C 응답** — CONFIRMED. 단 요청 없이 오는 Pr 존재: PrQuestAccept ×5, PrChangeQuickSlot ×11 (월드 진입 시 상태 재생), PrCsGetBalance/Inventory 첫 수신도 Pq 전에 도착 |
| Pd | 0 | 676 | **S2C 데이터/알림** — CONFIRMED |
| Pu | 48 | 0 | **C2S 통지(응답 없음)** — CONFIRMED |
| Pc | 0 | 38 | S2C 로 관측 (PcFirstMessage, PcKeyAuthRequest, PcMonsterAppear, PcZoRemove) — 의미 미확정, LIKELY "공통/제어" |

Pq 에 대응 Pr 이 없는 경우: 없음 (관측된 모든 Pq 에 Pr 수신).

## 2. 확정된 로그인 → 월드 진입 메시지 흐름 (T2, 관측 순서)

### 연결 1: 로그인 서버
| # | 방향 | 메시지 | 디코딩 필드 (마스킹) | 비고 |
|---|---|---|---|---|
| 1 | S→C | PcFirstMessage | `[0, 0, 209, 0, "", <int>, <int>, ""]` | 연결 직후 서버가 먼저 송신. 209 의미 UNKNOWN |
| 2 | C↔S | PqSyncTick / PrSyncTick ×8 | Pq `[u32 클라 tick]`, Pr `[u64 서버 시각]` | 시간 동기화 8회 왕복 |
| 3 | C↔S | PqSyncDateTime / PrSyncDateTime | Pq `[]`, Pr `[1]` | |
| 4 | C→S | PqLogin | `[2, "", <str:23 masked>, <int>, <int>, <int>]` | 23자 문자열 = 런처가 넘긴 계정/토큰 (SUSPECTED) |
| 5 | S→C | PrLogin | `[0(결과), 1,1,1,1, <str:13 masked>, 8, 1, 186, …]` (159B) | 첫 필드 0 = 성공 (LIKELY) |
| 6 | S→C | PcKeyAuthRequest | `[""]` | **클라 응답 관측 안 됨** (PqKeyAuthRequest 미송신). 역할 UNKNOWN |
| 7 | C→S | PqWorldList | `[]` | |
| 8 | S→C | PrWorldList | `[1, 257, "Nova", 1, 1, 1]` | 월드 1개: id 257, 이름 "Nova" |
| 9 | C→S | PqWorldSelect | `[284819713]` | 선택 월드/채널 식별 (0x10FA0001) — 구조 UNKNOWN |
| 10 | S→C | PrWorldSelect | `[0, <u64 ticket masked>, 0]` | 결과 0 + 월드 서버 접속 티켓 (LIKELY) |
| 11 | — | closesocket → connect | | 월드 서버로 재접속 |

### 연결 2: 월드(게임) 서버
| # | 방향 | 메시지 | 디코딩 필드 (마스킹) | 비고 |
|---|---|---|---|---|
| 12 | S→C | PcFirstMessage | | 연결 1과 동일 절차 |
| 13 | C↔S | PqSyncTick/PrSyncTick ×8, PqSyncDateTime/Pr | | |
| 14 | C→S | PqWorldMoveIn | `[1, 0]` | |
| 15 | S→C | PrWorldMoveIn | `[0]` | 결과 0 |
| 16 | C→S | PqAuthLogin | `[<24B masked>]` | 티켓 제출 (SUSPECTED: #10 의 u64 와 관련) |
| 17 | S→C | PrAuthLogin | `[<24B masked>]` | |
| 18 | C→S | PqChaList | `[]` | |
| 19 | S→C | PrChaList | `[0, 1(캐릭터 수), <charId>, 0, <charname>, …, 외형 ItemTable ref(피부 251110001, 머리 251102003, 눈 251132021), 장비 ref(201012001/201022001/201032001/201402601)…]` | 캐릭터 선택창 데이터 |
| 20 | C→S | PqChaSelect | `[<44B masked>]` | |
| 21 | S→C | PrChaSelect | 3258B, 423 값: 이름, 레벨 9, 스탯, 장비/인벤토리(ItemTable + ItemStatPresetTable ref) … | **캐릭터 전체 상태** |
| 22 | S→C | PdVehicleAcquired `[1, 24000707, 65535]`, PdWorldBuffList, PrCsGetBalance, PrCsGetInventory, PdCsUnreadGift, PrEsaleSearch | | 부가 상태 (C→S PqEsaleSearch 1회 선행) |
| 23 | S→C | **PdChaMoveZone** | `[<16B zoneKey 01000000 05010000 …>, 261, 0, 268435457(=0x10000001 내 캐릭터 객체), 0, <12B 좌표>, …]` | 존 이동 지시 |
| 24 | C→S | PuNpcMapPosNotify `[]`, **PuChaMoveZoneAck** `[같은 zoneKey]` | | 맵 로딩 완료 확인 (LIKELY) |
| 25 | C→S | PqAchvInit, PqEsaleQueryMySales, PqCsGetInventory, PqCsGetBalance, PuChaPosNotify ×2, PuLeaveLog_Login | | |
| 26 | S→C | 월드 채우기: PdStatArchive, PdPortalAppear ×2, PdNpcAppear+PdNpcPosNotify ×4, **PdEnterEield `[261]`**, PrChangeQuickSlot ×11, PdFunEventInit/TimeChanged ×75, PdChangeLevel, PdReactorAppear+CreatedNotify ×58, PcMonsterAppear ×30, PrQuestAccept ×5, PrAchvInit ×2, PdAchvUpdateMission ×2, Pr(Esale/Cs)… | | 이후 PdIntelIdlePathMove(몬스터 이동) 반복, C→S PuChaPosNotify/PuLeaveLog_Position |

존 id 261 = 0x105 → MapDb `MapGroup n1`(에버그린) `Map id=5` "뮤렌 습지대"(권장 Lv 6–8, 캐릭터 Lv 9) — **LIKELY** (인코딩 `group<<8 | map`, 1건 관측).

## 3. 로컬 서버 최소 응답 (도출, 아직 미검증 → SUSPECTED)

관측된 인과 순서상 클라이언트가 **다음 단계로 진행하기 위해 기다린** 응답:
```
[로그인 연결]  PcFirstMessage → (PqSyncTick→PrSyncTick)* → PqSyncDateTime→PrSyncDateTime
              PqLogin→PrLogin(+PcKeyAuthRequest) → PqWorldList→PrWorldList → PqWorldSelect→PrWorldSelect(티켓)
[월드 연결]    PcFirstMessage → Sync* → PqWorldMoveIn→PrWorldMoveIn → PqAuthLogin→PrAuthLogin
              → PqChaList→PrChaList → PqChaSelect→PrChaSelect → PdChaMoveZone
              ← PuChaMoveZoneAck → PdEnterEield + 월드 객체(Pd*Appear) + 캐릭터 상태(PdStatArchive, PdChangeLevel, PrChangeQuickSlot…)
```
- 필수 여부는 **로컬 서버로 하나씩 빼 보기 전까지 확정 불가**. Cs(캐시샵)/Esale(거래소)/FunEvent/Achv 는 선택적일 가능성 LIKELY.
- 암호화 키: 이번 캡처는 평문 지점이라 키 교환 여부를 직접 보지 못함. PcFirstMessage 의 두 큰 정수가 키 시드일 가능성 SUSPECTED → TcpCom+0x10080/+0x44 값 추적 필요.

## 4. 관측된 GameDb/DTTB ID (T2, 월드 진입 시점)

런타임 맵 전역 → 테이블 (id 일치율, 이 세션 `lookup`): 0xea46cc Item, 0xea4590 ItemStatPreset, 0xea4694 **Npc**, 0xea4598 **Reactor**,
0xea463c **Region**, 0xea470c **Quest** (444/446), 0xea4708 **Vehicle**, 0xea4584 **Achv**, 0xea4560 **Buff**, 0xea46a0 **Skill**, 0xea46d0 **Monster** — CONFIRMED(런타임).
0xea4600, 0xea46c4, 0xea4704 = UNKNOWN.

| 테이블 | 패킷에서 직접 관측 (메시지) | 예 |
|---|---|---|
| NpcTable | PdNpcAppear / PdNpcPosNotify (field[1]) | 4010011 꼬마 조, 4010044 미미, 4010006 진, 4010008 토레스 |
| MonsterTable | PcMonsterAppear (field[1]) | 3010004 꼬마 토토, 3010005 빨간 토토, 3010009 토토 방랑자, 3010010 살금 고양이 |
| ReactorTable | PdReactorAppear / PdReactorCreatedNotify (field[1]) | 5010003 토토 둥지, 5010009 [39] 고사리, 15010002 에버그린 이속 리액터 |
| SkillTable | PdChangeLevel, PrChangeQuickSlot, PuCharUseSkill_Dd | 2020001 마법사 기본 공격, 2020002 얼음 화살, 2020003 화염구 |
| ItemTable | PrChaList, PrChaSelect, PdStatArchive, PdItemSpawn, PrCsGetInventory | 201012001 수습마법사 로브, 202010011 손질한 손톱(드롭), 204511009 잘 익은 토마토 |
| ItemStatPresetTable | PrChaSelect (장비 옵션) | 9009008 방어, 9000955 명예 |
| QuestTable | PrQuestAccept (field[0]) | 3574 너를 위한 쿠키, 3575 초보 여행자를 위한 두 번째 선물 |
| VehicleTable | PdVehicleAcquired | 24000707 초보 빨간 토토 인력거 |
| BuffTable | PdStatArchive | 1011001 빨간 토토 인력거 타기 |

필드 위치 의미 (관측 1세션 기반 **LIKELY**):
- 객체 인스턴스 id 상위 니블 = 종류: `0x1…` 플레이어(0x10000001), `0x3…` NPC, `0x4…` 리액터/몬스터/드롭 아이템, `0x6…` 포털.
- `PdNpcAppear = [instId, npcId, x, y, …]`, `PcMonsterAppear = [instId, monsterId, …, x, y, …]`, `PdReactorAppear = [instId, reactorId, …, <12B 좌표>, <16B 회전?>, …]`,
  `PdIntelIdlePathMove = [instId, x0, y0, x1, y1, ms, float]`, `PdItemSpawn = [instId, itemId, …, x, y, x, y, …]`, `PcZoRemove = [instId]`.
- `PdChangeLevel` 에 스킬 목록(id, 레벨) 쌍: `2020001,1 / 2020002,2 / 2020003,2 / 2020005,1 / 2020050,1`.

## 5. 파일/CHI 접근 (요약)
- attach 직후(클라 초기화): 파일 1,664회, .chi 334개 전부 열림, CHI 리소스 조회 3,718 (UI 스킨 등).
- 캐릭터 선택~월드 진입: CHI 리소스 조회 8,170 (맵/객체 리소스), 파일 새로 열기 9.
- [CONFIRMED] GameDb 전 테이블은 **초기화 구간(서버 선택 이전)에 1회** CHI 조회로 로드, 이후 구간에는 없음 (월드 진입 후 TexPropTable 만 추가).
  로드 순서: GameConstDb, LevelDb, MapDb, MapRegenRateTable, ZoneFxPresetDb, ProfessionDb, BuffTable, ItemStatCalcDb, ItemStatPresetTable,
  ItemSetTable, ItemTable, JobClassDb, RecipeTable, CombatStatPresetDb, SkillTable, VehicleTable, MonsterTable, NpcTable, ReactorTable,
  BreakableTable, CropTable, PlanetDb, TitleTable, CoupleTable, QuestTable, QuestGroupTable, Dun*/Rd* 테이블, RegionTable, AtlasDb,
  GuardianTable, BookTable, AchvTable, BingoTable, EieldDataTable, … AttendanceCalendarTable.
- [CONFIRMED] GameClient 명령줄 인자 5개, 그중 하나가 `-<옵션>:<IP>:<port>` 형식 → **서버 주소는 런처가 명령줄로 전달** (값은 로컬 events.jsonl 에만).

## 6. 미확인 / 다음
- PcKeyAuthRequest 역할, 암호화 키 설정 지점 (UNKNOWN)
- PqLogin 23자 문자열의 정체 (런처 토큰 vs 계정) — 런처 명령줄 관측 필요 (`--wait` 모드라 GameClient 명령줄은 events.jsonl `cmdline` 에만 로컬 보관)
- 수신 메시지 → 게임 핸들러 함수 매핑 (read fn 은 카탈로그에 있음, 디스패치 함수 미추적)
- 필수 메시지 최소 집합 (로컬 서버 실험 전까지 SUSPECTED)
- T1 동일 구간 캡처 후 비교 (T1 서버 정원 초과로 대기)
