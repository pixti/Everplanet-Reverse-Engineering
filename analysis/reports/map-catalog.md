# Map Catalog — Data Catalog 8단계 (2026-09-30)

생성: `python tools/map_catalog.py` (다른 카탈로그와 cross_catalog.py 뒤). 원본 Data/·캡처·서버·fixture·기존 카탈로그 무변경.

## 0. 출처와 행 정의
| 출처 | 내용 | 상태 표기 |
|---|---|---|
| T1 MapDb (`extracted/T1/GameDb/@th/MapDb.bml.xml`) | **카탈로그 행 = T1 MapDb 의 `<Map>` 항목 452개** | STATIC |
| T2 MapDb | T1 과 sha256 동일 (3d2eaece…) → 같은 452개 | STATIC |
| K MapDb (@kr, cp949) | 455개 — K 에만 있는 3개 (`i78:L1V1`–`L3V1`) 는 카탈로그 행 아님 | 참고 |
| K 맵 파일 (`extracted/official/Map/**.bml.xml`) | 맵 오브젝트 (NPC·몬스터 스폰·포털·리액터 등). **T1/T2 맵 파일은 추출돼 있지 않음** | K_STATIC |
| T1/T2 캡처 | 방문·등장·포털 이동 | CAPTURE_CONFIRMED (세트별) |
행 키: `그룹id:맵id` (예 `n1:2`) 또는 인스턴스 그룹 `i7:L2V1` (layer/variant). 숫자 맵 id (`그룹번호×256+id`) 는 `n` 그룹에만 부여 — 캡처된 257–263 에서 CONFIRMED, 나머지 `n` 맵 LIKELY, `i`/`e`/`h` 그룹은 숫자 id UNKNOWN.
참고: 요청서 예시의 "259 → 263" 은 캡처된 이동이 아니며 정적 포털도 없음. 259 의 정적 포털은 → 258, → 260 두 개뿐이고, 실제 이동 경로는 259 → 260 → 261 → 262 → 263.

## 1. 결과물
`analysis/catalog/`: `map-catalog.json` (행별 원본 속성·출처·오브젝트·캡처·규칙 검사·정적 간접 연결), `map-catalog.csv`, `map-field-definitions.json`, `map-npc-links.json`, `map-monster-links.json`, `map-portal-links.json` (정적 포털·포털 그래프·캡처 이동 대조), `map-reactor-links.json`, `map-capture-links.json`, `map-catalog-verify.json`.

## 2. 행 수·오브젝트 통계
| 항목 | 수 |
|---|---|
| 카탈로그 행 (T1 MapDb) | **452** (n 207 · i 228 · e 16 · h 1) |
| K 맵 파일이 있는 행 / 서로 다른 맵 파일 | 440 / 356 (없는 12행 = `n255:*` 테스트 맵) |
| 오브젝트가 하나도 없는 행 (파일은 있음) | 61 (행에는 포함) |
| NPC 배치 (MoNpc) | 843 (n 그룹·T1 NPC 기준 737) |
| 몬스터 스폰 지점 (MoMonster) / 후보 항목 (MonsterSpawn) | 10,679 / 16,630 (n 그룹·T1 몬스터 기준 11,762) |
| 포털 (MoPortal) | 682 (목적지 n 481 · i 200 · e 1) |
| 리액터 (MoReactor) | 14,189 |
| 파괴물 (MoBreakable) | 1,519 |
| 기타 (Region 4,017 · Sound 3,426 · Path 1,202 · Dummy 752 · Trampoline 171 · Prop 262,216) | 개수만 기록 |
| 오브젝트가 있는 행 | NPC 241 · 몬스터 241 · 포털 366 · 리액터 328 |
(행별 수는 같은 맵 파일을 쓰는 variant 행마다 각각 센 값.)

## 3. 캡처된 맵 (T1 257–263, T2 261–263)
| 맵 | 이름 (MapDb) | NPC | 몬스터 지점 | 포털 → 목적지 | 리액터 | 방문 T1/T2 | T1 instance 규칙 (NPC / 몬스터 / 포털 / 리액터) |
|---|---|---|---|---|---|---|---|
| 257 n1:1 | Bonerium Observatory | 3 | 27 | n1:2 | 1 | 4 / 0 | 3/3 · 27/27 · 1/1 · 1/1 |
| 258 n1:2 | Modest Labour camp | 3 | 29 | n1:1, n1:3 | 4 | 7 / 0 | 3/3 · 29/29 · 2/2 · 4/4 |
| 259 n1:3 | Working Camp | 12 | 0 | n1:2, n1:4 | 1 | 4 / 0 | 12/12 · – · 2/2 · 1/1 |
| 260 n1:4 | Evergreen River | 5 | 47 | n1:5, n1:3 | 5 | 4 / 0 | 5/5 · 47/47 · 2/2 · 5/5 |
| 261 n1:5 | Murain Wetlands | 4 | 30 | n1:6, n1:4 | 58 | 2 / 3 | 4/4 · **UNKNOWN (1:N)** · 2/2* · 58/58* |
| 262 n1:6 | Mangrove Forest | 4 | 44 | n1:7, n1:5 | 35 | 1 / 2 | 4/4 · **UNKNOWN (1:N)** · 2/2* · 35/35* |
| 263 n1:7 | Evergreen Pier | 19 | 6 | i1, n1:6, i2 | 40 | 1 / 1 | **19/20** · 6/6 · 3/3 · 40/40 |
포털·리액터 검사는 instance + 좌표 (리액터는 + reactorId) 일치. \* 261·262 는 몬스터 슬롯 수를 모르므로 포털 시작 번호를 캡처에서 가져와 순서만 대조 (LIKELY). 263 NPC 20번째 = 0x70107045 (K 파일에 없음, ANOMALY 유지). 캡처 포털 좌표 = K 맵 파일 좌표 (float, ×4 아님), NPC 좌표만 ×4.

