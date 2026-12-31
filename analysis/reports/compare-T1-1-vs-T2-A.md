# T1-1 vs T2-A 실서버 세션 비교 (2026-09-29) — 수동 비교 (도구 설계 전 단계)

세션: T1 = `analysis/net/T1-20260929-030325` (1876 pkt), T2 = `analysis/net/T2-20260929-031832` (1554 pkt). 둘 다 read-only 캡처, T1 exe 원본 reader 로 decode.
민감값(문자열, 계정/토큰 blob, 주소, 큰 정수)은 이 문서에서 마스킹. T2-A 의 mark 시각은 행동 시점이 아님 → 패킷 순서로 구간 판단.
비교 스크립트(임시): scratchpad `cmp.py` (정식 도구 아님).

## 0. 로그 구조 (두 세션 동일)
- events.jsonl: `ev` 종류별 레코드. pkt = {dir, cls, len, hex(원본 평문), t(ms, 에이전트 기준), wall(s, 호스트 기준)}. 그 외 sock/file/chi/lookup/cmdline/proc/mark/code-match 등.
- decoded.jsonl: events 와 1:1 (같은 줄 수), pkt 에 `fields` {"@": cls, "v": [...]} + `hash`, hex 제거. 실패 시 `decode_error` / `consumed`.
- marks.txt: UTF-8 한 줄씩 (T1-1 은 비어 있음). mark 이벤트 t 는 nettrace 가 파일을 읽은 시각.
- [차이] **T2-A 는 sock connect 이벤트가 기록되지 않음** (closesocket 만). T1-1·09-28 T2 는 connect(dst) 기록됨. 원인 UNKNOWN →
  연결 구분은 `PcFirstMessage` + 첫 요청(PqLogin=login / PqWorldMoveIn=world / PuChaEnterServer=game)으로 함.

## 1. 연결(서버) 구성 — 항목 6
| | 연결 순서 |
|---|---|
| T1 | login → world → world → world → **game(포트 3395)** → game |
| T2 | login → world → world (game 서버 연결 없음) |
- [CONFIRMED] **T1 실서버는 캐릭터 선택 후 PdChaMoveServer 로 별도 게임 서버에 재접속**, T2 는 월드 연결에서 그대로 맵 진입.

## 2. 클래스 집합 — 항목 3, 4
T1 104 / T2 78 / 공통 56.
- T1 에만 (행동 차이로 생긴 것 포함): PIN2(PqUserPin2Check/Register, PrUserPin2Check/Register), **PdChaMoveServer, PuChaEnterServer**, PqChaOut/PrChaOut, 퀘스트(PqQuestAccept/Report, PrQuestReport),
  NPC 상호작용(PdNpcInteractAction, PuNpcInteractService, PdInvokeGameService), 아이템(PqItemGet/PrItemGet, PqInvenUse, PdItemAppear), 상점(PqShopBuy/Sell), 스킬습득(PqSchoolSkillLearn),
  포털(PuEnterPortal), 채널(PqChannelInfo, PuTransferChannel, PdTransferChannelError), 방/파티(PqQueryRoomList, PqPartyWantedGetItems, PuRoomRecordScore), Cs 상품(PqCsCheckProducts, PdCsSendProductsInfo),
  전투 보조(PdCombatCondition, PdAreaEvent*, PcIntelMoveApproach/Stop), 로그(PuLeaveLog_LevelInfo/Stat/UserCustom).
- T2 에만: **PcKeyAuthRequest**(로그인), **PdEnterEield**, **PrChangeQuickSlot**, **PdFunEventInit/TimeChanged**, PdVehicleAcquired, PdWorldBuffList, PdCsUnreadGift, PrEsaleSearch, PdNpcPosNotify,
  PdReactorCreatedNotify/RemovedNotify, 리액터 상호작용(PqReactorTrigger, PrReactorTrigger, PuCharActivity_InteractWithReactor, PdItemGet), 스킬 선시전(PuCharActivity_SkillPrecast, PdUnitActivity_SkillPrecast), 버프/힐, PcIntelMoveTo.
