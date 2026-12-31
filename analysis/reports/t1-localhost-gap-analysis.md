# T1 localhost Game Server 누락 기능 원인 분석 (2026-09-29) — 분석만, 코드 변경 없음

> **[지난 기록]** Python 서버 시절의 계획 · 조사 문서다. "localhost" 는 옛 Python 서버를 뜻한다. 지금 상태는 [docs/STATUS.md](../../docs/STATUS.md).

비교 대상
- **T1-1 실서버 캡처** `analysis/net/T1-20260929-030325` (원본 불변, sha256 일치)
- **localhost 실행** 21:05 — 서버 `tools/local_server/logs/ep-20260929-210511.log`, 클라 `client-20260929-210525.log`
  (T1 클라 = EverPlanet_Free_Server\GameClient.exe, ep_server.py pin2=registered, entry-batch=none)
- 데이터: T1 GameDb (`extracted/T1/GameDb/@th`, SkillTable 4415행 decode 오류 0)
표기: CONFIRMED / LIKELY / UNKNOWN. 계정·캐릭터명·토큰 값은 기록하지 않음. T2 패킷은 비교 참고만, 구현에 쓰지 않음.

사용자 보고: Phase 1~5 성공 (로그인 → 월드 → 캐릭터 목록 → 선택 → PIN2 → 게임 서버 → 맵 257 진입).
문제: NPC 없음, 포털 없음, 스킬 습득 안 됨, 투사체 스킬 안 됨, 캐릭터 선택창 복귀 안 됨.

## 0. localhost 로그 요약 (게임 연결 c3)
| 시각 (s) | C→S | 서버 처리 |
|---|---|---|
| 44.236 | PuChaEnterServer (tokenB MATCH) | PdChaMoveZone 62 B |
| 44.35 | PuNpcMapPosNotify, PuChaMoveZoneAck (zoneKey MATCH), PqAchvInit, PqEsaleQueryMySales, PuLeaveLog_Login | Ack 뒤 **아무것도 보내지 않음** (entry-batch none), PrAchvInit·PrEsaleQueryMySales 응답 |
| 57.4 / 69.4 / 172.5 | PuChaSay, PuChaEmotion ×2 | 미처리 |
| 128.7 / 129.6 | PuCharUseSkill_Dd 43 B (2160002, 2160001, 대상 없음) | 미처리 |
| 131.3 | **PuCharUseSkill_AreaEvent** (2160003) | **미처리** |
| 138.4~139.4 | PuCharUseSkill_Heal ×3 (슬롯 403) | 미처리 |
| 278.2 / 280.8 / 306.9 | **PqChaOut ×3** | **미처리** |
| 286.5 | PqChannelInfo | 미처리 |
| (없음) | **PqSchoolSkillLearn 은 한 번도 오지 않음** | – |
클라 로그: 게임 연결 직후 **127.0.0.1:3395 로 connect 시도 (SYN_SENT, 수신자 없음)** — T1-1 의 3395 소켓(rv=-1)과 같은 동작. 용도 UNKNOWN.

## A. NPC / 몬스터 / 포털 / 리액터 초기화

### A.1 T1-1 맵 257 진입 직후 서버 송신 (c4, PdChaMoveZone 125447 → 첫 사용자 행동 141134)
| 시각 | 메시지 | 수 | 내용 |
|---|---|---|---|
| 125447 | PdChaMoveZone 62 B | 1 | (localhost 도 보냄) |
| 126825 | **PdNpcAppear** 45 B | 3 | [inst, NpcTable id 4010001 / 4010002 / 4010041, x, y, b16 0, 0…, 1, 0] |
| 126826 | **PdPortalAppear** 55 B | 1 | [inst, 0, 0, 1, float×3 (위치), b16 (1.0, …), 0, 0, 0, 1, ""] |
| 126826 | **PdReactorAppear** 70 B | 1 | [inst, ReactorTable 15010002, 0, -1, -1, b12 (float×3), b16, 1.0f, 0, 서버 틱, "", 0, 0, 0] |
| 126922~126925 | **PcMonsterAppear** 92/93/73 B | 27 | [inst, MonsterTable 3010001, 0, b15 마스크, 0, 1, 2, 1, 36, 0, 0, x, y, 2, 0, 0, 0, x, y, x, y, …] |
| 126947 / 126953 | PdChangeLevel 26 B / 24 B | 2 | 마스크 …2000 [4, 0] / …4000 [0] (의미 UNKNOWN) |
| 126955 | PcZoRemove | 2 | 0x6000xxxx (클라가 모르는 바닥 아이템 → 클라 PuDevLog "Cannot find removing zo") — 불필요 LIKELY |
| 126958 / 126971 | PrAchvInit / PrEsaleQueryMySales | 각 1 | 요청 응답 (localhost 도 보냄) |
| 이후 계속 | PdIntelIdlePathMove 24 B | 34 (15 s) | 몬스터 대기 이동 |
| 이후 | PdAchvUpdateMission | 98 | 업적 상태 |
| 153067~ (약 37 s 간격) | PdStatArchive 28 B [899, 300, 45→47→49] | – | 플레이어 수치 갱신 (회복 LIKELY) |

