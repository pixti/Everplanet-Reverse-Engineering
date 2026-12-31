# T2 실서버 프로토콜 — 오프라인 분석 (세션 T2-20260928-205605)

- **세트: T2 전용.** T1 데이터와 혼합하지 않음. 추가 실행/캡처/주입/파일 수정 없이 기존 캡처만 분석.
- 입력: `analysis/net/T2-20260928-205605/{events.jsonl, decoded.jsonl, marks.txt}` (원본 로컬 전용 — 계정/티켓/서버 주소 포함 가능)
- 도구 재현: `python tools/nettrace.py decode <세션>` → `python tools/net_analyze.py <세션>` (자동 보고서 `<세션>/report.md`)
  디코더는 클라이언트 원본 `readObject`(0xbe83b0)를 Unicorn 으로 실행 (`tools/dttb_emu.py`), ID 사전 `analysis/dttb-csv/ids.tsv`.
- 마스킹: 계정/인증 문자열, 티켓, 캐릭터명, 서버 IP/포트(운영자 EP_HIDEIP 요청)는 기록하지 않음.
- 상태 표기: CONFIRMED / LIKELY / SUSPECTED / UNKNOWN / DISPROVEN / USER_OBSERVED.
- 시각 `t` = GameClient attach 후 ms (에이전트 시계). attach 는 런처 로그인 이후 (wall 78.8 s).

## 1. 데이터 개요 (CONFIRMED)

| 항목 | 값 |
|---|---|
| 패킷 | 843 (C2S 79 / S2C 764), 서로 다른 클래스 59 |
| 디코딩 | 837 / 843 바이트 완전 소비. RTTI 클래스명 = 페이로드 해시 클래스 843/843 |
| 실패 | PrChangeQuickSlot 6건 (11건 중) — 에뮬레이터 한계, 앞 4 필드는 다른 5건에서 복원 |
| 소켓 | connect 2 (로그인 서버 t=262, 월드 서버 t=85595), closesocket 6 |
| 실행 exe | `C:\Program Files (x86)\AsiaSoft\EverPlanet\GameClient.exe` ≡ T2 폴더 exe (sha256 `faf285ea…`) |

## 2. mark 구간 (marks.txt 는 UTF-8 로 온전 — 깨짐은 콘솔 표시 문제, CONFIRMED)

| # | mark (원문) | 기록 t | 실제 해당 네트워크 사건 | 판정 |
|---|---|---|---|---|
| 1 | T2 런처 로그인 | attach 이전 (wall 56.6) | GameClient 시작 후 즉시 로그인 서버 접속 t=262 | 런처 HTTPS 로그인은 런처 프로세스 → 미캡처 |
| 2 | 서버 선택 | 78 233 | PqWorldSelect t=81 339 (mark 3.1 s 뒤) | mark ≈ 동작 직전 |
| 3 | 캐릭터 선택 | 97 075 | PqChaSelect t=119 898 (mark 22.8 s 뒤) | mark 가 클릭보다 먼저 |
| 4 | 월드 진입 시작 | 131 151 | 월드 데이터는 이미 t=120 438–121 248 에 수신 완료 | mark 가 네트워크보다 늦음 |
| 5 | 월드 진입 완료 | 140 573 | 첫 이동 PuChaPosNotify(속도≠0) t=142 114 | 화면 조작 가능 시점 ≈ |

→ **네트워크 기준 구간 경계 (CONFIRMED)**:
`A 로그인 서버 [262–50 954]` → `B 월드 선택 [81 339–85 433]` → `C 월드 서버 인증·캐릭터 목록 [85 595–87 758]` →
`D 캐릭터 선택·월드 진입 [119 898–121 248]` → `E 플레이(이동·전투) [121 286–173 978]`.
USER_OBSERVED: 사용자는 월드 진입 뒤 추가 행동을 하지 않기로 했으나, 캡처에는 이동 35회와 스킬 공격 3회(몬스터 3마리 처치)가 기록됨 → E 구간을 전투 분석 자료로 활용.

