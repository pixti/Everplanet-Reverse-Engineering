# localhost World Server 구현 계획 (T1 GameClient, 2026-09-29) — 계획만, 코드/실행 없음

> **[지난 기록]** Python 서버 시절의 계획 · 조사 문서다. "localhost" 는 옛 Python 서버를 뜻한다. 지금 상태는 [docs/STATUS.md](../../docs/STATUS.md).

목표: T1 GameClient 가 원본 서버 없이 `127.0.0.1:13393` 월드 서버에 접속해 **캐릭터 목록 → 캐릭터 선택 → 맵 261 진입**.
기준 데이터: T2 실서버 캡처 `analysis/net/T2-20260928-205605` (events.jsonl = 패킷별 원본 평문 hex, decoded.jsonl = 필드 해석).
근거 문서: `t2-live-protocol.md` §3·§5·§9, `net-message-schema.md` §3.2·§4·§5, WORK.md 39절 (2026-09-29 항목).
상태 표기: CONFIRMED / LIKELY / SUSPECTED / UNKNOWN — 이 문서의 "계획"은 모두 미실행.

---

## 0. T2 실서버 재접속이 필요한가 → **지금은 불필요**

| 필요한 것 | 기존 캡처에 있음? | 판단 |
|---|---|---|
| 월드 접속 후 S→C 전 패킷의 **원본 바이트** | 예 — events.jsonl `pkt.hex` (최대 64 KB/패킷, PrChaSelect 3258 B 포함) | CONFIRMED |
| 패킷 순서·타이밍 | 예 (t 85595 ~ 121200) | CONFIRMED |
| 클라 요청(PqAuthLogin, PqChaSelect, PuChaMoveZoneAck 등) 원본 | 예 | CONFIRMED |
| 캐릭터 0명 → 생성 흐름 | 없음 | 불필요 (캐릭터 1명을 서버가 제공) |
| NPC 대화/퀘스트/상점/포털 이동 | 없음 | 이번 목표(맵 진입) 밖 |

→ 재접속은 **캡처 재생 방식이 T1 데이터와 맞지 않아 대체값을 찾을 수 없을 때**만 검토 (§14).

---

## 1. 역할 분리

| 파일 | 역할 | 변경 |
|---|---|---|
| `login_server.py` | 3392: PcFirstMessage → Sync → PrLogin → PrWorldList → PrWorldSelect(127.0.0.1:13393) | 변경 없음 (T1 검증 완료) |
| `world_server.py` (신규) | 13393: PcFirstMessage → Sync → WorldMoveIn → AuthLogin → ChaList → ChaSelect → MoveZone → EnterEield … | 신규 |
| `messages.py` | 로그인 메시지 생성 | 월드 메시지 추가 또는 `world_messages.py` 분리 |
| `wire.py` | 프레이밍/기본형/Reader | 그대로 재사용 |
| `fixtures/` (신규, 로컬 전용) | T2 캡처에서 뽑은 S→C 원본 바이트 (JSON) — **캐릭터명·계정성 값 포함 → 문서/공유 금지** | 신규 (추출 스크립트로 생성) |
| `selftest.py` | 원본 T1 readObject(Unicorn)로 전 메시지 정확 소비 검증 | 월드 메시지 케이스 추가 |
| `run_local.py` (선택) | 한 프로세스에서 3392 + 13393 동시 실행, 로그 1개 | 신규 (선택) |

공통 처리: 연결 accept 즉시 PcFirstMessage, PqSyncTick→PrSyncTick, PqSyncDateTime→PrSyncDateTime 은 login_server 코드와 **공유 함수**로 뺀다.
미처리 메시지는 이름+hex 기록 후 무시 (현재 login_server 방식 유지).

---

## 2. 13393 최초 연결 시 서버 FirstPacket

- **PcFirstMessage** (hash `007191ca`, catalog index 1) — 로그인 서버와 같은 클래스·같은 리더 0xa11b80. CONFIRMED (T2 월드 연결 첫 S→C, 코드 0x7af310).
- 보낼 값: 현재 `messages.pc_first_message()` 그대로 = `[0, 0, 209, 0, "", 0, 0, 00×32]` (57 B).
  keyA == keyB → K=0 → 평문. 로그인 서버에서는 **실행 검증됨**, 월드 연결에서는 같은 키 설정 경로라 LIKELY.
