# T2 행동 ↔ 패킷 대응 (2026-09-29, 최종 갱신: T2-C 반영)

자료 (전부 T2 세트, 기존 캡처):
- **T2-0928** `analysis/net/T2-20260928-205605` (843 pkt) — 이동·전투·드롭 생성
- **T2-A** `analysis/net/T2-20260929-031832` (1554 pkt) — 리액터 채집, NPC 대화 1회
- **T2-B** `analysis/net/T2-20260929-191400` (3257 pkt, 19:14, 정상 end) — NPC 대화 6회, 열기구, 줍기 3회, 채집 4회, 퀘스트 보고 1·수락 1, 포털 1.
  이번에 `nettrace.py decode` 로 decoded.jsonl 생성 (3245/3257 정상, 실패 12 = PrChangeQuickSlot, 기존과 같은 에뮬 한계).
  events.jsonl sha256 decode 전후 동일 = `analysis/net/.T2-20260929-191400.events.sha256` (670e0a17…0d99).
- **T2-C** `analysis/net/T2-20260929-200603` (1715 pkt, 20:06, 정상 end, 사용자 승인 새 캡처, read-only) — 상점 열기 4·구매 1·판매 2, 선택 없는 대화 열기/닫기 2회(닫기 버튼 / ESC),
  선택지 NPC(Select 7회, 사용자: "두 번째 선택지"), NPC 퀘스트 보고 2·수락 3, 기타(감정표현, 몬스터카드북·길드검색 UI).
  decode 1703/1715 정상 (실패 12 = PrChangeQuickSlot). events sha256 decode 전후 동일 = `analysis/net/.T2-20260929-200603.events.sha256` (48c790de…af25).
  mark 12개. 이번 세션은 mark 뒤 1~13 s 안에 해당 행동 패킷이 나타나 mark 순서 = 패킷 순서.
- T1 비교: `analysis/net/T1-20260929-030325` (T1-1). 기존 도구 `tools/net_compare.py` 재사용 → `analysis/net/compare/T1-20260929-030325__T2-20260929-191400/`.
- 데이터 대조: T2 세트 GameDb 를 기존 `dttb_emu.decode_table` 로 읽음 (QuestTable 2337 행 오류 0). 이름은 참고용.

판정: **CONFIRMED** = 값 연결(인스턴스/NPC/퀘스트/아이템 id, 요청→응답 순서)로 입증 / **LIKELY** = 강한 정황, 직접 증거 부족 / **UNKNOWN** = 결정 불가 / **DISPROVEN** = 반례 관측.
mark 는 세 세션 모두 실제 행동보다 늦게 기록됨 → 행동 경계는 패킷 체인으로 판단. 특히 T2-B 의 "퀘스트 수락"(t=250302)·"퀘스트 보고"(t=261728) mark 와 달리
실제 패킷은 **보고(퀘스트 39) t=245441 → 수락(퀘스트 64) t=265462** 순서 (mark 라벨 순서와 반대).
캐릭터명·계정값은 기록하지 않음. 인스턴스 id 는 16진 표기 (0x1000xxxx 플레이어, 0x3000xxxx NPC, 0x4000xxxx 몬스터·리액터·바닥 아이템, 0x6000xxxx 포털 — 관측 범위).

## 최종 표 (T2-0928 / T2-A / T2-B / T2-C 종합)