## 3. 시간순 메시지 (민감값 마스킹, 반복 생략)

```
t       dir  class                     payload
262          [connect #1 로그인 서버]
2001    S>C  PcFirstMessage            <masked: [0,0,209,0,"",<int>,<int>,""]>
2100    C>S  PqSyncTick [clientTick]   ─┐ 8회 왕복, 각 Pr 수신 1~2 ms 뒤 다음 Pq
5771    S>C  PrSyncTick [serverEpochMs] ┘ (로그인 서버 응답 3.5~4.3 s/회)
33567   C>S  PqSyncDateTime []
37594   S>C  PrSyncDateTime [1]
37599   C>S  PqLogin <masked: [2, "", <str23>, <int>, <int>, <int>]>
40513   S>C  PrLogin <masked: [0(result), …, <str13>, …] 159B>
40723   S>C  PcKeyAuthRequest [""]            ← 클라 응답 없음
47497   C>S  PqWorldList []
50954   S>C  PrWorldList [1, 257, "Nova", 1, 1, 1]
81339   C>S  PqWorldSelect [0x10FA0101]
85433   S>C  PrWorldSelect [0, {ip,port,0x0101}, 0]
85437        [closesocket #1] → 85595 [connect #2 월드 서버 = PrWorldSelect 주소]
85752   S>C  PcFirstMessage
85797…  C↔S  SyncTick ×8 (응답 ~155 ms/회), SyncDateTime
87226   C>S  PqWorldMoveIn [1, 0]          87381 S>C PrWorldMoveIn [0]
87446   C>S  PqAuthLogin <masked 24B>      87608 S>C PrAuthLogin <masked 24B>
87611   C>S  PqChaList []                  87758 S>C PrChaList [0, 1, <charId>, 0, <charname>, …]
119898  C>S  PqChaSelect <masked 44B>      120083 S>C PrChaSelect [0, …] 3258B
120192  C>S  PqEsaleSearch
120237  S>C  PdVehicleAcquired [1, 24000707, 65535], PdWorldBuffList, PrCsGetBalance, PrCsGetInventory, PdCsUnreadGift
120438  S>C  PrEsaleSearch [0,…], PdChaMoveZone [zoneKey(1,0x105), 261, 0, 0x10000001, 0, pos(56.9,64.43,2.59), …]
120497  C>S  PuNpcMapPosNotify [], PuChaMoveZoneAck [zoneKey], PqAchvInit, PqEsaleQueryMySales, PqCsGetInventory,
             PqCsGetBalance, PuChaPosNotify ×2, PuLeaveLog_Login
120824  S>C  PdStatArchive, PdPortalAppear ×2, (PdNpcAppear+PdNpcPosNotify) ×4, PdEnterEield [261],
             PrChangeQuickSlot ×11, PdStatArchive ×3, (PdFunEventInit+TimeChanged) ×75, PdChangeLevel,
             (PdReactorAppear+CreatedNotify) ×58, PdStatArchive, PcMonsterAppear ×… , PrQuestAccept ×5,
             PrAchvInit ×2, PdAchvUpdateMission ×2, PrEsaleQueryMySales, PrCsGetInventory, PrCsGetBalance, PdChangeLevel
121117… C>S  PqCsGetInventory; PuLeaveLog_Position (8 s 주기)
121793…      S>C PdIntelIdlePathMove (몬스터 배회, 365회), PcMonsterAppear (시야 진입)
142114…      C>S PuChaPosNotify (이동 중 ~200 ms 간격)
148202  C>S  PuCharUseSkill_Dd [.., target=0x4000003D, skill 2020001 …]
148584  S>C  PdChangeLevel(피해/소모?) → 148788 PdStatArchive(대상 사망 기록) + PdIntelChangeState
             + PdChangeLevel(exp 2570) + PdItemSpawn(202010011) + PdSkillCast → 148988 PcZoRemove [0x4000003D]
(151072, 152184 에 같은 패턴 2회 더)
```

