# Drop Table 조사 — World Drop 구조와 MonsterTable b31 비교 (2026-09-30, 정적)

도구: `python tools/drop_table_analysis.py` → `analysis/catalog/drop-table-analysis.json`. Catalog 재생성·수정 없음.
출처 분리: **T1** = `extracted/T1/GameDb/@th` (현재 T1 Data 의 해당 파일과 동일 — 패치로 바뀐 건 BuffTable 뿐), **T2** = `extracted/T2/GameDb/@th`, **K** = `extracted/official/GameDb/@kr` (참고용, 합치지 않음).
표기: CONFIRMED / STATIC_CONFIRMED / CAPTURE_CONFIRMED / COMMUNITY_REPORT / INFERENCE / UNKNOWN / ANOMALY.

## 1. 결론 요약
| 질문 | 답 | 상태 |
|---|---|---|
| 별도 drop table 존재? | **있음** — World Drop 계층 (아이템 개수 확률 + 등급/분류 확률 + 레벨 편차) | STATIC_CONFIRMED |
| 어느 CHI? | `Data/pk_24460834.chi` (GameDb, K·T1·T2 모두 같은 이름) | STATIC_CONFIRMED |
| 내부 파일명 | `@th/GameConstDbLocal.lmb` (K `@kr/…`), 보조: `@th/ContentDb.lmb` (worldDropItemMaxLevel), `@th/GameConstDb.lmb` (monsterEv_worldDrop) | STATIC_CONFIRMED |
| 형식 | **BML (바이너리 XML, kind 3)** — DTTB 아님 | STATIC_CONFIRMED |
| GameDb 포함? | 예 | STATIC_CONFIRMED |
| runtime 등록 | 클라이언트 exe (T1·K) 에 태그 이름 `WorldDropCountProbList`, `WorldItemDropTableList`, `WorldItemDropNeGradeProb`, `WorldDropLevelRange`, `kMonsterEv_worldDrop` 존재 → 클라이언트도 이 XML 을 읽음. 등록되는 런타임 객체·서버 쪽 사용 방식은 미추적 | 태그 존재 STATIC_CONFIRMED / 런타임 객체 UNKNOWN |
| key | 개수 표: `mapGroupId` × `difficulty` × `rank` × `count` / 등급 표: `mapGroupId` (n1–n8) × `type` (rankNormal·rankVeteran·rankChief·treasureLow/Middle/HighClass·treasureHorde) | STATIC_CONFIRMED |
| Monster ID 사용? | **아니오** — 몬스터 대신 **rank** (normal/veteran/chief) 와 맵 그룹으로 결정. 몬스터 rank 는 MonsterTable 이 아니라 맵 스폰 (`spawnVeteranPb`, `spawnChiefPb`) 에서 정해짐 (K 맵 XML) | 표 구조 STATIC_CONFIRMED / 런타임 적용 INFERENCE |
| Item ID 사용? | **아니오 (표 안에는)** — 등급·분류만 고름. 후보 아이템은 **ItemTable b21 = isWorldDrop** 플래그 (§3) | STATIC_CONFIRMED |
| 확률 필드 | 있음 — `F` 실수 (`value="F0.018"`, `pb="F0.0922"`), 등급 표는 유형별 합 ≈ 1.0 | STATIC_CONFIRMED |
| 수량 필드 | 있음 — `count` 0–5 (한 번에 떨어지는 월드 드롭 아이템 수) | STATIC_CONFIRMED |
| 장비 전용? | **아니오** — weapon/armor/ornament 등급 + `itemClass` potion·food 행이 같은 표에 있음 (T1 n1 rankVeteran 94 %, rankChief 83 % 가 비장비) | STATIC_CONFIRMED |
| 일반 item drop 과 같은 시스템? | **다른 시스템** (분류 C) | STATIC_CONFIRMED (데이터 분리) / 서버 동작 INFERENCE |
| b31 과 중복? | **중복 0** — b31 일반 드롭 아이템 395 종과 isWorldDrop 1,120 종의 교집합 0, 퀘스트 드롭과도 0 | STATIC_CONFIRMED |
| b31 을 보완하는 별도 layer? | 예 — GameConstDb `monsterEv_money 0.4 / monsterEv_worldDrop 0.3 / monsterEv_monsterDrop 0.3` 이 세 층 (돈 / 월드 드롭 / 몬스터 드롭) 을 나란히 둠 | 이름·값 STATIC_CONFIRMED, "층" 해석 INFERENCE |