## 4. 포털 그래프
정적 n→n 간선 357 · 그중 **CAPTURE_CONFIRMED 9** (한 방향씩 따로):
257→258 (T1 4) · 258→257 (T1 2) · 258→259 (T1 3) · 259→258 (T1 1) · 259→260 (T1 2) · 260→261 (T1 2) · 261→260 (T1 1) · 261→262 (T1 1, T2 1) · 262→263 (T1 1, T2 1). 나머지 348 간선 = STATIC (NOT_OBSERVED).
**캡처된 포털 이동 19건 전부 (T1 17 · T2 2) 가 정적 포털의 targetMapId 와 일치** — 포털 등장 패킷 좌표로 정적 포털을 찾아 대조 (T2 instance 0x6000000x 도 같은 방법).
T2 포털 instance (0x600000xx) 는 T1 규칙과 다른 구조 — 통합 안 함.

## 5. NPC / Monster / Quest 연결
- Map → NPC: 존재하지 않는 NPC 1건 (n8:1 의 4081190 — K 에만 있는 NPC, SOURCE_MISMATCH). NPC 좌표 ×4 규칙과 instance 규칙은 NPC Catalog 의 50/50 그대로 (맵별 위 표).
- Map → Monster: 스폰 후보 16,630 중 T1 MonsterTable 에 없는 몬스터 0. 확률값 (`spawnNumber*Pb`, `pb`, `spawnVeteranPb`) 은 원본 문자열 그대로 (1048576 = 100 % 는 LIKELY 유지).
- Map → Quest: **QuestTable 에 맵 필드는 없음** (Quest Catalog 기준) → 직접 관계 만들지 않음. 정적 간접 관계 Map → NPC → Quest 만 기록 (시작 퀘스트가 있는 맵 186). 플레이 가능한 경로로 확정하지 않음.
- Map → Monster → Skill → Buff / Drop → Item: 행별 `map_monster_chain_static` 에 수만 기록 (예 260: 스킬 5, SrBuff 1, 일반 드롭 아이템 5).
- Map → Reactor: 리액터 14,189 중 T1 ReactorTable 에 없는 id 0. 캡처 리액터 (257 15010002 포함) 는 instance·id·좌표 모두 일치 (T1 맵 7개 합계 144/144).

## 6. 검증
| 항목 | 결과 |
|---|---|
| Map 키 중복 / 숫자 맵 id 중복 | 0 / 0 |
| NPC 참조 (T1 NpcTable) | 1 누락 (4081190, K 전용) |
| Monster 참조 (T1 MonsterTable) | 0 누락 |
| 포털 목적지 존재 (MapDb) | 1 누락 (n8:1 → i78, K 에만 있는 그룹) |
| 리액터 참조 (T1 ReactorTable) | 0 누락 |
| static / capture 분리 | K_STATIC 오브젝트와 캡처 관측을 다른 필드에 보관, 캡처 방문 없는 445행 = NOT_OBSERVED |
| T1/T2 분리 | 방문·등장·이동 모두 세트 표시, T2 instance 규칙 미적용 |
| NPC Catalog 재현 | K 배치 737 = 737, 캡처 맵 ⊂ K: T1 50/51 · T2 27/28 (같은 예외 1건) |
| Monster Catalog 재현 | K 스폰 항목 11,762 = 11,762, 캡처 맵 ⊂ K: T1 15/15 · T2 9/9, instance 규칙 109/109 (257·258·260·263), 261·262 UNKNOWN |
| Cross-Catalog 재현 | 위 수치 모두 동일 — 달라진 수치 없음 (NPC 예외 1건의 라벨만 "no_K_placement" → "맵 불일치" 로 표현이 다름, 같은 NPC) |

## 7. 상태 요약
- **CONFIRMED**: n 그룹 숫자 맵 id (257–263 캡처), MapDb path → K 맵 파일 (캡처된 오브젝트와 일치), MoPortal targetMapId (캡처 이동 19/19), 포털·리액터 instance·좌표 (단일 스폰 맵), NPC/몬스터 규칙 (기존).
- **LIKELY**: 나머지 n 맵의 숫자 id, 261·262 포털·리액터 번호 (캡처 시작점 기준), 확률 스케일, 맵 이름.
- **UNKNOWN**: i/e/h 그룹의 숫자 id·zoneKey, 261·262 몬스터 instance 배정, outNiIdx·targetMapObjectId·portalType 등 포털 속성, baseNiIdx, 리액터 orient/scale/tag 의미.
- **ANOMALY**: NPC 0x70107045 (263, K 파일에 없음).
- **SOURCE_MISMATCH**: n8:1 의 K 전용 NPC 4081190·포털 목적지 i78 (K 맵 파일이 T1 에 없는 데이터를 가리킴).
- **NOT_OBSERVED**: 445 행, 포털 간선 348, 캡처 맵 밖의 모든 오브젝트.

## 8. 생성·수정 파일
- 신규: `tools/map_catalog.py`, `analysis/catalog/map-catalog.json`, `map-catalog.csv`, `map-field-definitions.json`, `map-npc-links.json`, `map-monster-links.json`, `map-portal-links.json`, `map-reactor-links.json`, `map-capture-links.json`, `map-catalog-verify.json`, `analysis/reports/map-catalog.md`.
- 수정: `WORK.md` (기록만). 기존 카탈로그·도구 수정 없음.