## 4. 접두사 의미 검증 (실측 대조)

| 접두사 | 기존 가설 | 실측 (C2S/S2C) | 판정 |
|---|---|---|---|
| Pq | 요청, C2S | 31 / 0 (14 클래스) | **CONFIRMED** C2S 요청. 모든 Pq 에 대응 Pr 수신 |
| Pr | 응답, S2C | 0 / 50 (16 클래스) | **CONFIRMED** S2C. 단 "요청에 대한 응답 전용"은 **DISPROVEN**: PrQuestAccept ×5, PrChangeQuickSlot ×11, 첫 PrCsGetBalance/PrCsGetInventory 가 대응 Pq 없이 수신 (월드 진입 시 상태 재생) |
| Pd | 데이터/알림, S2C | 0 / 676 (19 클래스) | **CONFIRMED** S2C 푸시 |
| Pu | 사용자 행동, C2S | 48 / 0 (6 클래스) | **CONFIRMED** C2S 이며 응답 메시지 없음 (단방향) |
| Pc | 미상 | 0 / 38 (4 클래스: FirstMessage, KeyAuthRequest, MonsterAppear, ZoRemove) | S2C 로 관측. 의미 **UNKNOWN** ("Pc=공통" 은 SUSPECTED) |
| Pi | 패킷? | 0 | 네트워크에 미관측. DTTB 스크립트 액션 클래스 (CONFIRMED, 기존). "Pi=S2C 패킷" 가설은 이번 세션에서 근거 없음 → SUSPECTED 유지 |

요청→응답 선행 (CONFIRMED, 간격 실측): 클라는 Pr 수신 후 1–5 ms 안에 다음 Pq 전송 (SyncTick→SyncTick, PrSyncDateTime→PqLogin 5 ms,
PrSyncDateTime→PqWorldMoveIn 2 ms, PrAuthLogin→PqChaList 3 ms). 사용자 조작 단계만 수십 초 (PrWorldList→PqWorldSelect 30.4 s, PrChaList→PqChaSelect 32.1 s).

## 5. 상태 머신 (로그인 → 월드 진입)

```
S0 DISCONNECTED
  └─ 클라: TCP connect (주소 = 런처가 GameClient 명령줄로 전달, CONFIRMED)
S1 LOGIN_HANDSHAKE     S→C PcFirstMessage (서버 선송신, CONFIRMED)
  └─ 클라: PqSyncTick ×8 (각 PrSyncTick 대기) → PqSyncDateTime → PrSyncDateTime
S2 LOGIN_AUTH          C→S PqLogin → S→C PrLogin(result=0) [+ S→C PcKeyAuthRequest]
S3 WORLD_LIST          C→S PqWorldList → S→C PrWorldList(worlds)
S4 WORLD_SELECT        (사용자) C→S PqWorldSelect(worldKey) → S→C PrWorldSelect(result, {ip,port,worldId})
  └─ 클라: closesocket, 새 주소로 connect
S5 WORLD_HANDSHAKE     S→C PcFirstMessage → Sync ×8 → SyncDateTime  (S1 과 동일 절차)
S6 WORLD_MOVE_IN       C→S PqWorldMoveIn → S→C PrWorldMoveIn(0)
S7 WORLD_AUTH          C→S PqAuthLogin(ticket) → S→C PrAuthLogin
S8 CHAR_LIST           C→S PqChaList → S→C PrChaList(characters)
S9 CHAR_SELECT         (사용자) C→S PqChaSelect → S→C PrChaSelect(전체 캐릭터 상태)
                       (+ S→C 부가상태: PdVehicleAcquired, PdWorldBuffList, PrCs*, PdCsUnreadGift, PrEsaleSearch)
S10 ZONE_TRANSFER      S→C PdChaMoveZone(zoneKey, mapId, 내 instId, 위치)
  └─ 클라: PuChaMoveZoneAck(zoneKey) (59 ms 후), PuNpcMapPosNotify
S11 ZONE_POPULATE      S→C PdEnterEield(mapId) + Pd*Appear(포털/NPC/리액터/몬스터) + 캐릭터 상태
                       (PdStatArchive, PdChangeLevel, PrChangeQuickSlot, PrQuestAccept 진행중 퀘스트, PrAchvInit …)
S12 IN_WORLD           C→S PuChaPosNotify(이동), PuLeaveLog_Position(8 s), Pu/Pq 행동
                       S→C PdIntelIdlePathMove(몬스터 AI), PcMonsterAppear/PcZoRemove(시야), 전투 결과 …
```
- 반드시 선행되어야 하는 응답 (관측상 클라가 기다림, CONFIRMED): PrSyncTick(×8) → PrSyncDateTime → PrLogin → PrWorldList → PrWorldSelect →
  (재접속) PrSyncTick(×8) → PrSyncDateTime → PrWorldMoveIn → PrAuthLogin → PrChaList → PrChaSelect → PdChaMoveZone.
