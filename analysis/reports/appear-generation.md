# 맵 진입 상태 생성 (캡처 재생 → Game Data → World State → Serializer)

작성 2026-10-02. 도구: `tools/local_server/world_state.py` (World / MapState / NpcState + 직렬화기),
`tools/local_server/appear_gen_check.py` (생성 vs 캡처 바이트 비교 → `analysis/appear-gen/check.json`),
selftest part12.

순서 (사용자 지정): PdChaMoveZone → NPC (완료, 실제 클라 확인) → Portal (완료, 실제 클라 확인) → Reactor (완료, 실제 클라 확인; 채집 보상 보류) → **Monster (구현, 실제 클라 대기)**.

상태 표기: CONFIRMED (모든 표본 일치) / LIKELY / SUSPECTED / UNKNOWN. 표본 수를 함께 적는다.
"selftest 통과" = T1 원본 리더(Unicorn)가 읽고 캡처와 바이트 비교가 맞았다는 뜻이며, 실제 클라이언트 동작 검증이 아니다.

---

## 1. PdChaMoveZone 일반화

`world_state.pd_cha_move_zone(map, player, pos, field2, entry)`.
비교 대상: T1 세션 전체 events.jsonl 의 PdChaMoveZone 23개 (진입 62 B ×6, 포탈 73 B ×17).
입력으로 주는 값 = 맵 id, player, 위치, field2 (캡처값). 나머지 바이트는 모두 직렬화기가 만든다.

결과: **22/23 바이트 동일**. 1개 차이 = T1-2 첫 진입 (map 257) 꼬리 +57, +61 이 01 (다른 5개 진입은 00) — 의미 UNKNOWN, 임의로 맞추지 않음.

| 오프셋 | 필드 | 값 / 규칙 | 상태 |
|---|---|---|---|
| +4 | zoneKey 16 B | [u32 1][u16 map][u16 0][u64 0] | CONFIRMED 23/23 T1 + 6/6 T2 |
| +20 | map id | 목적지 맵 | CONFIRMED |
| +24 | field2 | T1: 같은 서버 실행 안에서 맵 그룹별 동일값 (257·258=1732945531, 259=1734071109, 260–263=1732945546; T1-1 은 1659967843), unix 시각처럼 보임. T2 = 0 | UNKNOWN — 캡처 템플릿 값 유지 (기존 동작과 같음) |
| +28 | player id | 세션 캐릭터 | CONFIRMED |
| +32 | u32 0 | 23/23 | 의미 UNKNOWN |
| +36 | 위치 f32×3 | 저장 위치 / 캡처 도착 / 도착 규칙 / (캡처 없는 맵) 첫 포탈 규칙 | 값 CONFIRMED, 규칙은 별도 (server-character-state.md) |
| +48 | i32 −1 | 23/23 | UNKNOWN |
| +52 | u32 0 | 23/23 | UNKNOWN |
| +56 | u8 flag | 1 = 게임서버 진입 (62 B, 6/6), 0 = 포탈 이동 (73 B, 17/17) | 구조 CONFIRMED, 의미 LIKELY |
| +57 | 꼬리 | flag 1: 5 B (00×5 5/6, 01 00 00 00 01 1/6) / flag 0: wstr "" ×2 + 8 B 0 | UNKNOWN |

변경: 서버의 진입 PdChaMoveZone 이 이제 62 B 진입 형식 (이전: 포탈 템플릿 73 B). T1-1 재접속(c5, 맵 258) 캡처와 **바이트 동일** (selftest part12).
캡처 없는 맵도 zoneKey 를 만들 수 있으나 **기본은 막혀 있음** (`--uncaptured-maps` 테스트 옵션에서만 진입 허용).

## 2. Appear 4종 — 구조와 데이터 출처

맵 진입 순서 (7/7 맵): NPC → Portal → Reactor → Monster → PdChangeLevel ×2. (263 의 0x70107045 NPC 만 리액터 뒤 — 정적 배치 아님.)

인스턴스 id (4종 공통): `0x70000000 | map << 12 | slot`, slot = 맵 파일 객체 순서 MoNpc, MoMonster(스폰 포인트), MoPortal, MoReactor
(tools/map_catalog.py `predicted_t1_instance`). NPC 는 맨 앞이라 모든 맵에서 결정됨. 포탈/리액터/몬스터는 1 포인트 = 1 스폰인 맵에서만 결정 (261/262 는 UNKNOWN).