- [CONFIRMED] localhost 는 이 중 **Appear 계열을 하나도 보내지 않음** → NPC·포털·몬스터·리액터 미표시의 직접 원인.
- [CONFIRMED] 인스턴스 id = `0x70000000 | (맵 id << 12) | 순번` — 맵 257: 0x70101000~0x7010101F (NPC 000–002, 몬스터 003–01D, 포털 01E, 리액터 01F), 맵 258: 0x70102000~ (T1-1 두 맵에서 일치).
- [CONFIRMED] Appear 묶음은 **PuChaMoveZoneAck 뒤** 약 1.4 s 안에 전송 (T1-1 진입 3회 동일: 257 1회, 258 2회).
- [CONFIRMED] T1 맵 진입에 PdEnterEield 없음 (localhost 에서도 없이 맵 표시 — 사용자 확인).
- 같은 구조가 맵 258 에도 있음: T1-1 포털 진입(286184, NPC 3·포털 2·리액터 4·몬스터…) 과 재접속 진입(409502, + PdItemAppear ×3).

### A.2 데이터 출처 분리
| 값 | GameDb (T1) 에서 | T1-1 캡처에만 |
|---|---|---|
| NPC 종류 4010001/4010002/4010041 | NpcTable (존재 CONFIRMED) | – |
| 몬스터 종류 3010001 | MonsterTable (존재 CONFIRMED) | – |
| 리액터 종류 15010002, 5010020 | ReactorTable (존재 CONFIRMED) | – |
| 맵 257/258 이름·경로 | MapDb (n1:1 / n1:2) | – |
| **배치 좌표** (NPC x,y / 몬스터 x,y / 포털·리액터 float 위치) | **없음** — T1 GameDb XML 전체에서 NPC id 4010041 검색 결과 0 (배치 정보 없음) | **캡처만** |
| 스폰 수·구성 (몬스터 27, NPC 3…) | 없음 (`MapRegenRateTable.dttb` 는 재생성 비율 후보, 내용 미분석 UNKNOWN) | **캡처만** |
| 인스턴스 id | 규칙은 CONFIRMED (위) — 서버가 생성 가능 | 캡처 값 |
| 포털 목적지 (257 → 258, 도착 좌표) | UNKNOWN (맵 리소스/서버 데이터 미확인) | 캡처 1건 (PuEnterPortal → PdChaMoveZone 258) |
| 몬스터 상태 필드 (b15 마스크, 1, 2, 1, 36…) | 일부 MonsterTable 스탯일 가능성 UNKNOWN | 캡처 값 |
| 리액터 [9] (서버 틱) | – | 서버 시간값 (생성 필요 LIKELY) |

### A.3 fixture 구조 설계 (구현 전 제안)
`fixtures/T1-1-zones.json` (로컬 전용, 신규 추출기가 T1-1 events.jsonl 을 읽기만 해서 생성):
```
{ "source": ..., "events_sha256": ...,
  "zones": { "257": { "zone_key": "01000000 01010000 …", "entry_conn": 4, "entry_t": 125447,
                     "entities": [ { "kind": "npc|portal|reactor|monster", "cls": "PdNpcAppear", "inst": 1880100864,
                                     "table": "NpcTable", "table_id": 4010001, "pos": [281, 1146],
                                     "source": "capture", "hex": "<원본 바이트>" }, … ],
                     "after_entry": [ {"cls": "PdChangeLevel", "hex": …}, … ] },
             "258": { … } } }
```
- 1단계 송신: `hex` 를 그대로 재생 (PuChaMoveZoneAck 직후, 캡처 순서).
- 2단계(후속): `table_id` 는 GameDb 로 검증, `pos`·구성은 캡처에서 온 "배치 표"로 분리 보관 → 나중에 한국 원본 클라용 profile 이 같은 배치 표 + 자기 GameDb 로 메시지를 생성.
- 제외(1단계): PcZoRemove ×2 (클라가 모르는 id), PdAchvUpdateMission ×98 (업적), PdIntelIdlePathMove (몬스터 이동 — 정지 상태로 먼저 시험).

## B. 캐릭터 선택창 복귀