- 순서는 CONFIRMED 이나 **각 메시지를 빼면 클라가 멈추는지(필수성)는 미실험 → SUSPECTED**.
- PcKeyAuthRequest: 클라 응답 없음, 역할 UNKNOWN. 암호화 키 설정 여부 UNKNOWN (평문 지점 캡처).
- **Heartbeat/keepalive**: 서버→클라 주기 메시지 없음. 클라→서버 `PuLeaveLog_Position` 정확히 ~8 000 ms 주기 (7회: 121286, 129336, 137287, 145287, 153288, 161307, 169321) — CONFIRMED 주기, keepalive 역할은 LIKELY.
  SyncTick 은 접속 직후 8회뿐 (주기 아님, CONFIRMED).

## 6. 필드 의미

| 필드 | 메시지/위치 | 근거 | 상태 |
|---|---|---|---|
| 클라 틱(ms) | PqSyncTick[0], PuChaPosNotify[0], PuCharUseSkill_Dd[1] | 값 차이 = 캡처 시간 차이 (±1 ms) | CONFIRMED |
| 서버 시각 (Unix epoch ms) | PrSyncTick[0] = 1790596649202 = 2026-09-28 20:57:29.2 | 캡처 시각 일치 | CONFIRMED |
| 결과 코드 | PrLogin[0], PrWorldSelect[0], PrWorldMoveIn[0], PrChaList[0], PrChaSelect[0], PrEsaleSearch[0], PrCsGetInventory[0] = 0 | 모두 성공 흐름에서 0 | LIKELY (실패값 미관측) |
| 계정/토큰 | PqLogin[2] (23자 문자열) | 런처 전달 값으로 추정 | SUSPECTED (정체 UNKNOWN) |
| 월드 | PrWorldList = [count 1, worldId 257(0x101), name "Nova", 1,1,1] | | CONFIRMED (구조), 뒤 3값 UNKNOWN |
| 월드 선택 키 | PqWorldSelect[0] = 0x10FA0101 — 하위 16bit 0x0101 = worldId | | LIKELY / 상위 0x10FA UNKNOWN |
| 월드 서버 주소 | PrWorldSelect[1] (u64) = IPv4 4B(네트워크 순서) + port u16 LE + u16 0x0101 | 두 번째 connect 목적지와 바이트 일치 | **CONFIRMED** |
| 인증 티켓 | PqAuthLogin / PrAuthLogin 24B, PqChaSelect 44B | | UNKNOWN (마스킹) |
| 캐릭터 id | PrChaList[2], PrChaSelect[18] (같은 값) | | LIKELY |
| 레벨 | PrChaList[12]=9, PrChaSelect[4]=9, PdChangeLevel (mask 01…) [2]=9, PuLeaveLog_Position u32[0]=9 | | LIKELY |
| 경험치 | PrChaSelect/PdChangeLevel 1670 → 처치마다 2570 → 3320 → 4220; PuLeaveLog_Position u32[1] 동일 값 | 처치 직후 증가 | **CONFIRMED** (값 이동), 필드명 LIKELY |
| 3 999 000 계열 | PdChangeLevel 마지막 값 4 000 000 → 처치마다 −1000 | | UNKNOWN (피로도/보너스 풀?) |
| 존 키 | PdChaMoveZone[0] = PuChaMoveZoneAck[0] = 16B `01000000 05010000 …` | 클라가 그대로 반송 | CONFIRMED (echo) |
| 맵 id | PdChaMoveZone[1] = PdEnterEield[0] = 261 = 0x105 → MapDb n1:5 "뮤렌 습지대"; MonsterTable b37 에도 0x105 | 인코딩 group<<8\|map | LIKELY |
| 인스턴스 id | 0x10000001 내 캐릭터, 0x3000001x NPC, 0x2100001x NpcPosNotify, 0x4…… 리액터/몬스터/드롭, 0x6000000x 포털 | 메시지별 일관 | LIKELY |
| 위치 | PdChaMoveZone 좌표 float3 (56.9, 64.43, 2.59); PuChaPosNotify[6..7] = float×100 (5689, 6443); NPC/몬스터/드롭/경로 좌표 = float×4 (예: 7061/25 = 282 = 스킬 대상좌표) | 수치 대응 2건+ | LIKELY |
| NPC id | PdNpcAppear[1], PdNpcPosNotify[1] | NpcTable id | CONFIRMED |
| 몬스터 id | PcMonsterAppear[1] | MonsterTable id | CONFIRMED |
| 리액터 id | PdReactorAppear[1], PdReactorCreatedNotify[1] | ReactorTable id | CONFIRMED |
| 퀘스트 id | PrQuestAccept[0] (월드 진입 시 5개: 3575, 3574, 5111, 1, 39) | QuestTable id | CONFIRMED (id), "진행 중 퀘스트 목록" LIKELY |
| 아이템 id | PrChaList/PrChaSelect 장비·인벤토리(`ref 0xea46cc`), PdItemSpawn[1], PrCsGetInventory | ItemTable id | CONFIRMED |
| 인벤토리 레코드 | PrChaSelect: `69, itemId, …` (장비/단품, ItemStatPreset ref 동반) / `71, itemId, count, …` (스택) | 36개 레코드 | LIKELY |
| 스킬 | PdChangeLevel 스킬 목록 (id, 레벨) 쌍; PrChangeQuickSlot [1, slot, 1, skillId]; PuCharUseSkill_Dd 스킬 2020001 | SkillTable id | CONFIRMED (id), 슬롯 의미 LIKELY |
| 15바이트 마스크 | PdStatArchive[0], PdChangeLevel[0], PdSkillCast[0], PrChaSelect[1]; 정적 카탈로그에서 Pr(인벤/퀘스트/상점) 꼬리 `b15 u8` | 뒤 필드 수가 마스크마다 다름 | LIKELY "변경된 스탯 비트마스크 + 값" |