| 종류 | 길이 | 구조 (T1 원본 리더 디코딩) | 테이블/맵 파일로 만들 수 있는 것 | 캡처에만 있는 것 / UNKNOWN |
|---|---|---|---|---|
| NPC | 45 B (경로 NPC 65 B) | [inst][npcId][u16 x][u16 y][f32×4 orient][u8][u8][u32 cnt][u8][u8][u32 state][state 꼬리] | 전부 (아래 3장) | 경로 NPC state 3 꼬리, 서버 스폰 NPC |
| Portal | 55 B (모델 경로 있으면 더 김) | [inst][u16 0][u16 0][u8 1][f32 x,y,z][f32×4 (1,0,0,0)][u32 (0 / 0x00400400)][u32 0][u32 0][u8 1][wstr modelPath] | 위치 (맵 파일 MoPortal pos), modelPath (맵 파일), 목적지 (서버측, PuEnterPortal 응답) | u32 0x00400400 (던전 입구 1건), 회전 고정 여부 — Portal 단계에서 분석 |
| Reactor | 70 B | [inst][reactorId][u32 0][i16 −1][i16 −1][f32 x,y,z][f32×4 orient][f32 1.0][u32 0][u32 (예 1667076531)][wstr][cnt][u8][u8] | id, 위치, 회전 (맵 파일) | u32 시각 같은 값 (리액터마다 다름), 상태값 — Reactor 단계에서 분석 |
| Monster | 92–93 B (73 B = 잘린 형태) | [inst][monsterId][u8][b15 StatArchive mask][… vint 레벨, vint HP …][u16 x][u16 y][상태/이동 블록 (x,y 반복)] | id (스폰 포인트 후보), 위치 근사 (스폰 포인트), 레벨/HP (MonsterTable) | 스폰 위치(포인트 주변 랜덤), 이동 블록, mask 의 의미 일부 — Monster 단계에서 분석 |

"캡처 재생"(원본 바이트 그대로) 과 "테이블 → 직렬화" 의 구분: 서버 로그의 entry-batch 출처 표시가
`world(...)` = 직렬화, `capture(...)` = 원본 바이트 재생.

## 3. NPC Appear 일반화 (구현 완료)

`NpcState.appear()` → `pd_npc_appear(inst, npc, x4, y4, orient)`. 데이터 출처 = K 맵 파일 (map-catalog.json `objects.npcs`).

비교: 4개 스냅샷 파일 × 7개 맵의 NPC 패킷 92개 (같은 맵 재캡처 중복 포함; 고유 인스턴스 51 = 동일 49, 경로 NPC 1, 캡처 전용 1):

| 결과 | 수 | 내용 |
|---|---|---|
| 바이트 동일 | **88** | 모든 정지 NPC |
| 다름 | 3 | 259 0x7010300B 4010022 (idleMoveType=path, JeffPatrol) — state/꼬리만 다름 (T1-2/3/4 동일 패킷) |
| 캡처에만 있음 | 1 | 263 0x70107045 4010051 — K 맵 파일에 없음 (서버 스폰, 출처 UNKNOWN) |
| 생성에만 있음 | 0 | |

| 필드 | 규칙 | 상태 |
|---|---|---|
| inst | 0x70000000 \| map<<12 \| NPC index | CONFIRMED 50/50 (정적 NPC 고유 인스턴스) |
| npcId | 맵 파일 npcId | CONFIRMED 50/50 |
| x, y (u16) | round(맵 파일 pos × 4) | CONFIRMED 50/50 |
| orient (f32×4) | 맵 파일 `orient` 4개 값 그대로, 없으면 0×16 | CONFIRMED 50/50 (orient 값 있는 6건 포함) |
| u8, u8, u32 cnt, u8, u8 | 0 | 50/50 0, 의미 UNKNOWN |
| state u32 | 1 = 정지 (49/50), 3 = 경로 이동 (1/50) | 값 CONFIRMED, 의미 LIKELY |
| state 1 꼬리 | u8 0 | 49/49 |
| state 3 꼬리 | [u8 3][u16 x,y][u32 0][u32 0][u16 x,y][u16 x,y] (경로 구간으로 보임) | UNKNOWN — 생성 안 함 |