| 기능 | 대응 패킷 | 상태 | 근거 |
|---|---|---|---|
| NPC 대화 | C `PuNpcInteractHello`[npc] → S `PdNpcInteractResponse`[1, npc, …] → C `PuNpcInteractAction`[npc, 04] (→ 경우에 따라 같은 Response 재전송) | **CONFIRMED** (재전송 조건 UNKNOWN) | Hello 23회 (NPC 10종, T2-A 1·B 5·C 17) 전부 응답, npc 인스턴스 일치, 113~207 ms. 재전송은 11/23 |
| NPC 선택 | C `PuNpcInteractSelect`[npc u32, **선택지 번호 u8 (0부터)**] → S `PdNpcInteractResponse`(새 상태명) → 결과 | **CONFIRMED** | T2-C: 사용자 "두 번째 선택지" 직후 Select 바이트4 = 01. 번호 0/1/2/3 → 상태 MCcard/MCbook/MCfaq/end, 같은 (상태, 번호) → 같은 응답. T2-B 번호 0 = 첫 선택지(열기구) |
| NPC 대화 종료 | C `PuNpcInteractAction`[lo=0, 바이트4=00] 1개, **서버 응답 없음** | 동작 **CONFIRMED** (닫기 버튼·ESC 같음) / 전용 코드 아님 | T2-C "대화 닫기 1"(버튼) → 225340, "대화 닫기 2"(ESC) → 247997, 각각 유일한 C2S. 같은 값이 대화 중 상태 전환에도 쓰임. "Action 0 = 종료" DISPROVEN 유지 |
| 퀘스트 수락 | (NPC) S `PdQuestShowDialog`[quest] → C Action[바이트4=05]… → C `PqQuestAccept`[quest, ""] → S `PrQuestAccept`[quest, 0, 0, b15, 0] | **CONFIRMED** | NPC 경유 3건 (5112@4010051, 2@4000021, 3544@4010039), 수주 NPC = T2 QuestTable b15 (3/3). 알림형 1건 (64, b15 없음). 응답 122~188 ms |
| 퀘스트 보고 | S `PdQuestShowDialog`[quest] → C Action[바이트4=06]… → C `PqQuestReport`[0, quest, 보상번호] → S `PrQuestReport`[0, quest, …] | **CONFIRMED** / 3번째 값 = 보상 선택 번호 LIKELY | 3건 (39, 5111, 3574). 보상 7개 중 선택형 39 → 1, 보상 없음/1개 5111·3574 → -1 |
| 퀘스트 완료/보상 | PrQuestReport 와 같은 tick: `PdItemGet`(보상) + `PdSkillCast`(알림), 레벨 변화 시 `PdChangeLevel`(37 B)·`PdStatArchive` | **CONFIRMED** (보상 아이템) / 레벨·스탯 LIKELY / 퀘스트 아이템 회수 UNKNOWN | 39 → 201012601 (b37 원소), 3574 → 206040075 (b37 = [1, 3, 206040075, 3]), 5111 → b37 없음, PdItemGet 없음 |
| PdChaMoveScene | NPC Select 결과로 S `PdChaMoveScene`[player, 0, "Prop/Common/Transport/Evergreen_B3_Baloon01", "trans", 0, 0] → C `PuChaMoveSceneProgress`(1 s) ↔ S `PdChaMoveSceneEnd` ×34 | **CONFIRMED**: 같은 맵 안 연출 이동 / Progress 필드 LIKELY / SceneEnd 의미 UNKNOWN | T2-B 1회 (4장) |
| 상점 열기 | C `PuNpcInteractService`[npc, 서비스 02] → S `PdInvokeGameService`[02, npc, float×3, 0] | **CONFIRMED** | T2-C 4회 동일 (NPC 0x30000024 = 4010031 잡화상인). 서비스 번호 02 상점 / 0x33 몬스터카드북 / 0x10 길드검색 (각각 PdUiOpen 이름으로 확인) |
| 상점 구매 | C `PqShopBuy`[npc, item, 0, 수량, 총액] → S `PdItemGet`(item) → S `PrShopBuy`[0, 0, b15, 0] + `PdSkillCast`(금액 -총액) + `PdSkillCast`(슬롯·item·보유수) | **CONFIRMED** / [3]=수량·[4]=총액 LIKELY | 203010001 ×5, 200 = 5 × ItemTable b53(40), 알림 -200. T1 PqShopBuy 와 바이트 구조 동일 |
| 상점 판매 | C `PqShopSell`[슬롯 u32, 수량 u32] → S `PrShopSell`[0, b15, 0, 0, 0] + `PdSkillCast`(금액 +) + `PdSkillCast`(슬롯 제거) | **CONFIRMED** (2회) / 판매가 = 구매가/4 LIKELY | 슬롯 408 ×10 → +100 (구매 알림 슬롯 408·보유 10 과 일치), 슬롯 406 ×3 → +45 (아이템 UNKNOWN) |
| 드롭 줍기 / 포털 / 소모품 | 5장 | **CONFIRMED** | T2-B (포털은 T2-C 에서 2회 추가) |

## 1. NPC 대화