### B.1 T1-1 실제 흐름 (2회, c4·c5 게임 연결)
```
C PqChaOut (4 B)          → S PrChaOut [0] (8 B, 약 300 ms)
C PqChaList               → S PrChaList (274 B)        ← 같은 게임 연결 (재접속 없음)
C PqUserPin2Check         → S PrUserPin2Check [0,124,acct]
C PqChaSelect             → S PrChaSelect (3885 B) + S PdChaMoveServer   → 여기서 새 게임 연결
(2회째) … PrChaList 뒤 C PqWorldLeave (응답 관측 없음 — 캡처가 곧 끝남)
```
- [CONFIRMED 정정] 기존 요약의 "PqChaOut → 재접속 → PqChaList" 는 정확하지 않음: **PqChaList 는 같은 게임 연결에서** 오고, 재접속은 다시 캐릭터를 고른 뒤(PdChaMoveServer) 일어남.
- [CONFIRMED] localhost: PqChaOut 3회 도착, **PrChaOut 미전송** → 클라가 다음 요청(PqChaList)을 보내지 않음.
- [LIKELY] PrChaOut 만 추가하면 이후 PqChaList·PqUserPin2Check·PqChaSelect 는 현재 ep_server 처리기(역할 무관)로 응답됨 → 새 게임 연결까지 진행.
- 참고: PqWorldLeave 가 게임 연결에서 오면 현재 처리기가 PrWorldLeave(월드 연결 fixture)로 응답 — 게임 연결에서의 T1-1 응답은 미관측 (UNKNOWN).
- PqChannelInfo → PrChannelInfo [256, 1, 0, 46, 150, 1] 쌍은 T1-1 에 있음 (CONFIRMED). 채널 이동 PuTransferChannel 은 T1-1 에서 실패 응답(PdTransferChannelError)만 관측.

## C. 스킬 습득
- [CONFIRMED] T1-1 체인 (3회): `C PqSchoolSkillLearn [skillId]` → `S PrSchoolSkillLearn [0, b15 마스크 …2001…, 0, 1, skillId, 새 레벨, 0, n]` (약 250~350 ms). n = 0, 1, 2 (학습마다 증가, 의미 UNKNOWN). 추가 S→C 없음 (각 응답 전후 1 s).
  학습: 2160050 → Lv1, 2160002 → Lv2, 2160003 → Lv2.
- [CONFIRMED] localhost: **PqSchoolSkillLearn 이 서버에 도착하지 않음** → 서버 응답 문제가 아니라 **클라가 요청을 만들지 않음**.
- [CONFIRMED] localhost 가 재생하는 캐릭터 상태 = T1-1 첫 PrChaSelect (c3): PrChaList·PrChaSelect 레벨 필드 = **1**, 스킬 4개 모두 Lv1.
  T1-1 에서 실제 학습은 퀘스트 18 보고로 레벨 3 이 된 뒤 (PrQuestReport 18 → PuLeaveLog_LevelInfo l='3' → 278656 학습).
  T1 SkillTable 에 `skillLearnReqLv` (요구 레벨) 항목이 있음.
- [LIKELY] 원인 = 레벨 1 상태에서 학습 조건(요구 레벨 또는 포인트)이 충족되지 않아 클라가 요청하지 않음.
  근거: 두 번째 PrChaSelect(레벨 6, 406371)에서 첫 번째(레벨 1)와 달리 경험치 다음 필드 하나가 0 → 2 (포인트 LIKELY, 미확정).
- 시험 방법 (구현 아님, profile 선택): T1-1 **두 번째 PrChaSelect(3885 B)·PrChaList(274 B, 레벨 6)** 로 캐릭터 상태를 바꾸면 요청이 오는지 확인 가능.
  응답 fixture 는 요청 skillId 가 캡처된 3개(2160050/2160002/2160003) 중 하나일 때만 그대로 재생 가능 — 그 외는 필드 생성이 필요 (구조는 3 샘플로 CONFIRMED, 마스크·n 의미 UNKNOWN).
- UNKNOWN: 스킬 습득 UI 진입 방법(창/NPC), 요구 레벨 값의 SkillTable 위치.

## D. 투사체형 스킬
- [CONFIRMED] T1-1 캐릭터 스킬 (T1 SkillTable): 2160001 Close Attack(근접), 2160002 Brandish Hammer, **2160003 Hammer Throw = 투사체** ("앞으로 9 m 해머를 던짐", `SrAreaEvent`, Fx/ThunderGuarder/ThrowHammer), 2160004 Iron Hammer, 2160050 대상 고정.
  (T2 캐릭터는 마법사(2020001) — T1-1 캐릭터와 직업이 다름. T1 스킬 이름은 T1 SkillTable 기준.)