## 7. DTTB/GameDb 연결 사례 (CONFIRMED = 패킷 값이 해당 테이블 id 와 정확히 일치 + 문맥 일치)

- **몬스터 처치 → 드롭 → MonsterTable 드롭표 (CONFIRMED)**:
  | 대상 inst | monsterId (PcMonsterAppear) | 드롭 (PdItemSpawn) | MonsterTable b31 드롭 목록 (itemId, 확률/2^20) |
  |---|---|---|---|
  | 0x4000003D | 3010010 살금 고양이 | 202010011 손질한 손톱 | 204511001 (0.20), **202010011** (0.30) |
  | 0x40000044 | 3010009 토토 방랑자 | 204511009 잘 익은 토마토, 204524002 재배용 토마토 씨앗 | **204511009** (0.70), 202010007 (0.12), **204524002** (0.04) |
  | 0x40000040 | 3010010 살금 고양이 | (없음) | 확률 드롭과 모순 없음 |
  → MonsterTable **b31 = 드롭 테이블** (item id, 수량?, 확률 = 값/1 048 576) — 항목 구조 LIKELY, 드롭 대응 CONFIRMED.
- **MonsterTable b37 = 출현 맵(존) 목록** (LIKELY): 3010010 → [261=0x105], 3010004 → [0x104, 0x105, 0x107], 캡처 맵 0x105 에서 두 몬스터 모두 관측.
- **Quest 39 "고사리 대사리" ↔ Reactor 5010009 "[39] 고사리" / 5010010 "[39] 대사리"**: 진행 중 퀘스트(PrQuestAccept 39) 와 같은 맵에 해당 리액터 출현 → 이름 규칙 "[퀘스트id]" 로 퀘스트 전용 리액터 (LIKELY).
- NpcTable: 4010011 꼬마 조, 4010044 미미, 4010006 진, 4010008 토레스 (PdNpcAppear). ReactorTable: 5010003 토토 둥지 외 6종.
- SkillTable: 2020001 마법사 기본 공격(사용), 2020002/2020003/2020005/2020050 (보유·퀵슬롯). VehicleTable 24000707, BuffTable 1011001 (탈것 버프, PdStatArchive).
- ItemTable ↔ ItemStatPresetTable: 장비 레코드마다 프리셋 ref (예: 201012001 수습마법사 로브 + 9009008 방어).
- 런타임 조회 맵 (lookup 이벤트): 0xea4694 Npc, 0xea4598 Reactor, 0xea463c Region, 0xea470c Quest, 0xea4708 Vehicle, 0xea4584 Achv,
  0xea4560 Buff, 0xea46a0 Skill, 0xea46d0 Monster, 0xea46cc Item, 0xea4590 ItemStatPreset — CONFIRMED. 0xea4600/0xea46c4/0xea4704 UNKNOWN.