### 1.1 대화 시작 — CONFIRMED
| 세션 | t | NPC 인스턴스 → NpcTable | 응답 |
|---|---|---|---|
| T2-A | 132352 | 0x30000019 → 4010044 (열기구 안내원) | 392 B, 선택지 3 |
| T2-B | 100801 | 0x3000001a → 4010006 (목동 진) | 382 B, 선택지 0 |
| T2-B | 119657 | 0x30000019 → 4010044 | 392 B, 선택지 3 |
| T2-B | 169614 | 0x3000001a → 4010006 | 382 B |
| T2-B | 220272 | 0x3000001a → 4010006 | 382 B (+ PdQuestShowDialog) |
| T2-B | 313924 | 0x3000001f → 4010009 (맵 262) | 188 B, 선택지 0 |
- 인스턴스 → NPC id: 진입 시 `PdNpcAppear`[instance, npcId, x, y] 로 연결 (T2-0928·T2-A·T2-B 동일 배치: 0x30000018~1b = 4010011/4010044/4010006/4010008).
- 체인: Hello → Response → `PuNpcInteractAction`[lo=npc, byte4=04] (≤5 ms). **같은 Response 재전송은 23회 중 11회** (T2-B 까지는 5/6 이었으나 T2-C 에서 17회 중 6회) — 조건 UNKNOWN (정정: 이전 판의 '6/6' 은 T2-B 220272 를 잘못 센 것).
- Response 레이아웃 (T2): `[1, npc, -1, 0, 0, f5, "", 대사, 0, 선택지수, 선택지…, 0,0,0, 1, 255, 0, 0, 상태명, 0]`
  - 선택지 없을 때 19 필드 / 3개일 때 22 필드. f5 = 1 (선택지 없음) / 0 (선택지 있음) — 관측 상관, 의미 LIKELY.
  - 상태명 필드: 첫 응답 "start", Select 뒤 "First" — **LIKELY NPC 스크립트 상태 이름**.
- 같은 NPC 4010006 대화 3회(100801·169614·220272)의 요청·응답 구조 동일 (길이 382, 필드 19). 반복 동일성 CONFIRMED.

### 1.2 PuNpcInteractAction (u64) — 구성 일부만 확정 (바이트4 05/06 은 7.4 에서 CONFIRMED)
정적 레이아웃 `+c:u64` (msg-schema). 8바이트를 나눠 본 관측:
- **바이트 0–3 = 0 또는 현재 대화 중인 NPC 인스턴스 — CONFIRMED** (T2-A·T2-B 의 0 아닌 값 전부가 직전 Hello 의 npc 와 일치, 반례 0).
- **바이트 4 = 코드 04 / 06 / 05 / 00 — LIKELY 대화창 종류**:
  04 = Response 직후 (npc 와 함께), **06 = PdQuestShowDialog(39) 뒤 ~ PqQuestReport 전에만** (221720, 240349),
  **05 = PqQuestAccept(64) 직전에만** (263272~265280), 00 = 그 외.
  교차 근거: T1-1 에서는 서버가 `PdNpcInteractAction`(S2C, 16 B)으로 같은 위치에 04/06/05/00 을 보내며, 06 은 PqQuestReport 직전, 05 는 PqQuestAccept 직전 (T1 2회씩). T2 에서는 이 S2C 메시지가 없고 C2S Action 에 같은 코드가 나타남.
- 바이트 5–7: 불규칙 (`03 ba 00`, `c6 a3 19`, `f1 9f 00` …) — **UNKNOWN** (의미 없는 채움 값일 가능성도 있으나 미검증).

### 1.3 선택지 선택 → 다음 대사/상태 — CONFIRMED (T2-B 1회; 번호 인코딩은 7.3 에서 CONFIRMED)
T2-B, NPC 0x30000019 (4010044, 선택지 3개: 첫째 = "ฉันอยากขึ้นบอลลูนความร้อน"(열기구를 타고 싶어요)):
```
119657 C PuNpcInteractHello [0x30000019]
119778 S PdNpcInteractResponse 392 (상태 "start", 선택지 3)
119782 C PuNpcInteractAction [npc, 04]   119902 S Response(같음)   119906 C Action 0 / Action [npc, 04]
   … 6.1 s 동안 이 대화 관련 패킷 없음 (대화창 열린 상태) …
126049 C PuNpcInteractSelect [0x30000019, 상위 4B = 0]
126173 S PdNpcInteractResponse 62 (대사 "!", 선택지 0, 상태 "First")
126173 C Action 0   126174 C Action [npc, 04]
126293 S PdChaMoveScene [player, 0, "Prop/Common/Transport/Evergreen_B3_Baloon01", "trans", 0, 0]
```
- CONFIRMED: Select → 새 상태 Response → 결과(PdChaMoveScene) 가 npc 값과 124/120 ms 간격으로 연결.
- LIKELY: Select u64 상위 4B = 선택지 번호 (0 = 첫 선택지 "열기구를 타고 싶어요", 결과가 열기구 연출과 일치). 표본 1개, 값 0 이라 "필드 없음"과 구분 불가.
- Select 는 T2-B 에서 1회뿐, T1 에는 없음 (T1 은 PuNpcInteractService 사용).