- [CONFIRMED] 스킬 id 인코딩: PuCharUseSkill_* [0] u64 = (스킬 레벨 << 32) | 스킬 id (0x20F581=2160001 …, 레벨 2 → 0x2_0020F582).
- [CONFIRMED] 투사체 체인 (T1-1 2회: 258080, 264892 — 같은 구조):
```
C PuCharUseSkill_AreaEvent 37 B [스킬 u64, 클라 틱, -1, x, y, b12 0, 0]
   (1.0 s / 2.1 s 뒤 — 지연 원인 UNKNOWN)
S PdStatArchive 36 B [마스크 …0204…, 0, 899, 1, 2160003, N]          (N 937/1297, 의미 UNKNOWN)
S PdSkillCast 46 B [마스크, 0, 시전자 899, 스킬 u64, k (7|3), b12 0, 0]
S PdStatArchive 26 B [마스크 …04…, 0, 899, 91→89]                      (소모 값 LIKELY MP)
S PdAreaEventCreate 28 B [영역 inst 0x7FFFBE30/0x7FFFBE26, 899, 스킬 u64, 0, x, y]   (x,y = 요청 값 CONFIRMED)
S PdAreaEventMove 24 B [영역 inst, 0, k, x, y]                         (k = PdSkillCast k)
(명중) S PdStatArchive 51 B [마스크, 0, 몬스터 inst, …, -17(피해), …, 899, 0, 2160003, 1, 0]
       + PdIntelChangeState [몬스터] + PdItemSpawn(드롭) + PdChangeLevel(경험치)   ← 서버가 판정·계산
S PcZoRemove [영역 inst]   (생성 뒤 1.3~1.7 s — 종료)
```
- 일반 공격(PuCharUseSkill_Dd)과의 차이: Dd 는 **클라가 대상과 피해값을 요청에 넣고** 서버가 PdStatArchive(대상)로 반영 (대상 없는 43 B Dd 는 T1-1 에서도 응답이 없거나 플레이어 PdStatArchive 1개뿐). 투사체(AreaEvent)는 **요청에 대상이 없고 서버가 영역을 만들고 명중을 판정**.
- [CONFIRMED] localhost: AreaEvent 요청은 **서버에 도착 (131.265 s), 서버가 응답하지 않음** → PdSkillCast/PdAreaEventCreate 없음 → 투사체 미표시.
- Heal (localhost 3회, 슬롯 403 = 퀘스트 18 보상 물약 위치로 보임): **T1-1 에 PuCharUseSkill_Heal 관측 없음 → T1 응답 UNKNOWN** (T2 의 PrInvenUse 흐름은 복사하지 않음).
- UNKNOWN: 요청→생성 지연(1.0/2.1 s), k 값(7/3), 영역 inst 할당 규칙, 명중 판정 기준(서버 측), PdStatArchive 36 의 N.

## E. 분류 요약
| 항목 | 상태 | 근거 |
|---|---|---|
| NPC/몬스터/포털/리액터 미표시 = Appear 미전송 | CONFIRMED | 로그 비교 |
| Appear 묶음 구조·순서·인스턴스 id 규칙 | CONFIRMED | T1-1 진입 3회 |
| 배치 좌표 = 캡처에만 존재 | CONFIRMED (T1 GameDb XML 에 없음) / 바이너리 표 UNKNOWN | 검색 |
| 복귀 실패 = PrChaOut 미전송 | CONFIRMED | 로그 비교 |
| PrChaOut 후 기존 처리기로 재선택 진행 | LIKELY | ep_server 처리기 역할 무관 |
| 스킬 습득 요청 미발생 | CONFIRMED | 로그 |
| 원인 = 레벨 1 상태 | LIKELY | PrChaSelect 비교, 학습 시점 |
| 투사체 = 2160003 AreaEvent, 서버 무응답 | CONFIRMED | 로그 + T1 SkillTable |
| 투사체 체인 구조 | CONFIRMED (2회) / 일부 값 UNKNOWN | T1-1 |
| 3395 보조 연결 | UNKNOWN (클라가 게임 서버 IP:3395 로 연결 시도, 게임 메시지 훅에는 아무것도 안 잡힘) | 클라 로그 + T1-1 sock |
| Heal / 채팅(PuChaSay) / 감정표현 응답 | UNKNOWN (T1-1 미관측) | – |