- 미전송 시 증상: `Cannot Connect Server1! (FirstPacket)` (T1 실험에서 CONFIRMED).

---

## 3. T2 캡처의 월드 서버 초기 패킷 순서 (CONFIRMED 관측)

```
t      dir  class                 B     비고
85595  --   connect 월드
85752  S>C  PcFirstMessage        57
85797  C>S  PqSyncTick            8  ─┐ ×8 (응답 받을 때마다 다음 요청)
85956  S>C  PrSyncTick            12 ─┘
87064  C>S  PqSyncDateTime        4
87224  S>C  PrSyncDateTime        8   [1]
87226  C>S  PqWorldMoveIn         9   [1, 0]
87381  S>C  PrWorldMoveIn         8   [0]
87446  C>S  PqAuthLogin           16  u8[12]
87608  S>C  PrAuthLogin           16  요청 12 B 와 동일 바이트
87611  C>S  PqChaList             4
87758  S>C  PrChaList             133 → 캐릭터 목록 화면 (사용자 대기 32 s)
119898 C>S  PqChaSelect           48  u8[44]
120083 S>C  PrChaSelect           3258
120192 C>S  PqEsaleSearch         39
120237 S>C  PdVehicleAcquired 13, PdWorldBuffList 12, PrCsGetBalance 16, PrCsGetInventory 126, PdCsUnreadGift 8
120438 S>C  PrEsaleSearch 17, PdChaMoveZone 73
120497 C>S  PuNpcMapPosNotify, PuChaMoveZoneAck(20), PqAchvInit, PqEsaleQueryMySales, PqCsGetInventory, PqCsGetBalance,
            PuChaPosNotify ×2, PuLeaveLog_Login
120824 S>C  PdStatArchive 76, PdPortalAppear ×2, (PdNpcAppear+PdNpcPosNotify) ×4, PdEnterEield 12 [261],
            PrChangeQuickSlot ×11, PdStatArchive ×3, (PdFunEventInit+PdFunEventTimeChanged) ×75, PdChangeLevel,
            (PdReactorAppear+PdReactorCreatedNotify) ×58, PdStatArchive, PcMonsterAppear ×24
120981 S>C  PdStatArchive, PrQuestAccept ×5, PcMonsterAppear ×6, PrAchvInit ×2, PdAchvUpdateMission ×2
121112 S>C  PrEsaleQueryMySales, PrCsGetInventory, PrCsGetBalance, PdChangeLevel
```
주의: PdEnterEield 는 PuChaMoveZoneAck **이후** 묶음 안(포털/NPC 뒤)에 옴. 서버가 Ack 를 기다렸다가 보냈는지는 LIKELY (Ack 120502 → 첫 묶음 120824).

---

## 4. 패킷별 class / hash / 필드 구조

(오프셋 = 원본 리더가 채우는 객체 위치. 출처 net-message-schema.md §4·§5, proto-catalog index)