- 주의: "한쪽에만" 중 상당수는 **사용자 행동 차이**(T1 은 퀘스트·상점·포털 수행, T2 는 리액터·버프) 때문 → 서버 차이로 단정하지 않음.
  서버 차이로 볼 만한 것(같은 단계에서 한쪽만 등장): T1 = PIN2·PdChaMoveServer·PuChaEnterServer, T2 = PcKeyAuthRequest·PdEnterEield·PrChangeQuickSlot·FunEvent·부가 5종·PrEsaleSearch.

## 3. 같은 메시지의 길이·필드 차이 — 항목 1, 2, 5 (마스킹)
| 메시지 | T1 | T2 | 차이 |
|---|---|---|---|
| PcFirstMessage | 57 B, [0,0,209,0,"",kA,kB,64자] | 동일 구조 | 없음(키값만 다름) |
| PqLogin | 104 B | 78 B | 같은 6필드, 문자열 길이 차이 (값 마스킹) |
| **PrLogin** | **1689 B, 437 필드** | 159 B, 52 필드 | T1 은 목록형 데이터가 훨씬 많음. **+0x28(필드 8) = 186 로 T1·T2 동일** |
| PrWorldList | 38 B [1, id 1, 이름10자, 1,1,0] | 26 B [1, id 257, 이름4자, 1,1,1] | 월드 id·이름·마지막 값 |
| PqWorldSelect | [1] | [0x10FA0101 형태 큰 값] | 선택 키 형식 |
| **PrWorldSelect** | 53 B [0, 주소, **1, 32, 64자 문자열**] | 17 B [0, 주소, **0**] | T1 은 플래그=1 + 32 + 64자 토큰 블록 |
| **PqWorldMoveIn** | 45 B [큰값, **1, 32, 64자**] | 9 B [1, 0] | 같은 토큰 블록 (클라가 PrWorldSelect 값 사용 LIKELY) |
| PrWorldMoveIn / PqAuthLogin / PrAuthLogin / PqChaList | 동일 길이 | 동일 길이 | Auth 내용은 마스킹 (둘 다 12 B blob) |
| PrChaList | 157 / 274 B (캐릭터 1 / 2) | 133 B | 캐릭터 수·장비 ref 차이 (구조 같음) |
| PqChaSelect | 48 B | 48 B | 같은 길이 (값 마스킹) |
| PrChaSelect | 3879 / 3885 B, 512 필드 | 3258 B, 421 필드 | 인벤토리 등 목록 크기 차이 |
| **PdChaMoveServer** (T1만) | 49 B [주소, 1, 32, 64자] | – | 게임 서버 주소 + 토큰 |
| **PuChaEnterServer** (T1만) | 41 B [1, 32, 64자] | – | 게임 서버에 토큰 제시 |
| **PdChaMoveZone** | 62 B, 14 필드, **맵 257**, 필드6 = -1 | 73 B, 16 필드, **맵 261**, 필드6 = 0 | 뒤쪽 wstr 2개가 T1 에 없음 (조건부 필드 LIKELY), 맵 id·instId 다름 |
| PuChaMoveZoneAck | 20 B (zoneKey) | 20 B | 같은 구조 |
| PqEsaleSearch | 39 B | 39 B | 필드값까지 동일 |
| 그 외 길이 다른 공통 메시지 | PcMonsterAppear, PdChangeLevel, PdStatArchive, PdSkillCast, PdNpcInteractResponse, PrCsGetInventory, PrInvenUse, PrQuestAccept, PuChaPosNotify, PuCharUseSkill_Dd, PuDevLog | | 조건부 필드·목록 크기 차이 (상황 의존) |