## F. 최소 구현 계획 (제안 — 승인 후 구현)
### Phase 5.1 맵 초기화
- 신규 `extract_t1_zones.py` → `fixtures/T1-1-zones.json` (A.3 구조, 맵 257·258).
- `profile_t1.py`: `zone_snapshot(map_id)` — PdChaMoveZone 의 맵에 맞는 entity 원본 바이트 목록.
- `ep_server.py`: PuChaMoveZoneAck 뒤 snapshot 전송 (새 `--entry-batch zone`, 기존 none/state 유지). NPC→포털→리액터→몬스터 순서 (T1-1 순).
- 성공 기준: NPC 3·포털 1·리액터 1·몬스터 27 표시.
### Phase 5.2 캐릭터 상태/위치
- 진입 직후 PdChangeLevel ×2 (기존 `state` 묶음) 포함 여부 시험, PdStatArchive 28 B 주기 전송은 보류 (캡처 값 재생만 가능, 의미 미확정).
- PuChaPosNotify 는 응답 없음 (T1-1 CONFIRMED) — 서버는 마지막 위치만 기록.
### Phase 6 캐릭터 선택창 복귀
- `profile_t1.py`: PrChaOut(c4 원본), PrChannelInfo(c4 원본).
- `ep_server.py`: `on_PqChaOut` → PrChaOut, `on_PqChannelInfo` → PrChannelInfo. 이후는 기존 처리기.
- 성공 기준: PqChaOut → 캐릭터 목록 → 게임 시작 → 새 게임 연결 → 맵 재진입.
### Phase 7 스킬 습득
- `profile_t1.py`: 캐릭터 상태 선택 옵션 `--char-state first|late` (late = T1-1 두 번째 PrChaList/PrChaSelect, 레벨 6). PrSchoolSkillLearn 원본 3개를 skillId 로 매칭.
- `ep_server.py`: `on_PqSchoolSkillLearn` → 매칭되면 원본 재생, 아니면 로그만.
- 먼저 late 상태에서 PqSchoolSkillLearn 이 오는지 확인 (오지 않으면 원인 재분석).
### Phase 8 기본 스킬/투사체
- `ep_server.py`: `on_PuCharUseSkill_AreaEvent` → PdSkillCast + PdAreaEventCreate(요청 x,y) + PdAreaEventMove, 약 1.5 s 뒤 PcZoRemove(영역). 필드는 T1-1 구조, 값 k·N·inst 는 캡처 값 (생성 규칙 UNKNOWN 표시).
  명중 판정·피해(PdStatArchive 51 B)는 몬스터 상태가 생긴 뒤 (Phase 5.1 이후) 별도.
- Dd(대상 있음) → PdStatArchive(대상) 반영은 몬스터 HP 모델이 필요 → Phase 8 후반.
### Phase 9 NPC/퀘스트/아이템
- t1-coverage.md 의 T1-1 CONFIRMED 체인 (NPC 대화 + PdNpcInteractAction 에코, 퀘스트 수락/보고, 줍기, 상점) — 이번 범위 밖.

### 수정 예정 파일 (승인 후)
| 파일 | 변경 |
|---|---|
| `tools/local_server/extract_t1_zones.py` | 신규 — T1-1 에서 맵별 진입 묶음 추출 (읽기 전용) |
| `tools/local_server/fixtures/T1-1-zones.json` | 신규 생성물 (로컬 전용) |
| `tools/local_server/profile_t1.py` | 슬롯 추가: zone_snapshot, PrChaOut, PrChannelInfo, char-state late, PrSchoolSkillLearn 매칭, AreaEvent 캡처 값 |
| `tools/local_server/ep_server.py` | 처리기 추가: PuChaMoveZoneAck 후 snapshot, PqChaOut, PqChannelInfo, PqSchoolSkillLearn, PuCharUseSkill_AreaEvent |
| `tools/local_server/messages.py` | (Phase 8) PdSkillCast / PdAreaEventCreate / PdAreaEventMove 빌더 추가만 |
| `tools/local_server/ep_selftest.py` | 새 메시지 원본 reader 검증 + 루프백 확장 (복귀·AreaEvent) |
변경 없음: T1-1 raw capture, fixtures/T1-1.json, login_server.py, world_server.py, T2 파일, 기존 분석 문서.


---

## [추가 2026-09-29] Phase 5.1 실제 실행 결과 분석 (코드 변경 없음)
실행: `ep_server.py --entry-batch zone` + T1 클라 (client_probe, UAC). 서버 로그 = 해당 실행의 콘솔 출력 (c4 로그인 ~ c6 게임 연결 608.5 s 종료).
(같은 서버 실행 앞부분 c1~c3: 사용자의 캐릭터 생성 시도 — PqChaCheckName[wstr 6자] 미처리 → 클라 정지, 범위 밖·기록만. "test" 는 서버 요청 없이 클라에서 금지어 처리.)

### Phase 5.1 판정 — 초기 오브젝트 생성 **성공**
| 항목 | 서버 로그 | 사용자 관찰 | 판정 |
|---|---|---|---|
| 맵 진입 | PdChaMoveZone(257) → Ack zoneKey MATCH (391.242) | 맵 257 진입 | CONFIRMED |
| NPC | PdNpcAppear ×3 전송 (entry-batch 34개 중) | 3명 표시 | CONFIRMED |
| 포털 | PdPortalAppear ×1 | 1개 표시 | CONFIRMED |
| 리액터 | PdReactorAppear ×1 전송 | 관찰 보고 없음 | 전송 CONFIRMED / 표시 미확인 |
| 몬스터 | PcMonsterAppear ×27 | 정상 표시 (수 미계수) | CONFIRMED (수는 미확인) |
NPC 대화·스킬·포털 이동 실패는 5.1 실패가 아니라 다음 단계 GAP.