### 1.4 대화 종료 — (T2-B 시점 판단) UNKNOWN / "Action 0 = 종료" DISPROVEN → **T2-C 7.2 에서 닫기 동작 CONFIRMED**
- 전체 0 인 Action 관측 5회: T2-A 134765 (대화 마지막), T2-B 119906, 126173, 220572, 245441.
  T2-B 119906 뒤 **같은 대화에서 Select(126049)**, 220572 뒤 **같은 대화에서 PqQuestReport(245441)** 가 이어짐 → Action 0 은 종료가 아님 (반례 2).
  공통점: 5회 중 4회가 서버 대화 상태 변화(Response·ShowDialog) 직후 ≤5 ms, 1회는 PqQuestReport 와 같은 ms.
- 대화마다 마지막 C2S 는 `Action[lo=0, byte4=00, …]` (106373, 171152, 314543) 이지만 같은 형태가 대화 중간(101199, 169865 등)에도 있어 종료 표지로 구분 불가.
- 대화 종료에 대한 서버 응답은 어느 세션에도 없음. "대화 종료" mark(177138)는 마지막 Action(171152) 6 s 뒤. → 종료는 클라 쪽에서만 처리될 가능성 (LIKELY 아님, UNKNOWN 유지).

## 2. 퀘스트 수락 — CONFIRMED
```
263272~265280 C PuNpcInteractAction [lo=0, byte4=05] ×4
265462 C PqQuestAccept [64, ""]          (+ 같은 ms Action [0, 00])
265588 S PrQuestAccept [64, 0, 0, <15B 0>, 0]
```
- 요청·응답 quest id 일치, 126 ms. 수락 후 PdQuestUpdateMission 없음.
- 퀘스트 64 (T2 QuestTable b0 "แนะนำการเลื่อนขั้นเป็น Magician" = 마법사 전직 안내, b17 = 10, b7 = [256, 10]) 는 **레벨 10 도달(245732) 20 s 뒤 수락**.
  Action 에 npc 인스턴스가 없음(lo=0), T2 QuestTable 64 에 b15(수주 NPC) 없음 → **NPC 가 아닌 알림형 퀘스트 창으로 수락 LIKELY** (사용자 확인 필요).
- **진입 시 자동 PrQuestAccept 와의 구분 — CONFIRMED**: 같은 클래스·같은 레이아웃(32 B, 5 필드). 차이 = 앞에 같은 id 의 PqQuestAccept 가 있는가.
  자동분은 캐릭터 선택 후 첫 존 진입 때만 (T2-0928·T2-A·T2-B 모두 3575, 3574, 5111, 1, 39 — 동일), **포털 이동 존 진입(304307)에서는 다시 오지 않음** → 보유 퀘스트 목록 전송 LIKELY.
- 퀘스트 id 위치: PqQuestAccept [0] = PrQuestAccept [0] = quest id (CONFIRMED). PqQuestAccept [1] wstr 는 빈 문자열 (UNKNOWN).
- T1 비교: T1 은 같은 형태 (PqQuestAccept 12 B [19, ""] → PrQuestAccept). T1 은 조건부 확장(52 B, 아이템 지급 포함) 1건 있음.

## 3. 퀘스트 보고 / 완료 — CONFIRMED
```
220272 C PuNpcInteractHello [0x3000001a = 4010006]
220396 S PdNpcInteractResponse 382
220397 C Action [npc, 04]
220569 S PdQuestShowDialog [b16: 27 00 00 00 + 0×12]      ← quest 39
220572 C Action 0 … 221720, 240349 C Action [lo=0, byte4=06]
245441 C PqQuestReport [b12: 00000000 27000000 01000000]  = [0, quest 39, 1]
245732 S PrQuestReport [0, 39, 0, 0, <15B 0>, 0]           (291 ms)
245732 S PdChangeLevel 37 [mask, 0, 10, 1020, 3, 2, 3998000]
245732 S PdItemGet 30 [.., 1, ItemTable 201012601, ..]
245733 S PdSkillCast 66 [.., 3, 202, 69, ItemTable 201012601, 4, 30, ..]
246367 S PdStatArchive 33 [mask, 0, player, 404, 697, 1, 1]
```
- **PdQuestShowDialog = 완료 가능한 퀘스트의 보고 창 — CONFIRMED (조건 비교)**: 같은 NPC 4010006 대화 3회 중 ShowDialog 는 퀘스트 39 미션이 다 찬 뒤(3번째)에만 옴.
  미션 진행 (PdQuestUpdateMission b20 = [quest, 미션 idx, 1, 현재, 현재]):
  진입 [39,0,…,1] [39,1,…,1] → 채집 4회 [39,0,…,2]…[39,0,…,5]. T2 QuestTable 39 b30 = [231003900 ×5, 231003901 ×1] → 미션 0 = 231003900 5개, 미션 1 = 231003901 1개가 **모두 충족된 뒤**.
  보고 NPC: T2 QuestTable 39 b32 = 4010006 = 대화 NPC.