## 4. 캐릭터 선택 → 맵 진입 상태 전이 — 항목 7
```
T1 (실서버, 2번째 진입 기준):
  [world] (PrAuthLogin + PrUserPin2Check 선송신) PrChaList
        → PqUserPin2Check → PrUserPin2Check → PqChaSelect → PrChaSelect + PdChaMoveServer → PqEsaleSearch (응답 없이 연결 이동)
  [game ] PcFirstMessage → Sync×8 → SyncDateTime → PuChaEnterServer → PdChaMoveZone(맵 257)
        → PuNpcMapPosNotify, PuChaMoveZoneAck, PqAchvInit, PqEsaleQueryMySales, PuChaPosNotify, PuLeaveLog_Login
        → PdPortalAppear, PdReactorAppear, PdChangeLevel×2, PcZoRemove×2, PrAchvInit, PdAchvUpdateMission×98, PrEsaleQueryMySales   (PdEnterEield 없음)
T2 (실서버):
  [world] PrChaList → PqChaSelect → PrChaSelect → PqEsaleSearch → PdVehicleAcquired, PdWorldBuffList, PrCsGetBalance, PrCsGetInventory, PdCsUnreadGift
        → PrEsaleSearch + PdChaMoveZone(맵 261) → PuNpcMapPosNotify, PuChaMoveZoneAck, PqAchvInit, … → PdStatArchive, 포털×2, NPC×4, **PdEnterEield[261]**,
        PrChangeQuickSlot×11, FunEvent×75, 리액터, 몬스터, 퀘스트, 업적 …
```
- [CONFIRMED] T1 실서버 맵 진입 흐름에는 **PdEnterEield 가 없다** (두 번의 게임 서버 진입 모두). T2 는 PdEnterEield 있음.
- [CONFIRMED] T1 은 월드→게임 서버 이동을 **토큰 블록(1, 32, 64자)** 으로 연결: PrWorldSelect → PqWorldMoveIn, PdChaMoveServer → PuChaEnterServer.

## 5. PIN2 — 항목 8
| | T1 실서버 | T2 실서버 |
|---|---|---|
| 로그인 | – | PcKeyAuthRequest (클라 무응답) |
| 월드 인증 후 | **PrUserPin2Check(16 B) 서버 선송신** — 월드 입장마다 (3회) | 없음 |
| 게임 시작 | PqUserPin2Check(36 B) → PrUserPin2Check → PqChaSelect (3회) | 바로 PqChaSelect |
| 등록 | PqUserPin2Register → PrUserPin2Register (사용자 신규 등록, 확인됨) | 없음 |
- [CONFIRMED] PrLogin +0x28 은 T1·T2 모두 186 → **T1 실서버의 PIN2 경로는 +0x28 과 다른 원인** (사용자 PIN2 등록 + 서버 선송신 PrUserPin2Check 가 플래그를 설정하는 것으로 보임 — 0x657490/0x586edf 경로, LIKELY).
- [NOTE] 앞선 localhost 실험의 PIN2 경로(+0x28=0 → 플래그 79)와 여기 T1 실서버의 PIN2 경로(등록된 PIN2)는 서로 다른 원인일 가능성이 높음 — localhost 실험은 중단 상태 유지.

## 6. 비교 도구에 필요한 기능 (이번 결과로 확정한 범위)
1. **연결 구분**: PcFirstMessage + 첫 요청으로 login/world/game 레이블 (sock connect 누락 세션 대응).
2. **단계 정렬**: 고정 앵커(PrLogin, PrWorldSelect, PrChaList, PqChaSelect, PrChaSelect, PdChaMoveZone, 맵 진입 묶음)로 구간을 나눠 비교. mark 는 보조 (시각 신뢰 불가 세션 있음).
3. **반복·잡음 접기**: SyncTick, PdIntelIdlePathMove, PuChaPosNotify, FunEvent 등 연속 반복을 개수로.
4. **클래스 집합 비교**: 전체 + 구간별 (구간별이어야 행동 차이와 서버 차이를 분리 가능).
5. **같은 클래스 비교**: 길이 집합, 최상위 필드 수, 필드별 값(비민감만), 공통 토큰 구조(예: [1, 32, 64자]) 탐지.
6. **마스킹**: 문자열은 길이만, 큰 정수·주소·blob 은 형태만, SENSITIVE 클래스(PqLogin, Pq/PrAuthLogin, PqChaSelect, PqUserPin2*, PuLeaveLog_Login, 토큰 문자열) 전체 마스킹. 원본은 로컬 파일에만.
7. **ID 참조 기준**: 세트별(extracted/T1, extracted/T2) — 기존 net_analyze 는 K 데이터 기준.
필요 없음(이번 범위): 바이트 단위 hex diff 전면 출력, 시간 정밀 정렬.