## 2. World Drop 데이터 (T1, T2 동일 / K 다름)
- **개수 확률** `WorldDropCountProbList` — mapGroupId **n0 하나** (주석: "월드 전체 공통, n0 필수"), difficulty 0–4 × rank normal/veteran/chief × count 0–5. 주석상 difficulty 는 "필드 및 던전 난이도" (0 = 필드 INFERENCE).

| difficulty 0 | T1 = T2 | K |
|---|---|---|
| normal | 0개 98.2 % / **1개 1.8 %** | 0개 96.4 % / **1개 3.6 %** |
| veteran | 0개 50 % / 1개 50 % | **2개 100 %** |
| chief | 1개 80 % / 2개 20 % | **2개 60 % / 3개 40 %** |
T1↔K 차이 15 행 (난이도 0–4 전체), 등급 표 차이 42 블록. → K 값은 참고만, T1 기준값은 T1 데이터.
- **등급/분류 확률** `WorldItemDropTableList` — n1–n8 (주석 n1 = 에버그린, n2 = 이타카 …), 유형별 행 합 ≈ 1.0 (예 T1 n1 rankNormal: weapon common 0.0922 … armor common 0.4609 … ornament rare 0.0089). treasureHorde = armor epic 1.0.
- **비장비 등급** `WorldItemDropNeGradeProb`: T1 common 0.9 / uncommon 0.07 / rare 0.02 / epic 0.01, K 0.95 / 0.035 / 0.01 / 0.005.
- **레벨 편차** `WorldDropLevelRange`: weapon "5 5", armor/ornament/potion/food "3 3" (의미 = 몬스터 레벨 ± 범위 INFERENCE). ContentDb `worldDropItemMaxLevel`: T1 79 (aa/kr/th/jp), K 82 (aa/kr/th) / 79 (jp).
- **ANOMALY**: T1 GameConstDbLocal 에 `<WorldItemDropTable mapGroupId="n7"/>` (빈 요소) 가 전체 n7 요소 바로 앞에 한 번 더 있음 (K 는 1 개). 어느 쪽이 적용되는지 UNKNOWN.

## 3. ItemTable b21 = isWorldDrop (새로 확인)
- exe 안 ItemTable 필드 이름 목록 (`… isShownAsQuestItem, isWithdrawableQuestItem, isInalienable, isReusable, isOverlayEquip, isNoRndStat, isWorldDrop, isForceIssuedSn, isCashItem, isOverlayDecomposable, isNotExtenderble, isActiveInQuickSlot, isPoloItem …`) 13 개 = 불리언 필드 b15–b27 13 개.
- **검증 (STATIC_CONFIRMED)**: 원본 DTTB 레코드 리더 (에뮬레이션) 가 b15…b27 을 레코드 **+0x40…+0x4c** 에 1 바이트씩 기록하고, 같은 exe 의 XML 로더 (0x997ac0…0x9984e3) 가 isShownAsQuestItem…isPoloItem 을 **같은 +0x40…+0x4c** 에 기록. b21 ↔ +0x46 ↔ `isWorldDrop`.
- b21 = 1 아이템: T1 1,120 (= T2), K 1,123 (T1 ⊂ K, K 전용 3). 구성 (T1): 201 장비 1,072 (upper/lower/foot/cap/glove 각 ~168, 무기 계열, ring/necklace) + 203 **food 30 · potion 18**. 등급 b46: 없음 (common 추정) 787 · 3 (rare) 332 · 5 (artifact) 1.
- → 등급 표의 weaponGrade/armorGrade/ornamentGrade/itemClass potion·food 와 후보 풀 구성이 맞음 (선택 규칙 자체는 서버 코드라 INFERENCE).
- 부수 확인 (같은 정렬): b15 isShownAsQuestItem (기존 LIKELY "퀘스트 아이템" 과 일치), b19 isOverlayEquip (251 치장 3,866), b23 isCashItem (251·253). **Catalog 의 b16–b27 은 아직 UNKNOWN 으로 남아 있음 → 다음 Catalog 갱신 때 반영 필요** (이번엔 재생성 안 함).