- PqQuestReport [1] = quest id (CONFIRMED). [0] = 0 (UNKNOWN; T1 은 같은 자리에 0x7010100x 형태 값). 
  [2] = 1: **보상 선택 번호 LIKELY** — T2 QuestTable 39 b37 보상 목록 7개 중 두 번째(0 기준 1)가 지급된 201012601. T1 은 보상 선택 없는 퀘스트에서 -1. 표본 1.
- PrQuestReport [1] = quest id (CONFIRMED). T2 는 36 B/6 필드 최소형, T1 은 59~77 B(보상·경험치 목록 포함) — **서버 구현 차이**: T2 는 보상을 별도 메시지(PdChangeLevel/PdItemGet)로 보냄.
- 보상: 아이템 201012601 (T2 ItemTable 존재, 참고명 "여행자용 로브") — CONFIRMED.
  PdChangeLevel [2] 9 → 10 (entry 때 9) + PdStatArchive 384/679 → 404/697 → **레벨 업 LIKELY** (필드 이름 정적 미확정). 경험치 7520 → 1020 (레벨 업 후 잔여 LIKELY, 필요량 미확인).
- 퀘스트 아이템(231003900 ×5, 231003901) 회수 메시지는 관측 안 됨 → UNKNOWN (PrQuestReport 로 클라가 처리하는지 미확인).
- 인스턴스 관계: 퀘스트 메시지 자체에는 인스턴스 id 없음 (quest id 만). NPC 연결은 같은 대화(Hello npc) 안에서 일어난 순서로만 (T2 PqQuestReport [0] = 0).

## 4. PdChaMoveScene — 같은 맵 안의 연출 이동 (CONFIRMED), 세부 UNKNOWN
- 시작: NPC 4010044 Select → Response("First") → **PdChaMoveScene 244 ms 뒤**. 필드: [0x10000001 플레이어, 0, 리소스 "Prop/Common/Transport/Evergreen_B3_Baloon01", "trans", 0, 0].
- 진행: C `PuChaMoveSceneProgress` b16 = float×4 [x, y, z, 진행값] 약 1.0 s 주기 34회. 진행값 0.030 → 0.061 → … → 0.997 → 1.000 (127299 ~ 159488, 약 32 s).
  각 Progress 뒤 120~230 ms 에 S `PdChaMoveSceneEnd`. 첫 SceneEnd 만 [0x10000001, 53.44, 54.94, 3.16], 나머지 33회는 같은 값 [0,0,0, 0x10000001].
- 경로: 시작 (59.8, 50.3, 5.7) → 최대 x≈140 → 끝 (53.7, 54.7, 3.6). 첫 SceneEnd 좌표 ≈ 마지막 위치 → **도착 지점 통지 LIKELY**.
- 맵 전환 없음: 이 구간에 PdChaMoveZone 없음 (T2-B 의 존 진입은 70945·304307 두 번뿐), 이후 전투·줍기도 맵 261 좌표계. 이동 중에도 PuChaPosNotify 91회 계속 송신.
- 종료 직후 S PdStatArchive 28 + PdChangeLevel 36 (159452/159571) — 같은 쌍이 보고 직후·포털 직후에도 나타남, 의미 UNKNOWN.
- 판정: "단순 이동"(PuChaPosNotify)과 다른 **NPC 선택으로 시작되는 서버 지정 경로 연출 이동** — CONFIRMED. 열기구 관광(왕복) 성격 LIKELY (선택지 텍스트·리소스명·출발점 복귀). SceneEnd 이름과 달리 매 진행마다 오는 이유 UNKNOWN.
- T1 에는 없음 (T1-1 에서 이 NPC 기능 미사용).

## 5. 기존 후보 (줍기 / 상점 / 포털) 재확인