### C 키 스킬 (GAP)
- 요청: 410.284 `PuCharUseSkill_AreaEvent` 37 B = [스킬 u64 0x1_0020F583 = **2160003 Hammer Throw Lv1**, 클라 틱 0x11472F3A, -1, **x 177, y 1424**, 0×…] — 1회.
- 서버 응답: 없음 ("not handled").
- T1-1 동일 스킬 (2회, 같은 구성): 요청 뒤 1.0~2.1 s 에 `PdStatArchive 36 B [899, 1, 2160003, N]` → `PdSkillCast` → `PdStatArchive 26 B [899, MP]` → `PdAreaEventCreate [영역, 899, 스킬, 0, x, y]` → `PdAreaEventMove` → (명중 시 피해·처치 묶음) → 1.3~1.7 s 뒤 `PcZoRemove [영역]`.
- 누락: 위 체인 전체. **시간 순서상 첫 누락 = PdStatArchive 36 B (스킬 2160003 상태)**. 5개는 T1-1 에서 항상 함께 나타남 (2/2) — 로그만으로 어느 하나가 투사체 표시에 단독으로 필요한지는 판별 불가 (UNKNOWN) → 한 묶음으로 취급.
- 원인: 서버가 AreaEvent 에 응답하지 않음 (CONFIRMED). 캐릭터 모션은 클라 로컬, 투사체 객체(영역)는 서버 생성 (LIKELY — PdAreaEventCreate 가 요청 x,y 로 영역을 만듦).
- "다른 스킬": 이번 실행의 나머지 스킬 요청은 `PuCharUseSkill_Heal` ×11 = **물약** (스킬 2111103 HP 물약 / 2111104 MP 물약 — T1 SkillTable `SrHeal`, Fx/Item/recoverHp·Mp, 슬롯 402/403). T1-1 에 Heal 관측 없음 → T1 응답 UNKNOWN. 근접 스킬(Dd) 요청은 이번 실행에 없음.

### 포털 (GAP)
- 요청: 516.020 `PuEnterPortal` [**0x7010101E**] = 스냅샷의 PdPortalAppear 인스턴스와 일치 (CONFIRMED). 목적지 맵은 요청에 없음.
- 서버 응답: 없음 → PdChaMoveZone 미전송, 이후 Ack·맵 초기화도 없음.
- T1-1 (285880): PuEnterPortal[0x7010101E] → **304 ms 뒤 PdChaMoveZone 73 B** [zoneKey (1, 0x102), **258**, …, 위치, -1, 0, **0**, "", "", 0×5] → C PuNpcMapPosNotify, PuChaMoveZoneAck, PqAchvInit → S 맵 258 스냅샷 (NPC 3 · 포털 2 · 리액터 4 · 몬스터 29 · PdChangeLevel 2 · PrAchvInit …). 같은 연결, 257 오브젝트 제거 패킷 없음.
- 원인: PdChaMoveZone 미전송 (CONFIRMED). 멈춤: PuEnterPortal 뒤에도 클라는 PuChaEmotion(529.0), PuLeaveLog_Stat/SkillStat(536.4) 을 보냄 → 프로세스·연결은 살아 있고 **존 이동 응답 대기 상태** (LIKELY). 연결 종료 608.5 s = 사용자 강제 종료.
- 목적지·도착 위치는 서버 데이터 (T1-1 캡처 1건: 포털 0x7010101E → 258).

### NPC (GAP)
- 요청: `PuNpcInteractHello` ×5 — 0x70101002(4010041) ×2 (414.8, 415.7), 0x70101001(4010002) ×2 (442.0, 476.1), 0x70101000(4010001) ×1 (453.7).
- 서버 응답: 없음.
- T1-1: Hello[0x70101002] → **368 ms 뒤 PdNpcInteractResponse 372 B** [1, npc, 0, 0, 1, 1, "", 대사, …] → C PuNpcInteractAction[npc, 04] → S **PdNpcInteractAction 16 B** [npc u32, 899 u32, 코드 u32 = 04] (에코) …
- 누락: 첫 번째 = **PdNpcInteractResponse**. 그 뒤 PdNpcInteractAction 에코.
- 원인: 서버 무응답 (CONFIRMED). T1-1 Response 원본은 **4010041 (맵 257) 1종**과 맵 258 NPC(4010004, 4010003)만 존재 — 4010001·4010002 의 Response 는 캡처 없음 (UNKNOWN, 대사 출처도 미확인).

### 다음 구현 우선순위 (이번 로그 근거)
1. **포털 이동** — 클라가 멈추는 유일한 항목. PuEnterPortal[0x7010101E] → T1-1 PdChaMoveZone(258) 원본 + 맵 258 스냅샷 (T1-1 에 전부 있음, 추출기 확장 필요).
2. **Phase 6 복귀** (PqChaOut → PrChaOut) — 앞선 실행에서 PqChaOut 무응답 CONFIRMED, 이미 승인된 다음 단계.
3. **NPC 4010041 대화 시작** — Hello → Response(원본) → Action ↔ PdNpcInteractAction 에코. 다른 NPC 는 캡처 없음.
4. **Hammer Throw** — AreaEvent 5종 묶음 (원본 구조, x·y 는 요청값).
5. 물약(Heal) — T1-1 데이터 없음 → 추가 T1 캡처 필요 (UNKNOWN).