## 4. 그 밖의 드롭 계층 (b31 과 별개)
| 계층 | 위치 | 규모 (T1) | 비고 |
|---|---|---|---|
| 행성 드롭 `StarItemDropTableList` | GameConstDb_StarDrop.lmb | 8 표 / 36 항목 / 1,142 아이템 id | 레벨 구간 + minLevelPb/maxLevelPb, 일부 `countryCode="kr"` 한정 |
| 던전 `DungeonItemDrop` / `DungeonRewardItem` / `DungeonWorldDrop` | DunNormalTable.lmb 등 | 884 / 3,142 / 107 (treasureHighClass 106) | 던전 보상은 itemId + pb, DungeonWorldDrop 은 위 월드 드롭 유형을 참조 |
| `PiItemWorldDrop` 객체 | BreakableTable 23, ReactorTable 20 | 원값 `["",0,0,a,b,1,c,d]` | 부서지는 물체·리액터의 월드 드롭. 필드 의미 UNKNOWN (MonsterTable 에는 0 개) |
| `PiItemDrop` 객체 | MonsterTable 49, ReactorTable 203, Breakable 26, Skill 23 | | 기존 PI_DROP (LIKELY) |

## 5. MonsterTable b31 과의 비교 (분류 A–E)
- b31 일반 드롭: 2,036 항목 / 395 아이템 / 1,106 몬스터 (기존 값 그대로). 아이템 그룹: 202 재료 237 · 204 55 · 206 53 · 302 31 … **장비 201 은 1 개** (201150603, 몬스터 3070011, rate 104).
- World Drop 후보 (isWorldDrop) 와 교집합 **0**, 퀘스트 드롭과도 0.
- 판정: **C. 서로 다른 drop system** (b31 = 몬스터별 고정 목록 / World Drop = rank·맵 그룹·레벨 기반 장비 중심 풀), 부분적으로 **D** (장비 중심이지만 potion/food 포함). b31 해석은 폐기하지 않음 — 변경 없음.

## 6. 확률 단위 (b31 probability UNKNOWN 에 대한 새 단서)
| 근거 | 결과 | 상태 |
|---|---|---|
| b31 일반 드롭 rate | 최대 1,048,576, 2^20 초과 0 / 2,036. 상위 값 209715 (=0.2·2^20), 104857 (0.1), 1048576 (1.0), 419430 (0.4), 524288 (0.5), 20971 (0.02) | STATIC_CONFIRMED (값 분포) |
| b31 퀘스트 드롭 rate | 432/432 가 floor(소수 4 자리 이하 × 2^20) | STATIC_CONFIRMED |
| K 맵 스폰 `spawnNumber1–4Pb` ('P' 값) | 한 스폰 지점의 합이 2^20 ± 3 인 경우 **9,612 / 9,814** → 'P' 값 = 2^20 고정소수 확률 분포 | STATIC_CONFIRMED (K 데이터) |
| GameDb XML 확률 | 'F' 실수 (0.0–1.0), DunNormalTable 에 0.044998 · 0.009999 같은 환산 흔적 (정확한 환산식 UNKNOWN) | STATIC_CONFIRMED (값) |
| b31 몬스터별 합 | 1,106 중 57 몬스터가 합 > 1.0 (최대 2.997) → **하나의 분포가 아님** (항목별 독립 판정 가능성) | STATIC_CONFIRMED (합) / 판정 방식 UNKNOWN |
→ **척도 "rate_raw / 2^20 = 0–1 확률"** 은 정적 근거가 강해짐 (LIKELY → 강한 LIKELY). 그러나 서버가 항목마다 독립 판정하는지, `monsterEv_monsterDrop`·드롭 배율 (b31 배율 필드) 이 곱해지는지는 **UNKNOWN**. 캡처로 드롭률을 측정한 적 없음 → probability 의미는 **UNKNOWN 유지**.

## 7. COMMUNITY_REPORT 대조 (수치는 Catalog 에 넣지 않음)
| 제보 E | RAW DATA | T1 CAPTURE |
|---|---|---|
| 일반 ~3.6 % 1 개 | K 0.036 (count 1) — **일치** / T1 0.018 | 드롭률 측정 없음 (NOT_OBSERVED) |
| 베테랑 ~100 % 2 개 | K count 2 = 1.0 — **일치** / T1 0/1 개 각 50 % | NOT_OBSERVED |
| 두목 60 % 2 개 / 40 % 3 개 | K chief 0.6 / 0.4 — **일치** / T1 1 개 80 % · 2 개 20 % | NOT_OBSERVED |
→ 제보 수치는 **K (1842) GameConstDbLocal difficulty 0 과 정확히 같음** (한국 서비스 기준 제보로 보임 — INFERENCE). T1 데이터와는 다름. "장비 중 1 개" 는 부분적으로만 맞음 (베테랑·두목 표는 물약·음식 비중이 큼).