### 5.1 드롭 줍기 — CONFIRMED (T2-B 3회, 후보에서 제거)
```
185299 S PdItemSpawn [0x40000059, ItemTable 202010011, …]   ← 처치(0x4000003b) 응답 묶음
187342 C PqItemGet [0x40000059]
187490 S PdItemGet 26 [0x40000059, 0…]
187652 S PdItemGet 30 [.., 1, ItemTable 202010011, ..]
187653 S PcZoRemove [0x40000059]
187653 S PrItemGet 30 [0, 0, <int>, 0, 1, ItemTable 202010011, 0, 0]
187653 S PdSkillCast 64 [.., ItemTable 202010011, ..]
```
- 3회(202010011, 204511001, 202010011) 모두 같은 구조, 바닥 인스턴스·아이템 id 가 Spawn → Pq → Pd → Remove → Pr 로 일치.
- T1 비교: T1 은 PqItemGet → PrItemGet 만 (PdItemGet·PcZoRemove 없음), 바닥 인스턴스 0x6000xxxx 형태.

### 5.2 포털 이동 — CONFIRMED (T2-B 1회, 후보에서 제거)
```
71265  S PdPortalAppear [0x60000008, 418, 77, …]   (맵 261 진입 시)
304187 C PuEnterPortal [0x60000008]
304307 S PdChaMoveZone 73 [zoneKey 01000000 06010000…, 262, …]
304381 C PuChaMoveZoneAck [같은 zoneKey]   … S PrQueryDungeonStatus, PdPortalAppear/PdNpcAppear(새 맵), PdEnterEield [262]
```
- 포털 인스턴스·zoneKey·맵 id 262 (T2 MapDb n1:6 Mangrove Forest, Map/Evergreen/B4) 가 체인 전체에서 일치. 1회라 반복 동일성은 미확인이나 대응 자체는 확정.
- T1 과 같은 형태 (PuEnterPortal → PdChaMoveZone 73 B → Ack), T2 는 PdEnterEield 추가 (T1 에는 없음, 기존 비교와 같음).

### 5.3 상점 구매/판매 — T2-B 까지 미관측 → **T2-C 7.1 에서 CONFIRMED**
세 T2 세션 모두 상점 관련 클래스 없음. T1-1 에만 PqShopBuy/PrShopBuy, PqShopSell/PrShopSell.

## 6. 이전 결과 (변경 없음)
- 전투 CONFIRMED (T2-0928 3회, T2-B 2회 추가 — 같은 체인), 드롭 생성 CONFIRMED, 리액터 채집 CONFIRMED (T2-A 2회 + T2-B 4회, 미션 진행 값 1→5 로 연결),
  퀘스트 진행 갱신 CONFIRMED, 리스폰 LIKELY. (T2-B 에서 채집마다 PdSkillCast 65 [.., 아이템, 진행수] 도 함께 옴)
- 소모품 사용: T2-B `PuCharUseSkill_Buff`[.., 400/401, …] → `PrInvenUse`[1, 400/401, …] 2회 — 요청·응답 값 일치, 구조 동일 → CONFIRMED (T2-A Heal 1회와 같은 응답형).
- PuDevLog "Conflict in adding zo (id=리액터 인스턴스 …)" 4회: 채집한 리액터 재등장 때 클라 디버그 로그 (값 일치 관측, 의미 UNKNOWN).

## 7. T2-C 결과 상세 (`T2-20260929-200603`)