| class | hash | idx | 필드 | 상태 |
|---|---|---|---|---|
| PcFirstMessage | 007191ca | 1 | +c u32, +10 u16, +12 u8 국가코드, +14 u16 패치버전, +18 wstr, +1c u32 keyA, +20 u32 keyB, +24 u8[32] | 구조 CONFIRMED, 필드0/1/7 의미 UNKNOWN |
| PrSyncTick | 496925da | – | +c u64 서버 epoch ms | CONFIRMED |
| PrSyncDateTime | 38c0acd8 | – | +c u32 (=1) | 구조 CONFIRMED, 의미 UNKNOWN |
| PqWorldMoveIn / PrWorldMoveIn | 2ef383e7 / 3c0f16a6 | 525 / 706 | [u32, u8] / +c u32 result | CONFIRMED (0=성공, ≠0 → `PrWorldMoveIn error! (%d)`) |
| PqAuthLogin / PrAuthLogin | 0ee91300 / 403fd53f | 346 / 531 | u8[12] / +c u8, +d u8, +e u8, (+f), +10 u32 | 구조 CONFIRMED. T2 성공값 +c=1,+d=0,+e=0. +c=0 → 다른 경로, +e≠0 → PIN 분기 (코드 CONFIRMED) |
| PqChaList / PrChaList | 42dc33b9 / 65ede578 | 354 / 539 | – / +c u32 result, cnt × 캐릭터{…} | 상단 CONFIRMED, 캐릭터 원소 내부 LIKELY |
| PqChaSelect / PrChaSelect | 4be18ef7 / 7d385136 | 358 / 543 | u8[44] / +c u32 result, +10 StatArchive, +2e8 u16, +2ec wstr 이름, +2f0 u32, +2f4 u8, 리스트들(+318…+374) | 상단 CONFIRMED, 리스트 내부 LIKELY |
| PdChaMoveZone | 6b6e7a05 | 33 | +c u8[16] zoneKey, +1c u32 mapId, +20 u32, +24 u32 instId, cnt, +38 float3 위치, +44 u32, cnt, u8, +64 wstr, +68 wstr, +6c u8, +70 cnt, u8, +78 u8, +79 u8 | 구조 CONFIRMED, zoneKey/mapId/instId/위치 CONFIRMED(값 대응), 나머지 UNKNOWN |
| PuChaMoveZoneAck | 2cd696d5 | 720 | +c u8[16] zoneKey | CONFIRMED (그대로 반송) |
| PdEnterEield | 06a18575 | 88 | +c u64 mapId | CONFIRMED |
| PdStatArchive | (catalog) | – | StatArchive 만 (+10): u8[15] 마스크 + u8 + 비트별 필드 (§5 표) | 구조 CONFIRMED, 비트 의미 대부분 UNKNOWN |

---

## 5. 실제 값 vs 만들어야 하는 값

방침: **T2 캡처 원본 바이트 재생 + 최소 치환.** 모르는 필드는 건드리지 않는다 (PrLogin 에서 쓴 방식과 동일).

| 메시지 | 캡처 그대로 | 서버가 만들거나 치환 | 근거 |
|---|---|---|---|
| PcFirstMessage | – | 전부 생성 (key 0) | 기존 함수 |
| PrSyncTick | – | 현재 시각 ms | CONFIRMED 의미 |
| PrSyncDateTime | [1] | – | |
| PrWorldMoveIn | [0] | – | |
| PrAuthLogin | – | **클라가 보낸 PqAuthLogin 12 B 를 그대로 반송** | T2 관측: 요청=응답 바이트 동일 (1회 관측 → 규칙은 LIKELY) |
| PrChaList | 133 B 전체 | 캐릭터 이름(wstr)만 로컬 이름으로 교체 (선택) | 캐릭터 원소 LIKELY |
| PrChaSelect | 3258 B 전체 | 이름 wstr 만 교체 (선택). charId/instId 는 유지 | 리스트 내부 LIKELY |
| PdChaMoveZone | 73 B 전체 (zoneKey 01000000 05010000…, map 261, instId 0x10000001, 위치 56.9/64.43/2.59) | 없음 | |
| PdEnterEield | [261] | 없음 | |
| PdStatArchive (첫 번째 76 B) | 그대로 (플레이어 instId + 장비 4개) | 없음 | |
| 기타 Pd/Pr (Vehicle, Cs, Esale, Quest, Achv, FunEvent, Appear…) | 필요해지면 그대로 | 없음 | |

**T1 데이터 호환 위험 (반드시 오프라인 확인)**: T1 과 T2 의 `Data/aaa.pk`·.chi 는 다름 (sets-comparison.md). 캡처 안의 ID
(맵 261, 아이템 201012001·251110001 등, 스킬 2020001, 퀘스트 3575, NPC 4010011, 몬스터 3010010, 리액터 5010003 …)가
**T1 GameDb 에 존재하는지** DTTB 도구로 확인 후, 없는 ID 는 T1 에 있는 값으로 대체. (현재 UNKNOWN)

민감값: PrChaList/PrChaSelect 의 캐릭터명, PqAuthLogin 안의 사설 IP 형태 바이트 → fixtures 는 로컬 전용, 문서에는 마스킹.

---

## 6. 캐릭터 1명 제공 최소 데이터