서버 적용 (`--appear-gen npc`, 기본값):
- 캡처 맵: NPC 는 world 상태에서 직렬화. 경로 NPC 와 맵 파일에 없는 NPC 만 캡처 바이트 (로그에 사유 표시).
  결과적으로 7개 맵의 진입 배치 전체가 기존 캡처 재생과 **바이트 동일** (selftest part12).
- NPC 대화 (PuNpcInteractHello) 의 npc id 조회: 스냅샷에 없으면 world 상태 (어느 맵이든 inst 로 맵/슬롯 계산).
- 캡처 없는 맵 (`--uncaptured-maps` 테스트 옵션): NPC Appear 만 전송. 포탈/리액터/몬스터 Appear 없음 → **나갈 포탈이 없음**.
  재접속 시 옵션을 끄면 저장 맵이 진입 불가 → 기본 맵(257)으로 들어간다.
- 경로 NPC 가 캡처 없는 맵에 있으면 state 1 (정지) 로 보냄 — 순찰하지 않음.

## 4. NPC 실제 클라이언트 테스트 — 완료 (사용자, 2026-10-02)

`RunEverPlanetServer.bat --uncaptured-maps --start-map 513` (n2:1 Skylight Harbor, 캡처 없음):
맵 진입·플레이어 표시·NPC 29명 표시/위치/방향·NPC 대화 **정상**. 캡처 맵의 NPC 표시·대화도 기존과 동일.
→ NPC Appear 일반화 실제 한국 클라 CONFIRMED.

## 5. Portal Appear 일반화 (완료, 실제 클라 확인)

`PortalState.appear()` → `pd_portal_appear(...)`. 데이터 = K 맵 파일 MoPortal (map-catalog.json `objects.portals[].raw_attrs`).

### 5.1 구조 (T1 원본 리더 디코딩 + 캡처 13개 고유 포탈)

| 오프셋 | 필드 | 규칙 / 출처 | 상태 |
|---|---|---|---|
| +4 | inst | 0x70000000 \| map<<12 \| (NPC 수 + 몬스터 슬롯 수 + 포탈 index) | CONFIRMED 13/13 |
| +8 | u16, u16, u8 | 0, 0, 1 | 13/13 상수, 의미 UNKNOWN |
| +13 | f32 x, y, z | 맵 파일 pos (텍스트 → f32) | CONFIRMED 13/13 |
| +25 | f32×4 회전 | `orient` 없음 → (1,0,0,0) | CONFIRMED 13/13. `orient` 있는 포탈(맵 파일 62개)은 캡처 없음 → 4개 값을 그대로 넣음 = UNKNOWN |
| +41 | u32 목적지 코드 | 필드 맵 `nG:M` → 0; 인스턴스 던전 `iN` → 0x400000 \| N<<10 | 0: CONFIRMED 11/11, 던전: LIKELY 2/2 (i1 0x00400400, i2 0x00400800); `e…` 대상 UNKNOWN (0) |
| +45 | u32 | 0 | 13/13, 의미 UNKNOWN |
| +49 | u8 isInvisible | 맵 파일 isInvisible (없으면 0) | CONFIRMED 1/1 (=1) + 12/12 (0) |
| +50 | u8 | 1 | 13/13, 의미 UNKNOWN |
| +51 | wstr modelPath | 맵 파일 modelPath (없으면 "") | CONFIRMED 1/1 + 12/12 |

목적지 맵 자체는 Appear 에 없다 (서버가 PuEnterPortal 에 PdChaMoveZone 으로 응답). 목적지 = 맵 파일 `targetMapId` `nG:M` → G×256+M:
캡처된 포탈 이동 13/13 일치 (CONFIRMED).