- 주의 (DISPROVEN 사례): 1 000 미만 정수와 QuestTable id 일치(예: PrChaSelect 의 2, 24, 69…)는 우연 일치 — 연결 근거로 쓰지 않음.

## 8. 이번 세션에서 **관측되지 않은** 요청 계열 (정적 골격만, UNKNOWN)

| 계열 | 메시지 (정적 카탈로그 골격) |
|---|---|
| 캐릭터 생성/삭제 | PqChaCreate `b32 ws u32 u8 u32 u32 u8 u32 u8` / PrChaCreate, PqChaDelete / PrChaDelete |
| NPC 대화 | PuNpcInteractHello `u32`, PuNpcInteractQuery `u32 ws`, PuNpcInteractSelect `u64`, PuNpcInteractAction `u64`, PuNpcInteractService `u64` → S2C PdNpcInteractResponse `u32 u32 u32 u32 u8 u8 ws ws n n u8 u8`, PdNpcInteractAction |
| 퀘스트 | PqQuestAccept `u32 ws` / PrQuestAccept `u32 u32 u32 b15 u8`, PqQuestReport / PrQuestReport, PqQuestCancel / Pr, PdQuestUpdateMission |
| 상점/인벤 | PqShopBuy / PrShopBuy, PqShopSell / PrShopSell, PqInvenUse / PrInvenUse, PqInvenMove … |
| 포털 이동 | PuEnterPortal `u32`, PdEnterPortalError, PdChaMoveZone (재사용 예상) |
→ Pu 는 응답 없는 C2S, 결과는 Pd 로 오는 패턴 (PuNpcInteract* → PdNpcInteract*) — 방향은 이번 실측 규칙상 LIKELY, 실제 흐름 UNKNOWN.

## 9. 결론 — 원본 서버 없이 로컬 싱글플레이를 실행하려면 무엇을 구현해야 하는가

현재 근거 수준: 프레이밍·직렬화·메시지 목록은 CONFIRMED (정적+실측), 흐름 순서 CONFIRMED (T2 1세션), 개별 메시지 필수성은 SUSPECTED.