---

## [추가 2026-09-29 21:54] 포털 왕복 + Phase 6 실제 실행 분석 (코드 변경 없음)
로그: `tools/local_server/logs/ep-20260929-215418.log` (콘솔 출력은 일부 줄 누락 — 아래 "로그 결함"), 클라 `client-*` 21:54.
사용자 관찰: 257 진입 → 포털 이동 성공 ("256" 으로 보고) → NPC 표시 → 되돌아가는 포털에서 멈춤.

### Phase 6 — 성공 (CONFIRMED, 로그)
c3 게임 연결: PqChaOut(54.322) → PrChaOut → PqChaList → PrChaList → PqUserPin2Check → PrUserPin2Check → PqChaSelect → PrChaSelect + PdChaMoveServer(71.119)
→ c3 클라가 닫음 → **c4 새 게임 연결** PuChaEnterServer(tokenB MATCH) → PdChaMoveZone(257) → Ack(zoneKey MATCH) → 257 스냅샷 34개 재전송.

### 포털 257 → 258 — 성공 (CONFIRMED)
- 163.984 C PuEnterPortal [**0x7010101E**] (257 스냅샷의 포털) → 같은 ms S PdChaMoveZone **73 B** (T1-1 원본, zoneKey (1, 0x102), **맵 258**, 위치 (70.79, 12.11, -3.25), [8]=0 + wstr 2개)
- 164.046 C PuNpcMapPosNotify, 164.048 C PuChaMoveZoneAck (zoneKey MATCH, 258), 164.049 S 258 스냅샷 40개 (NPC 3·포털 2·리액터 4·몬스터 29·PdChangeLevel 2), 164.054 C PqAchvInit → S PrAchvInit.
- **맵 번호: 로그상 목적지는 258** (0x102 = MapDb n1:2 "Modest Labour camp"). 사용자 보고의 "256" 에 해당하는 맵(n1:0)은 T1 MapDb n1 그룹에 없음 → 256 은 표기 착오로 보임 (화면 확인 필요).

### 포털 258 → 257 — 실패 (CONFIRMED 원인)
- 176.321 C PuEnterPortal [**0x70102020**] (258 스냅샷의 첫 번째 포털) → 서버: "no captured destination for this portal — not answered" → **PdChaMoveZone 미전송**, Ack·257 스냅샷 없음.
- 마지막 정상 왕복: 164.054 PqAchvInit → PrAchvInit (서버의 마지막 송신).
- 멈춤 직전: 176.216 PuChaPosNotify → **176.321 PuEnterPortal[0x70102020]** (응답 없음) → 176.416 PuChaPosNotify 1건 → 이후 PuLeaveLog_Position 15건(약 8 s 간격)만, 289.854 까지. 클라 종료 284 s(프로브) / 연결 종료 294.7 s = 사용자 강제 종료.
  → 연결·프로세스는 살아 있고 위치 송신이 멈춤 = **존 이동 응답 대기** (LIKELY, 5.1 의 무응답 포털과 같은 양상).

### 최초 257 진입 vs 재진입 257 (Phase 6 후 c4) — 차이 없음
| 항목 | 최초 (c3, 44.786) | 재진입 (c4, 71.499) |
|---|---|---|
| PdChaMoveZone | T1-1 원본 62 B (맵 257, zoneKey (1,0x101), 플레이어 899, 위치 (48.51, 367.28, -1.0), [2]·[6] 원본값) | **같은 바이트** |
| PuChaMoveZoneAck | zoneKey MATCH | zoneKey MATCH |
| 이후 C2S | PuNpcMapPosNotify, Ack, PqAchvInit, PqEsaleQueryMySales, PuLeaveLog_Login | 같음 |
| 스냅샷 | 34개 (NPC 0x70101000-002 → 포털 01E → 리액터 01F → 몬스터 003-01D → PdChangeLevel×2) | 같은 34개·같은 순서·같은 inst |
(요청된 "256→257 재진입"은 일어나지 않았으므로 비교 불가 — 대신 Phase 6 재진입과 비교.)

### 두 포털 요청 비교
| | 257 → 258 | 258 → (257?) |
|---|---|---|
| 요청 | PuEnterPortal 8 B [0x7010101E] | PuEnterPortal 8 B [0x70102020] — 같은 구조 |
| 포털 위치 (스냅샷 PdPortalAppear) | (88.16, 402.33, -0.90) | (70.79, 10.11, -3.25) |
| 서버 응답 | PdChaMoveZone 73 B (캡처) | 없음 |
| 목적지 | 258 (캡처) | **데이터 없음** |
| 도착 위치 | (70.79, 12.11, -3.25) | 데이터 없음 |
| Ack | zoneKey (1, 0x102) | 없음 |