캡처에 한 번도 나오지 않은 맵 파일 속성 (패킷/서버 영향 UNKNOWN, 로그에 `unobserved attrs` 표시):
`orient` 62, `targetMapObjectId` 155 (#start, enter, out …), `portalType` 13 (hubSave/hubLoad), `enterGeneralScriptId` 9, `checkChaLevelLimit` 2.

### 5.2 인스턴스 슬롯 — 몬스터 수 의존

포탈/리액터 슬롯은 몬스터 슬롯 뒤에 온다. 몬스터 슬롯 수:
- 단일 스폰 맵 (모든 포인트가 spawnNumber1Pb 만) = 포인트 수 — CONFIRMED (257/258/259/260/263).
- 다중 스폰 맵 (spawnNumber2Pb 있는 포인트) = **실제 스폰된 몬스터 수** — 261: 4+37 = 0x29, 262: 4+61 = 0x41 = 첫 포탈 슬롯 (CONFIRMED 2/2). 서버의 확률 롤 결과.
  → 캡처 스냅샷이 있으면 그 몬스터 수, 없으면 최댓값 (포인트당 최대 spawnNumber) — 캡처 없는 맵의 실제 롤은 UNKNOWN. 인스턴스 번호는 서버가 일관되게 쓰기만 하면 되므로 클라 동작에는 영향 없을 것으로 봄 (LIKELY, Monster 단계에서 롤 구현 시 같은 값 사용).

### 5.3 비교 결과

| 항목 | 결과 |
|---|---|
| PdPortalAppear (4개 스냅샷 파일 27 패킷 / 고유 13) | **27/27 바이트 동일** (모델 경로 111 B, 숨김 포탈 포함) |
| 포탈 목적지 (캡처 PuEnterPortal → PdChaMoveZone 13건) | 13/13 = 맵 파일 targetMapId |
| 캡처된 포탈 이동 9종을 World 상태로 재생성 | 8/9 바이트 동일, 1 (0x7010300C 259→258, T1-3) 은 field2 만 다름 (캡처 1732945531 / 서버 1659967843 = 맵 258 의 T1-1 값). field2 UNKNOWN, 둘 다 같은 클라가 받아들인 값 |
| 7개 맵 진입 배치 전체 (NPC+포탈 생성) | 캡처 재생과 바이트 동일 |

### 5.4 서버 적용

- `--appear-gen` 기본값 `npc,portal`. 캡처 맵의 포탈 Appear 도 world 직렬화 (로그 `world(portal i -> nG:M, K map file)`).
- PuEnterPortal: world 포탈 → targetMapId → `build_move_zone` (도착 = 캡처 도착값, 없으면 되돌아오는 포탈 규칙). 로그에 캡처와 같은지 (`= capture`) 표시.
  field2 = 그 목적지 맵으로 들어간 첫 캡처 포탈 이동의 값, 없으면 템플릿 값 (UNKNOWN 유지).
  목적지가 인스턴스 던전 (`iN`) 등 필드 맵이 아니면 응답 안 함 (기존과 같음).
- 캡처 없는 맵 (`--uncaptured-maps`): NPC + 포탈 Appear. 캡처 없는 맵 사이 포탈 이동 가능 (예: 513 → 518).
  리액터/몬스터 Appear 는 아직 없음.

### 5.5 실제 클라이언트 테스트 — 사용자 실행 필요

```
RunEverPlanetServer.bat --uncaptured-maps --start-map 513
```
1. 513: 포탈 5개 표시 (n2:6 518, n8:1 2049, n2:17 529, n2:31 543 (모델 경로 있음), n2:3 515), 위치.
2. n2:6 포탈로 이동 → 518 Brothers Farm (캡처 없음: NPC 4, 포탈 3; 몬스터/리액터는 아직 없음) 도착 위치·표시.
3. 518 의 n2:1 포탈로 513 복귀.
4. 옵션 없이 캡처 맵 257↔258↔259↔260↔261↔262↔263 포탈 표시·이동이 기존과 같은지.

### 5.6 Portal 실제 클라이언트 테스트 — 완료 (사용자, 2026-10-02)
513 포탈 5개·n2:31 (543) 모델 포탈 표시, 513→518 이동, 518 NPC 4 + 포탈 3 표시, 518→513 복귀, 기존 257~263 포탈 표시·이동 정상, 특이사항 없음
→ Portal Appear 일반화 실제 한국 클라 CONFIRMED.

## 7. Reactor Appear 일반화 (완료, 실제 클라 확인; 채집 보상 보류)

`ReactorState.appear()` → `pd_reactor_appear(...)`. 데이터 = K 맵 파일 MoReactor + K ReactorTable b3.

### 7.1 구조 (70 B, T1 원본 리더 디코딩 + 캡처 고유 리액터 144개)

| 오프셋 | 필드 | 규칙 / 출처 | 상태 |
|---|---|---|---|
| +4 | inst | 0x70000000 \| map<<12 \| (NPC + 몬스터 슬롯 + 포탈 수 + 리액터 index) | CONFIRMED 144/144 |
| +8 | reactorId | 맵 파일 reactorId | CONFIRMED 144/144 |
| +12 | u32 순번 | ReactorTable b3 = 1 인 리액터의 맵 내 1부터 순번 (슬롯 순서), 아니면 0 | 값 일치 144/144 (0 이 아닌 5건: 261 거석 5010004/5/6 = 1/2/3, 260 5010011 = 1, 263 5010002 = 1). 규칙 LIKELY (b3 리액터가 한 맵에 여러 개인 표본은 261 하나), 의미 UNKNOWN |
| +16 | i32 −1 | | 144/144, 의미 UNKNOWN |
| +20 | f32 x, y, z | 맵 파일 pos. `heightOffset` / `isAbsHeight` 는 z 에 **반영하지 않음** | CONFIRMED 144/144 (heightOffset 있는 캡처 리액터 포함) |
| +32 | f32×4 회전 | 맵 파일 `orient` (없으면 1,0,0,0) — x/y 성분이 있는 회전 (260 바위) 포함 | CONFIRMED 144/144 |
| +48 | f32 scale | 맵 파일 `scale` (없으면 1.0) | CONFIRMED 144/144 |
| +52 | u32 | 0 | 144/144, 의미 UNKNOWN |
| +56 | u32 시계 | **서버 ms 시계의 전송 시각** — 같은 서버가 보내는 PrSyncTick u64 의 상위 dword 와 같은 시계 | 관계 CONFIRMED (T1 4/4 세션, 차이 ≤ 51 ms, 리액터 247개). 같은 맵 재진입 간격 2407 ms = 값 차이 2407. 클라가 이 값을 어디에 쓰는지는 UNKNOWN |
| +60 | wstr, u32 cnt, u8, u8 | "", 0, 0, 0 | 144/144, 의미 UNKNOWN |

이전에 "unix 시각처럼 보임 / 리액터 스폰 시각" 으로 보였던 값은 스폰 시각이 아니라 **전송 시각**이다 (재진입마다 증가, 같은 패킷 묶음 안에서 수 ms 차이).
이 서버의 PrSyncTick = unix ms (u64) → 상위 dword (현재 ≈ 416) 를 리액터 시계로 보냄 (관계 유지). 이전에는 캡처값 (≈1.7e9) 을 그대로 보냈었음.

맵 파일 속성 중 캡처 리액터에 없던 것: `tag` 347, `firstTimeoutBonus` 347 (패킷 영향 UNKNOWN, 로그 `unobserved attrs`).
리액터 상태 (Birth/Worked/Open/Death …) 를 Appear 로 보내는 필드는 확인되지 않음 — 캡처 144/144 모두 같은 상수 꼬리. 상태값은 추정하지 않음.

### 7.2 비교 결과

| 항목 | 결과 |
|---|---|
| PdReactorAppear 164 패킷 (고유 144) | 시계를 입력으로 주면 **164/164 바이트 동일** |
| 시계 관계 | 4/4 세션 ≤ 51 ms |
| 7개 맵 진입 배치 (NPC+포탈+리액터 생성) | 리액터 시계 4 B 를 제외하고 캡처 재생과 바이트 동일 |

### 7.3 서버 적용

- `--appear-gen` 기본값 `npc,portal,reactor`. 리액터 Appear 는 진입 시 world 직렬화 (시계 = 전송 시각).
- 트리거 대상 (`zone_reactors`) 도 world 상태 → 캡처 없는 맵 리액터도 PqReactorTrigger 대상. 리스폰 PdReactorAppear 도 world 직렬화 (시계 = 리스폰 시각).
- 트리거 동작 (PiQuestFilter/PiItemGive/사망·리스폰) 은 기존 코드 그대로. `PiGatherResource` (채집) 는 아직 미구현 → 사라지고 리스폰되지만 아이템은 없음 (기존과 같음).

### 7.4 실제 클라이언트 테스트 — 사용자 실행 필요

```
RunEverPlanetServer.bat --uncaptured-maps --start-map 513
```
1. 513: 리액터 21개 (15000042 ×16 이벤트 생성 위치, 5020072 라파엘의 실험대 = 순번 1 등) — 표시 여부·위치.
2. 518 Brothers Farm (n2:6 포탈): 리액터 81개 (포도 5020076, 흙더미 5020077, 수선화 12320005, 광맥 …) 표시·위치·크기·방향.
   수선화/광맥 상호작용 → 사라졌다가 120 / 180 s 뒤 다시 나타나는지 (아이템은 미구현이 정상).
3. 옵션 없이 캡처 맵: 258 약수(5010020) 사용, 261 고사리·토토 둥지 (퀘스트 중일 때), 261 거석 3개 표시, 263 토토 울타리 문 — 기존과 같은지.

### 7.5 Reactor 실제 클라이언트 테스트 — 완료 (사용자, 2026-10-02)
리액터 표시 정상으로 판단. 수선화/광맥 채집은 전문기술이 필요해 미검증 → `PiGatherResource` (채집 보상) 는 전문기술 캐릭터/캡처 확보 후 별도 작업.
현재 구현 (Appear, 트리거 대상, 사라짐, 리스폰) 은 유지.

## 8. 발견 사항 — 로돈 (n8:1 = 2049 Hermenia Duty-Free Port) NPC 겹침 / 포탈

사용자 실제 클라 테스트 (logs/ep-20261002-174339.log) 에서 발견. K 맵 파일 `Map/Rhodon/T1.bml.xml` 직접 확인.

### 8.1 NPC 겹침 — 원인: 맵 파일 데이터 (좌표 파싱·인스턴스 순번·중복 생성 아님)
- 맵 파일 MoNpc 48개를 그대로 보냄 (중복 생성 없음, inst 순번 = 파일 순서, 좌표 파싱 정상).
- 같은 캐릭터의 **여러 버전이 거의 같은 좌표에** 배치되어 있음 (NpcTable b0 이름 동일, b5 기반 NPC 동일, 판매 목록 b9 / 서비스 b8 다름):
  폴로 4081059 / 4081011 / 4081071 (0.4 이내), 보스지므 4080032 / 4080035 (0.02), 마호 4081072 / 4081092 (1.0).
- 452개 맵 전체에서 이런 같은 이름 쌍 (< 1.0) 은 **2049 에만** 있음. 캡처 맵에는 없음.
- 실서버가 어느 버전을 띄우는지 (이벤트/기간/조건) 는 캡처 없음 → **UNKNOWN**.
- 조치 (SUSPECTED 규칙, 되돌리기 쉬움): 같은 이름 + 1.5 이내 NPC 묶음은 맵 파일 순서 첫 번째만 Appear (2049: 48 → 44).
  숨긴 NPC 도 World 상태에는 남음 (대화·테이블 조회). 캡처 맵 7개 영향 0 (selftest part15).

### 8.2 포탈 — 원인: hub 포탈 (portalType) 의 목적지·도착 규칙 부재 (인스턴스 순번·좌표·회전 문제 아님)
- 2049 포탈 13개 inst 는 0x70801030~ (NPC 48 + 몬스터 0 뒤) 로 일관. 위치·회전은 맵 파일 값.
- 사용자 로그: 2049 중앙의 **보이지 않는 `hubLoad` 포탈** (0x70801039, (155.7, 179.7)) 을 밟아 targetMapId 그대로 769 n3:1 (Longdark) 로 이동됨.
- 맵 파일 구조: 각 행성 마을의 숨김 `hubSave` 포탈 12개 (513, 514, 769, 783, 1025, 1035, 1298, 1299, 1554, 1555, 1796, 65309) 는 모두 n8:1 로 가고,
  로돈의 `hubLoad` 하나만 targetMapId = n3:1. 마을 ↔ hub 사이에는 되돌아오는 포탈이 없어 기존 도착 규칙이 적용되지 않음 (513→2049 가 "첫 포탈 규칙" 으로 맵 입구에 도착).
- 해석 (LIKELY, 속성 이름과 배치에서): hubSave = 떠난 마을 저장 후 hub 로, hubLoad = 저장된 마을로 복귀 (targetMapId 는 기본값).
- 조치: hubSave 진입 시 출발 맵을 캐릭터 상태 `hub_origin` 에 저장 (세이브 파일에 포함), hubLoad 는 저장된 맵으로 (없으면 targetMapId),
  도착 = 반대편 hub 포탈 옆 (캡처 도착 규칙 near()). 실서버 동작 (UI 선택 여부 등) 은 **UNKNOWN**.
- 그 밖에 2049 에는 숨김 던전 포탈 3개가 거의 같은 위치 (127.1, 44.9) 에 겹쳐 있음 (i57/i65/i68), `e2` (enterGeneralScriptId) 포탈 — 필드 맵이 아니어서 응답 안 함 (기존과 같음).
- 미확인: MoBreakable 79개가 인스턴스 슬롯을 차지하는지 (포탈·리액터 앞이면 실서버 번호와 달라짐). 우리 서버 안에서는 일관됨 → UNKNOWN.

### 8.3 '쉬어가는 해안' (n2:3 = 515 Vacation Beach) 몬스터 0
- 맵 파일에 MoMonster 63개 (스폰 정보 있음, 레벨 10~12), 캡처 없음 → 안전 맵 아님.
- 원인: 그 시점 서버가 캡처 없는 맵의 Monster Appear 를 아직 만들지 않았음 (NPC/포탈/리액터만). 9장에서 생성 → 515 = 몬스터 약 100마리 (롤).
- 몬스터가 원래 없는 맵 (예: 513 Skylight Harbor, MoMonster 0) 은 몬스터 0 인 정상 World 상태로 처리 (selftest part15).

## 9. Monster Appear 일반화 (구현 완료, 실제 클라 테스트 대기)

### 9.1 구조 (원본 리더 + 캡처 667개)

| 오프셋 | 필드 | 규칙 / 출처 | 상태 |
|---|---|---|---|
| +4 | inst | 0x70000000 \| map<<12 \| (NPC 수 + 몬스터 슬롯) | 단일 스폰 맵 CONFIRMED (5 맵), 다중 스폰 맵 = 포인트 순서·포인트 내 연속 LIKELY |
| +8 | monsterId | 스폰 포인트 후보 중 pb 롤 | 532/532 포인트 후보 목록 안 (CONFIRMED) |
| +12 | u8 등급 | 0 일반 (666), 2 한 번 (3010007 L9 HP 258 = 129 × hpModRate_Veteran 2) | veteran LIKELY 1/1, chief 등 UNKNOWN → 생성은 0 만 |
| +13 | b15 mask | 070000…04… | 667/667 상수 |
| +28 | u8 0, u8 1, u8 f6 | f6 = 2 (661), 1 (레벨 57~59 3010004/5 6건) | f6 의미 UNKNOWN (리더는 레벨 폭과 무관) |
| +31 | u8 레벨 | 포인트 후보 minLevel~maxLevel 균등 롤 (없으면 MonsterTable b27, 없으면 1) | 범위 532/532. **u8** = 원본 리더 CONFIRMED (vint 57 은 읽기 실패) |
| +32 | vint HP | 현재 HP. 최대 = CombatStatPresetDb DefaultPreset[레벨].maxHp × 프리셋 hpMultiplier (MonsterTable b7) × GameConstDb hpModRate_등급 | **664/667 정확히 최대, 3 = 피해 입은 현재 HP** (CONFIRMED) |
| 다음 | u8 0, u32 0, u16 x, y | 위치 (월드 × 4) | 값 CONFIRMED |
| | u32 2 | 상태 2 (정상), 6 = 73 B 형태 (회색, 4건) | 구조 CONFIRMED, 의미 LIKELY |
| | u32 0 ×3, (x,y)×2, u32 0, u8 3, (x,y), u32 0 ×2, (x,y)×2 | 위치 반복 + NPC 경로 상태와 같은 꼬리 (시작 = 끝 = 서 있음) | 구조 CONFIRMED |
| 끝 | u8 | 0 (666), 1 (1건) | UNKNOWN |

- 초기 스폰 위치: 캡처 위치는 포인트에서 최대 70 (중앙값 26) 떨어져 있으나 배회 후 위치가 섞여 있어 실제 초기 반경 UNKNOWN (GameConstDb 에 일반 반경 상수 없음, veteran 100 / miniboss 50 만 있음) → **스폰 포인트 위치에 생성**.
- 스폰 수: spawnNumberNPb 확률 롤 (기본 난이도 값; _Dif2/_Dif3 무시). veteran/chief 롤 (spawnVeteranPb/spawnChiefPb) 은 안 함 (등급 인코딩 UNKNOWN).

### 9.2 비교 (캡처의 롤 = 몬스터·레벨·위치·등급을 입력으로, 나머지 생성)

스냅샷 appear 366개: **355 바이트 동일**, 피해 HP 1, 73 B 형태 3 (생성 안 함 → 정상 몬스터로 대체), 마지막 u8 = 1 1, f6 = 1 6. 설명 안 되는 차이 0.

### 9.3 World State / 서버 적용

- `MonsterState` (inst, monsterId, 레벨, 등급, 최대 HP, 위치, 스폰 포인트 home, idleMoveType, regenTime) — 맵 생성 시 1회 롤, 서버 실행 중 유지 (World seed 로 재현 가능).
  캡처 맵 = 캡처의 롤 사용 (73 B 회색 인스턴스도 정상 몬스터로 생성 — 이전에는 빼던 것), 캡처 없는 맵 = 맵 파일 포인트에서 롤.
- `--appear-gen` 기본값 `npc,portal,reactor,monster`. 진입 Appear·전투 대상 (`zone_monsters`: 최대 HP = 공식, 리젠 = 포인트 regenTime, home = 포인트)·리스폰 (스폰 위치, 최대 HP) 이 World 상태.
  261/262 처럼 이전에 인스턴스 규칙이 없어 리스폰되지 않던 몬스터도 가장 가까운 포인트의 regenTime 으로 리스폰.
- 기존 AI (배회·추격) / 사망·드랍·EXP 코드는 그대로 연결. 캡처 없는 몬스터의 EXP 는 기존 추정값 (HP 기반, UNKNOWN) 그대로.
- 맵 파일 몬스터가 매우 많은 맵 (예: 2051 로도 데스파라 롤 ≈ 560) 은 몬스터당 AI 스레드 1개 — 동작은 하지만 부하 관찰 필요.
- 버그 수정: `profile_t1.appear_level_pos` 가 레벨을 vint 로 읽던 것 → u8 (레벨 32 이상에서만 영향).

## 10. 실제 클라이언트 테스트 절차 (Monster + 로돈 수정)

| 목적 | 명령 | 확인 |
|---|---|---|
| 몬스터 있는 캡처 없는 맵 | `RunEverPlanetServer.bat --uncaptured-maps --start-map 515` | 515 쉬어가는 해안: 몬스터 약 100마리 표시·위치·레벨·타겟·공격·사망·리스폰 (포인트 regenTime, 예 30 s)·배회 |
| 몬스터 없는 맵 | `RunEverPlanetServer.bat --uncaptured-maps --start-map 513` | 513: 몬스터 0, 진입·NPC·포탈·리액터 정상, 오류 로그 없음 |
| 로돈 NPC / hub | 위 513 에서 숨김 hubSave 포탈 (142.9, 89.4) | 2049 hub 포탈 옆 도착, 겹친 NPC 없음 (폴로·보스지므·마호 각 1명), 중앙 hubLoad 포탈 → 513 복귀 |
| 캡처 맵 회귀 | 옵션 없이 | 257~263 몬스터 표시·전투·리스폰 기존과 같은지, 257/258 의 예전 회색 몬스터가 정상으로 보이는지 |

캐릭터 레벨이 낮아도 몬스터 공격은 아직 미구현이라 피해를 받지 않음 (기존과 같음).

## 11. 남은 UNKNOWN

- PdChaMoveZone field2 (+24) 의미, 진입 꼬리 01..01 (T1-2 1건).
- 경로 NPC state 3 꼬리 (경로 데이터·타이밍) — MoPath 데이터와 비교 필요.
- 263 0x70107045 (4010051) 스폰 출처.
- 캡처 없는 맵의 실제 서버 진입 위치 (현재 = 첫 포탈 규칙, 추정).
- 포탈: orient/targetMapObjectId/portalType/enterGeneralScriptId/checkChaLevelLimit 의 영향, 상수 필드 4개 의미, 다중 스폰 맵의 실제 몬스터 수 롤.
- targetMapObjectId 가 있는 포탈의 도착 위치 (현재는 되돌아오는 포탈 규칙).
- 리액터: 순번 필드의 의미 (b3 규칙 LIKELY), 시계 값의 클라 사용처, 상수 꼬리, tag / firstTimeoutBonus, 리액터 상태 표현, PiGatherResource 보상 (전문기술 캡처 필요).
- 로돈: 겹친 NPC 버전 중 실서버가 띄우는 것, hub 포탈 실제 동작, MoBreakable 의 슬롯 점유 여부.
- 몬스터: 등급 바이트 (veteran 외), f6, 마지막 u8, 초기 스폰 반경, 다중 스폰 맵의 슬롯 순서 (LIKELY), veteran/chief 롤, 캡처 없는 몬스터의 EXP.