### 9.1 전송 계층 (CONFIRMED 사양)
1. **TCP 서버 2개 역할** (한 프로세스·두 포트로 충분): 로그인 서버(주소는 GameClient 명령줄 인자), 월드 서버(주소는 PrWorldSelect 에 IP+port 로 넣어 줌).
2. **프레이밍**: 키 K=0 이면 `u32 len | body`. K≠0 이면 `len^K^0xf834a608 | enc(body) | cs^K^0xc9f84a90`, 패킷마다 K+=0x1473f19 (정적 분석).
   → 로컬 서버는 **평문 모드(K=0) 유지가 가능한지** 먼저 확인 필요 (키 설정 지점 UNKNOWN — PcFirstMessage 의 큰 정수 2개가 후보, SUSPECTED).
3. **직렬화**: `u32 클래스해시 + 필드` — 클라 원본 직렬화기와 왕복 검증된 862 클래스 카탈로그 사용 (`analysis/net/proto-catalog.json`). 해시 = `h*0x1003f+ch & 0x7fffffff`.
   서버 구현에는 각 메시지의 **필드 순서/조건(마스크) 사양**이 필요 → 이미 확보한 원본 read/write 함수 주소로 메시지별 사양 추출이 다음 작업.

### 9.2 최소 서버 상태 (데이터 모델)
| 상태 | 필요한 값 (이번 캡처에서 관측된 것) | 출처 |
|---|---|---|
| 계정 | 로그인 식별자 (단일 사용자면 고정) | PqLogin |
| 월드 목록 | 1개 (id 257, 이름) | PrWorldList |
| 캐릭터 | id, 이름, 직업/외형(피부·머리·눈 ItemTable id), 레벨, exp, 스탯들, 장비(ItemTable+ItemStatPreset), 인벤토리(스택 수량), 퀵슬롯, 스킬 목록(SkillTable id+레벨), 진행 중 퀘스트, 탈것, 버프, 현재 맵·좌표 | PrChaList, PrChaSelect, PdChangeLevel, PrChangeQuickSlot, PrQuestAccept, PdVehicleAcquired, PdStatArchive, PdChaMoveZone |
| 맵 인스턴스 | 맵 id(MapDb), 포털, NPC 배치(NpcTable id+좌표), 리액터 배치(ReactorTable id+좌표), 몬스터 스폰(MonsterTable id, b37 출현 맵) | PdPortalAppear, PdNpcAppear, PdReactorAppear, PcMonsterAppear |
| 객체 id 할당 | 종류별 상위 니블 규칙 (1 플레이어/3 NPC/4 리액터·몬스터·드롭/6 포털) | 관측 (LIKELY) |
| 게임 규칙 데이터 | 드롭표(MonsterTable b31), 경험치 증가, 스킬 효과 | DTTB (클라에 이미 존재) + 서버 로직 |

**NPC/리액터/몬스터 배치 좌표는 클라이언트 GameDb 에 없는 것으로 보임 (서버가 Pd*Appear 로 전송) → 로컬 서버가 배치 데이터를 가져야 함**
(현재 확보 경로: 실서버 캡처의 Appear 메시지 수집, 또는 클라 리소스 .xs/.nav 해석 — UNKNOWN).