### T1-1 비교
- [CONFIRMED] T1-1 의 포털 이동은 **1회뿐** (PuEnterPortal 1건: 257 → 258). **258 → 257 포털 이동은 T1-1 에 없음** (258 재진입은 캐릭터 재선택 경로였음).
- [CONFIRMED] 따라서 포털 0x70102020 / 0x70102021 의 목적지·도착 위치·PdChaMoveZone 원본은 캡처에 없음. T1 MapDb 에는 맵별 rebirthMapId / linkMapId 만 있고 포털별 목적지 표 없음 (n1:1, n1:2 항목에는 linkMapId 도 없음).
- [LIKELY] 0x70102020 = 257 로 돌아가는 포털: 258 도착 위치 (70.79, 12.11) 가 이 포털 (70.79, 10.11) 바로 옆. 257 쪽 도착 위치는 257 포털 0x7010101E (88.16, 402.33) 근처로 추정되나 **값 미확인**.

### 원인 후보
- CONFIRMED: 258 → 257 포털 요청에 대한 서버 응답(PdChaMoveZone)이 없음 — 서버의 포털 표에 0x70102020 이 없기 때문 (캡처 1건만 등록).
- LIKELY: 클라 "멈춤" = PdChaMoveZone 대기 상태 (위치 송신 중단, keepalive 지속).
- LIKELY: 0x70102020 의 목적지 = 257.
- UNKNOWN: 257 도착 위치, 이 포털 이동의 PdChaMoveZone 필드값([2], [6], [8]/wstr 유무), 0x70102021 의 목적지.

### 로그 결함 (기록만, 이번에는 수정하지 않음)
`login_server.Log` 는 파일 기록 후 print 하며 ValueError/OSError 를 무시함 — 한국어/특수문자(—) 줄이 cp949 콘솔에서 UnicodeEncodeError 로 **콘솔에서만 누락**. 로그 파일은 완전. 분석은 로그 파일 기준으로 할 것.

### 다음 수정 대상 (하나)
**포털 0x70102020 (258 → 257) 의 PdChaMoveZone 응답.** 필요한 목적지 데이터가 T1-1 에 없으므로 방법 선택이 필요:
(a) T1 실서버에서 258 → 257 포털 이동을 1회 캡처해 원본 바이트 확보 (가장 확실), 또는
(b) 캡처된 257 진입용 PdChaMoveZone(62 B, 초기 스폰 위치) 을 재사용 — 도착 위치가 실서버와 다를 수 있음 (가정 표시 필요).


---

## [추가 2026-09-29 22:39] Phase A — T1-2 포털 원본 적용 결과
구현: `extract_t1_zones.py` 포털 기록에 player_id(+28)·field2(+24)·pos 추가 (추출기만; 기존 T1-1-zones.json 은 재생성하지 않음, sha256 불변 확인).
`fixtures/T1-2-zones.json` 신규 (T1-2 raw 에서 추출: 포털 0x7010101E→258, 0x70102020→257, 0x70102021→259, 맵 257/258/259 스냅샷).
`profile_t1.py`: T1-1-zones 를 기본으로, T1-2 에서는 **기본에 없는 포털(0x70102020, 0x70102021)과 맵(259)만** 추가. T1-2 포털의 PdChaMoveZone 은
원본 바이트 그대로 보내되 **플레이어 id(+28, 캡처 캐릭터 1509)만 현재 캐릭터 id(899, 진입 PdChaMoveZone +28)로 교체**. field [2](+24) 는 캡처값 그대로 (정규화 안 함).
`ep_server.py`: 포털 로그에 fixture 출처·id 교체 기록, 로그 문구의 `—` → `-` (콘솔 누락 방지). selftest: 258→257 을 T1-2 원본 요청으로 재생,
응답이 T1-2 원본과 +28..29 외 동일함 확인 — ALL OK.
실제 T1 클라 (로그 `logs/ep-20260929-223915.log`):
- 257 → 258 (0x7010101E, T1-1 원본) Ack MATCH, 258 스냅샷 [CONFIRMED]
- **258 → 257 (0x70102020, T1-2 원본, id 1509→899, [2]=1732945531 그대로) Ack MATCH, 257 스냅샷, 멈춤 없음** [CONFIRMED][USER_OBSERVED 왕복 성공]
- 257 → 258 재이동 성공, 258 → 259 (0x70102021) Ack MATCH [CONFIRMED]
- 259 의 포털 0x7010300C: 캡처 목적지 없음 → 무응답 (예상대로, 클라 종료 117.5 s)
판단: [2] 가 다른 세션 값(T1-2)이어도 클라 진행에 문제 없음 (관측). 의미는 여전히 UNKNOWN.
남은 문제: 259 에서 나가는 포털(0x7010300C, 0x7010300D) 목적지 데이터 없음.