### 7.1 상점 — CONFIRMED
```
103238 C PuNpcInteractHello [0x30000024]            (4010031, 참고명 잡화상인)
103380 S PdNpcInteractResponse 224 ("start", 선택지 0)  … Action [npc,04] → Response 재전송
104847 C PuNpcInteractService [0x30000024, 02]
104963 S PdInvokeGameService 28 [02000000 24000030 3d0a9142 4761e942 33336340 00000000] = [서비스 2, npc, 72.52, 116.69, 3.55, 0]
   (상점 열기 4회: 104847, 125463, 169644, 173539 — 요청·응답 바이트 4회 동일)
143742 C PqShopBuy 24 [24000030 d1af190c 00000000 05000000 c8000000] = [npc, item 203010001, 0, 5, 200]
143868 S PdItemGet 30 [.., 1, ItemTable 203010001, ..]
144028 S PrShopBuy 25 [0, 0, <15B 0>, 0]
144028 S PdSkillCast 53 [.., 1, 1, -200, ..]                   <- 소지금 변화 알림
144030 S PdSkillCast 65 [.., 1, 3, 408, 71, 203010001, 10, ..]  <- 슬롯 408, 보유 10
162005 C PqShopSell 12 u64 0x0000000a_00000198 = [슬롯 408, 수량 10]
162139 S PrShopSell 29 [0, <15B 0>, 0, 0, 0]
162307 S PdSkillCast 53 [.., 1, 1, +100, ..]   S PdSkillCast 54 [.., 1, 5, 408, -1, ..]  <- 슬롯 408 비움
165410 C PqShopSell 12 u64 0x00000003_00000196 = [슬롯 406, 수량 3] -> PrShopSell -> +45, 슬롯 406 -1
```
- 구매: 판매 NPC 인스턴스가 PqShopBuy[0] (CONFIRMED). item 203010001 (T2 ItemTable b53 = 40) × 5 = 200 = 알림 금액 → [3] 수량, [4] 총액 LIKELY (5개·40 한 조합만 관측, 단가 해석과 구분하려면 다른 수량 필요).
- 판매: 슬롯 408 이 구매 알림의 슬롯(408)·보유수(10)와 일치 → [슬롯, 수량] CONFIRMED. 10/개 = 40/4 → 판매가 = 구매가 1/4 LIKELY (1개 품목만).
- PdSkillCast 알림 (관측): [.., 1, **1**, 금액] 소지금 변화 / [.., 1, **3**, 슬롯, ?, item, 보유수] 아이템 획득 / [.., 1, **5**, 슬롯, -1] 슬롯 제거 — LIKELY (클래스명과 달리 알림 용도).
- 상점 닫기: mark 뒤 C `PuNpcInteractAction`[0, 00] 1개(190658), 서버 응답 없음 (대화 닫기와 같은 형태).
- T1 비교: PqShopBuy 24 B 구조 동일 (T1 [npc 0x70102001, 203010001, 0, 5, 200] — 같은 품목·수량), PqShopSell 동일 ([슬롯, 수량]).
  응답 다름: T1 PrShopBuy 46 B / PrShopSell 50 B (아이템·슬롯 포함), T2 25 B / 29 B + 별도 PdItemGet·PdSkillCast. T1 은 상점 열기 전 PuNpcInteractService → PdInvokeGameService 동일.

### 7.2 선택 없이 대화 닫기 — 동작 CONFIRMED
| 회차 | 열기 (Hello) | 닫기 mark | 닫기 뒤 C2S | 서버 |
|---|---|---|---|---|
| 1 (닫기 버튼) | 215135 [0x30000023 = 4010027] | 219104 | 225340 Action [lo=0, 00, d0 b7 00] (유일) | 없음 |
| 2 (ESC) | 233616 [같은 NPC] | 246370 | 247997 Action [lo=0, 00, f1 9f 00] (유일) | 없음 |
- 닫기 = Action[lo=0, 바이트4=00] 1개. 닫기 버튼·ESC 차이 없음. 바이트 5–7 매번 다름 (UNKNOWN).
- 같은 [0, 00] 이 대화 중 상태 전환 직후(≤5 ms 안에 [npc, 04] 등이 뒤따름)에도 쓰임 →
  **Action = 클라 대화 UI 상태 통지 [현재 npc 또는 0, 창 종류]**, 뒤따르는 상태 없이 [0, 00] 으로 끝나면 닫힘 — LIKELY (모델, 관측과 모순 없음).

### 7.3 선택지 번호 — CONFIRMED
NPC 0x300186a1 (4010051, 참고명 몬스터 연구가 — 맵 263, 별도 번호대 인스턴스):
| t | Select 바이트4 | 직전 상태 | 응답 상태명 | 응답 |
|---|---|---|---|---|
| 275160 | 00 | start (선택지 2) | MCcard | 548 B, 선택지 4 |
| 276552 | 01 | MCcard | MCbook | 558 B, 선택지 4 |
| 278146 | 03 | MCbook | end (ASCII, 디코더가 hex 로 표시) | 196 B, 선택지 0 → Service[0x33] → PdUiOpen "monsterCardBook" |
| 307520 | **01** | start | MCbook | 558 B — **mark "두번째 선택지"(301094) 뒤 첫 Select, 사용자 확인 "두 번째"** |
| 310537 | 02 | MCbook | MCfaq | 312 B |
| 314663 | 01 | MCfaq | MCbook | 558 B |
| 318113 | 02 | MCbook | MCfaq | 312 B |
- Select u64 = [npc u32][선택지 번호 u8, 0부터][0 ×3] — CONFIRMED (사용자 확인 + 번호별 응답 일관성).
- 응답 상태명 필드 = NPC 대화 스크립트 상태 — CONFIRMED (선택에 따라 결정적으로 바뀌고 같은 전이는 같은 응답).
- T2-B Select (번호 00) = 첫 선택지 "열기구를 타고 싶어요" 로 확정.