| 항목 | 값 (캡처) | 사용처 |
|---|---|---|
| charId | 캡처값 (PrChaList 두 번째 필드 계열) | PrChaList, PrChaSelect |
| 이름 | 로컬 이름으로 교체 가능 | PrChaList, PrChaSelect +2ec |
| 외형/장비 ItemTable id | 캡처값 (T1 존재 확인 필요) | PrChaList, PrChaSelect StatArchive 비트 98 |
| 레벨/HP/MP/경험치 | 캡처 StatArchive 그대로 | PrChaSelect |
| 플레이어 instId | 0x10000001 | PdChaMoveZone +24, PdStatArchive 비트 81 |
| 존/맵/위치 | zoneKey, 261, (56.9, 64.43, 2.59) | PdChaMoveZone, PdEnterEield |
→ 모두 캡처 바이트 안에 이미 있음. 새로 설계할 필드 없음 (이름 교체 제외).

## 7. PrChaList 에 필요한 필드
`[+c u32 result=0, u32 cnt=1, 캐릭터{charId, 0, wstr 이름, u8/u16 외형 값들…, 장비 cnt × {slot, ItemTable ref, …}}]` — 원소 내부는 LIKELY.
구현: 캡처 133 B 재생. 이름 교체 시 wstr 길이 변화 → 뒤 바이트 위치 이동만 발생 (길이 접두 u32 이므로 안전, 교체 후 selftest 로 확인).

## 8. PrChaSelect 에 필요한 필드
`+c u32 result=0, +10 StatArchive(캐릭터 전체 상태), +2e8 u16, +2ec wstr 이름, +2f0 u32, +2f4 u8, 리스트들(인벤토리 레코드 등)`.
구현: 캡처 3258 B 재생. 필드 축소(빈 인벤토리 등)는 **2단계 이후** 선택 — 현재는 축소 시 어떤 필드가 필수인지 UNKNOWN.

## 9. PdChaMoveZone 값
캡처 그대로: zoneKey = `01000000 05010000 00000000 00000000`, mapId 261, +20 0, instId 0x10000001, 위치 float3 (56.9, 64.43, 2.59), 나머지 0/"".
zoneKey 의 0x105 = (group<<8)|map 해석은 LIKELY.

## 10. PuChaMoveZoneAck 처리
- 수신 u8[16] 을 보낸 zoneKey 와 비교해 로그 (불일치여도 진행, 기록만).
- Ack 수신 후 맵 묶음 전송 (§11/§12 단계별). T2 에서 Ack→첫 묶음 322 ms.
- 함께 오는 클라 요청(PqAchvInit, PqEsaleQueryMySales, PqCsGetInventory, PqCsGetBalance)은 캡처 응답(PrAchvInit, PrEsaleQueryMySales, PrCsGetInventory, PrCsGetBalance) 재생.
  PuNpcMapPosNotify, PuChaPosNotify, PuLeaveLog_* 는 응답 없음 (관측상 CONFIRMED) → 무시·기록.

## 11. PdEnterEield / PdStatArchive 필수 필드
- PdEnterEield: `u64 mapId = 261` 하나뿐 (CONFIRMED).
- PdStatArchive: 캡처 첫 76 B = 마스크 `…0200 04…` → 비트 81(instId 0x10000001) + 비트 98(장비 목록 4개).
  최소 필드가 무엇인지는 **SUSPECTED** (instId 만으로 충분할 수 있으나 미실험) → 1차는 캡처 76 B 그대로.

## 12. 맵 261 최소 진입 데이터
- 클라이언트 쪽: 맵 리소스(.chi/MapDb)는 클라 로컬 데이터 → **T1 데이터에 맵 261 이 있는지 오프라인 확인** 필요 (UNKNOWN; T2 데이터 기준으로는 "뮤렌 습지대" LIKELY).
- 서버 쪽 최소 후보 (SUSPECTED): PrChaSelect → PdChaMoveZone → (Ack) → PdStatArchive(76 B) → PdEnterEield.
- 없으면 대체: T1 에 261 이 없으면 T1 MapDb 의 다른 맵 id 로 PdChaMoveZone/PdEnterEield/zoneKey 를 함께 바꾸고, 위치는 해당 맵 좌표 필요 (UNKNOWN → 그 경우만 추가 분석).