### 9.3 단계별 필수 처리 (패킷/상태 전이)
| 단계 | 서버가 받으면 | 서버가 보내야 할 것 (관측 기준) | 근거 |
|---|---|---|---|
| 1 접속 | TCP accept | **PcFirstMessage** (서버 선송신) | CONFIRMED 순서 |
| 2 동기화 | PqSyncTick ×N | PrSyncTick[서버 epoch ms] 즉시 (8회) | CONFIRMED |
| | PqSyncDateTime | PrSyncDateTime[1] | CONFIRMED |
| 3 로그인 | PqLogin | PrLogin[result 0, 계정 정보…] (+PcKeyAuthRequest 필요 여부 UNKNOWN) | CONFIRMED 순서 / 필드 일부 UNKNOWN |
| 4 월드 목록 | PqWorldList | PrWorldList[1, worldId, 이름, …] | CONFIRMED |
| 5 월드 선택 | PqWorldSelect | PrWorldSelect[0, {로컬IP, 월드포트, worldId}, 0] → 클라 재접속 | CONFIRMED |
| 6 월드 접속 | TCP accept | PcFirstMessage → Sync ×8 → SyncDateTime (2단계 반복) | CONFIRMED |
| 7 월드 입장 | PqWorldMoveIn | PrWorldMoveIn[0] | CONFIRMED |
| 8 인증 | PqAuthLogin | PrAuthLogin[24B] (검증 없이 반송 가능한지 UNKNOWN) | CONFIRMED 순서 |
| 9 캐릭터 목록 | PqChaList | PrChaList[0, n, 캐릭터…] (0개면 생성 흐름 PqChaCreate — 미관측) | CONFIRMED / 생성 UNKNOWN |
| 10 캐릭터 선택 | PqChaSelect | PrChaSelect[0, 전체 상태] → **PdChaMoveZone**(zoneKey, mapId, instId, 위치) | CONFIRMED |
| 11 맵 로드 확인 | PuChaMoveZoneAck | PdEnterEield[mapId] + 포털/NPC/리액터/몬스터 Appear + 상태(PdStatArchive, PdChangeLevel, PrChangeQuickSlot, PrQuestAccept…) | CONFIRMED 순서 / 최소 집합 SUSPECTED |
| 12 선택적 | PqAchvInit, PqEsale*, PqCsGet* | 각 Pr (빈 결과) — 생략 가능성 LIKELY, 그러나 응답 대기 여부 UNKNOWN → 안전하게 빈 응답 | SUSPECTED |
| 13 이동 | PuChaPosNotify, PuLeaveLog_Position | 응답 불필요 (관측상 없음), 서버는 위치 상태만 갱신 | CONFIRMED (응답 없음) |
| 14 전투 | PuCharUseSkill_Dd(target inst, skillId) | PdChangeLevel/PdStatArchive(피해·사망), exp 갱신 PdChangeLevel, PdItemSpawn(드롭표 확률), PdSkillCast, PcZoRemove | CONFIRMED 순서 (3회) / 필드 의미 일부 UNKNOWN |
| 15 몬스터 AI | (서버 틱) | PdIntelIdlePathMove(inst, from, to, ms), PcMonsterAppear(시야) — 없을 때 클라 반응 UNKNOWN | CONFIRMED 관측 |
| 16 NPC 대화·퀘스트·상점·포털 | Pu/PqNpcInteract*, PqQuestAccept/Report, PqShop*, PuEnterPortal | 정적 골격만 확보 — **다음 캡처 필요** | UNKNOWN |

### 9.4 우선 해결해야 할 미확인 (구현 전)
1. 암호화 키: 로컬 서버가 평문(K=0)으로 통신 가능한가 / PcFirstMessage·PcKeyAuthRequest 가 키를 설정하는가 (정적 분석: TcpCom+0x10080 / +0x44 쓰기 지점 추적).
2. 메시지별 필드 사양 (마스크 조건 포함): PcFirstMessage, PrLogin, PrChaList, PrChaSelect, PdChaMoveZone, Pd*Appear, PdStatArchive/PdChangeLevel 의 15B 마스크 의미 — 원본 read 함수 정적 분석으로 추출.
3. 필수성: 로컬 서버 실험으로 선택적 메시지 제거 가능 여부 판정 (실험 단계 — 아직 하지 않음).
4. NPC 대화/퀘스트/상점/포털 흐름 (다음 캡처 대상), 맵별 배치 데이터 출처.
5. T1 동일 구간 캡처 후 T1/T2 비교 (T1 서버 정원 초과로 대기).