### 7.4 NPC 퀘스트 보고·수락 — CONFIRMED
| t | NPC (인스턴스 → id) | ShowDialog | Action 바이트4 | 요청 | 응답 | T2 QuestTable |
|---|---|---|---|---|---|---|
| 269743 | 0x300186a1 → 4010051 | 5111 | 06 ×2 | PqQuestReport [0, 5111, -1] | PrQuestReport (126 ms), 보상 메시지 없음 | b32 = 4010051, b37 없음 |
| 272613 | 0x300186a1 → 4010051 | 5112 | 05 ×4 | PqQuestAccept [5112, ""] | PrQuestAccept (122 ms) | b15 = 4010051 |
| 336910 | 0x30000028 → 4000021 | 3574 | 06 ×2 | PqQuestReport [0, 3574, -1] | PrQuestReport + PdItemGet 206040075 + PdSkillCast | b37 = [1, 3, 206040075, 3], b32 = 4000008 (≠ 대화 NPC) |
| 339001 | 0x30000028 → 4000021 | 2 | 05 ×2 | PqQuestAccept [2, ""] | PrQuestAccept (188 ms) | b15 = 4000021 |
| 343535 | 0x30000027 → 4010039 | 3544 | 05 ×2 | PqQuestAccept [3544, ""] | PrQuestAccept (123 ms) | b15 = 4010039 |
- PdQuestShowDialog [quest]: NPC 대화를 열 때 그 NPC 에게 보고/수주할 퀘스트가 있으면 Response 직후 도착 (보고 39/5111/3574, 수주 5112/2/3544) — CONFIRMED.
- Action 바이트4 **06 = 보고 창, 05 = 수락 창** — CONFIRMED (T2 퀘스트 6건 + T1 4건, 예외 0). 04 = 일반 대화창 LIKELY.
- 수주 NPC = QuestTable b15 — CONFIRMED (3/3). 보고 NPC ≈ b32 — LIKELY (39·5111 일치, 3574 는 b32 4000008 인데 4000021 에서 보고).
- PqQuestReport [2]: 선택형 보상(39) → 1, 보상 없음(5111)·1개(3574) → -1 → **보상 선택 번호 (없으면 -1) LIKELY**. 다른 번호 직접 관측 없음.
- 퀘스트 64 (T2-B): b15 없음, b13 = 1, Hello 없이 수락 → 알림형 수락 LIKELY 유지.
  (정정: 5112 수락 때도 Action lo=0 이므로 "Action lo=0 = NPC 없음" 은 근거에서 제외.)
- 수락 직후 PdQuestUpdateMission 등 추가 메시지 없음 (4건 모두).

### 7.5 기타 관측 (범위 밖, 기록만)
- `PuChaEmotion`[n] → `PdChaEmotion` u64 [player 0x10000001, n] (6회, n = 1~6) — 감정표현 요청·방송.
- 길드 검색 NPC (0x3000002b → 4081104): Service[0x10] → PdUiOpen "findGuild" → PqGuildSearch → PrGuildSearch (다른 플레이어 정보 포함 — 값 기록 안 함).
- 포털 이동 2회 추가 (→ 262, → 263), 5.2 와 같은 구조. 캐릭터 선택 후 첫 존 진입(맵 262) 때 보유 퀘스트 PrQuestAccept 목록에 64 포함 (39 는 빠짐 — 보고 완료 반영).

## 8. 추가 T2 캡처 필요
T2-C 로 상점 구매/판매, 선택 없는 대화 종료, 첫 번째가 아닌 선택지, NPC 퀘스트 수락이 확정됨. 남은 것 (모두 선택):
1. **보상 선택형 퀘스트에서 첫 번째가 아닌 보상 선택** — PqQuestReport [2] 가 선택 번호인지 직접 확인 (이번 캡처에서 미수행).
2. (낮음) 상점에서 다른 수량·품목 구매 — PqShopBuy [3]/[4] 가 수량·총액인지 확인, 판매가 1/4 규칙의 두 번째 품목 확인.
필수 항목 없음. 전투·드롭·줍기·채집·퀘스트·NPC·상점·포털·연출 이동은 기존 T2 캡처로 확정.