## 13. NPC/몬스터/리액터를 처음부터 넣어야 하나 → **아니오 (1차 제외), 단 근거는 SUSPECTED**
- T2 에서 포털·NPC·리액터·몬스터는 모두 **서버가 Appear 로 보내는 것** (CONFIRMED) → 안 보내면 빈 맵이 될 것으로 예상.
- 빈 맵에서도 클라가 진입 완료하는지는 미실험 → 1차는 제외, 증상 보고 단계적으로 추가 (§14).
- 포털 2개(PdPortalAppear)는 가벼워 2차 후보 1순위.

---

## 14. 단계별 구현·검증 계획과 실패 시 추가할 패킷

실행 전 공통 오프라인 검증 (게임 없이):
1. 캡처 → fixtures 추출 스크립트 (S→C hex, 순서, t) — T2 캡처 읽기만.
2. selftest 확장: 모든 월드 메시지를 **T1 원본 readObject(Unicorn)** 로 정확 소비·클래스 일치 확인.
3. DTTB 존재 확인: 캡처 내 모든 테이블 ID(맵/아이템/스킬/퀘스트/NPC/몬스터/리액터/버프/탈것)가 T1 GameDb 에 있는지 표로 출력.
4. loopback_test 확장: 파이썬 클라가 캡처 C→S 를 재생해 월드 서버 전 구간 통과.

| 단계 | 서버가 보내는 것 | 성공 판정 | 실패 증상 → 조치 |
|---|---|---|---|
| W1 핸드셰이크 | PcFirstMessage, PrSyncTick×8, PrSyncDateTime | 클라가 PqWorldMoveIn 전송 | `(FirstPacket)` → 프레이밍/키 확인 / `doSyncTick fail!` → PrSyncTick 값·횟수 확인 |
| W2 월드 입장 | PrWorldMoveIn[0] | PqAuthLogin 수신 | `PrWorldMoveIn is not found!`/`error!` → result 확인 |
| W3 인증 | PrAuthLogin(요청 반송) | PqChaList 수신 | 멈춤/재요청 → 캡처 PrAuthLogin 바이트 그대로 사용, +c=1/+e=0 확인 |
| W4 캐릭터 목록 | PrChaList(캡처) | **캐릭터 목록 화면** (스크린샷) | 빈 목록/크래시 → selftest 재확인, T1 에 없는 아이템 ID 대체 |
| W5 캐릭터 선택 | PrChaSelect(캡처) + 부가 5개(Vehicle, WorldBuff, CsBalance, CsInventory, CsUnreadGift) + PqEsaleSearch 응답 → PdChaMoveZone | 클라가 PuChaMoveZoneAck 전송 | 오류창(-6, -1 …) → PrChaSelect 필드 / Ack 없음 → PrEsaleSearch·부가 메시지가 선행 필요한지 (캡처 순서대로 전부 전송) |
| W6 맵 진입 | (Ack 후) PdStatArchive(76 B), PdEnterEield[261] + 클라 Pq 4종 응답 | **맵 화면·캐릭터 표시** | 로딩 멈춤 → 캡처 묶음을 순서대로 추가: ① PdPortalAppear ② PrChangeQuickSlot·PdStatArchive×3 ③ PdChangeLevel ④ PrQuestAccept·PrAchvInit·PdAchvUpdateMission ⑤ NPC ⑥ 리액터 ⑦ 몬스터 ⑧ FunEvent — 한 묶음씩 추가하며 최소 집합 판정 |
| W7 유지 | PuChaPosNotify/PuLeaveLog_Position 무시 | 30 s 이상 연결 유지·이동 가능 | 연결 끊김 → keepalive 성격 응답 필요 여부 확인 (T2 에서 서버 주기 메시지 없음, CONFIRMED) |

T2 재접속을 검토하는 경우 (지금은 해당 없음):
- W4~W6 에서 T1 데이터에 없는 ID 가 많아 대체 불가 + 원본 필드 의미를 정적 분석으로 풀 수 없을 때.
- 캐릭터 생성·NPC/퀘스트 등 캡처에 없는 흐름을 목표로 할 때.

## 15. 지키는 원칙
원본 GameClient/T1/T2 파일 무수정, T2 캡처는 읽기만, fixtures·로그는 `tools/local_server/` 와 `analysis/` 에만.
각 단계 결과는 WORK.md 39절에 CONFIRMED/SUSPECTED 구분해 기록. 실행(게임 기동)은 사용자 승인 후.
