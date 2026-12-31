# World Drop Catalog (2026-09-30)

도구: `python tools/world_drop_catalog.py` → `analysis/catalog/world-drop-catalog.json`, `world-drop-field-definitions.json`, `world-drop-item-links.json`, `world-drop-catalog.csv`, `world-drop-catalog-verify.json` (**ok = true**).
출처: **T1 Thai GameDb** (`pk_24460834.chi` → `GameDb/@th`: GameConstDbLocal / ContentDb / GameConstDb). T2 는 동일성 확인용 (T1 = T2). **K 값은 이 Catalog 에 넣지 않음** (차이는 `drop-table-analysis.md`).
확률은 **원문 문자열** (`"F0.018"`) 과 **적힌 숫자** (0.018) 만 보존 — % 변환·재척도 없음.

## 1. 시스템 정의
| 시스템 | 키 | 위치 | 상태 |
|---|---|---|---|
| **Monster Drop** (기존) | Monster ID | MonsterTable b31 (normal drop 목록 + PiItemDrop 스크립트 드롭) | 기존 해석 그대로 (변경 없음) |
| **World Drop** (신규) | rank · map group · difficulty · level | GameConstDbLocal WorldDropCountProb(List) / WorldItemDropTable(List) / WorldItemDropType / WorldItemDropNeGradeProb / WorldDropLevelRange + ContentDb worldDropItemMaxLevel + ItemTable b21 isWorldDrop | 구조 CONFIRMED (정적) |
커뮤니티의 "장비 드랍 테이블" = **장비 중심의 World Drop system** (장비 전용 아님: 후보 풀에 food 30 · potion 18, 등급 표에 itemClass potion/food 행).

## 2. 구조와 필드 상태
| 구성 | 내용 (T1) | 상태 |
|---|---|---|
| WorldDropCountProb | map group **n0 만** (주석 "월드 전체 공통, n0 필수") × difficulty 0–4 × rank normal/veteran/chief × count 0–5 → 90 행, (difficulty, rank) 15 묶음 모두 합 1.0 | 구조 CONFIRMED / n0 범위 LIKELY (주석) / difficulty 0 = 필드 LIKELY / count = 아이템 개수 LIKELY |
| WorldItemDropTable / WorldItemDropType | n1–n8 (Map Catalog 그룹 n1 Evergreen … n8 Rhodon, 참조 누락 0) × 유형 7 (rankNormal·rankVeteran·rankChief·treasureLowClass·treasureMiddleClass·treasureHighClass·treasureHorde) → 56 블록, 선택자 weaponGrade/armorGrade/ornamentGrade/itemClass + pb. 블록 합 0.9995–1.0001 | 구조 CONFIRMED / treasure* = 보물상자 LIKELY (DunNormalTable DungeonWorldDrop 이 같은 type 이름 사용) |
| WorldItemDropNeGradeProb | 비장비 등급 분포 common 0.9 / uncommon 0.07 / rare 0.02 / epic 0.01 / artifact 0 / relic 0 | 구조 CONFIRMED / 런타임 사용 UNKNOWN |
| WorldDropLevelRange | weapon "5 5", armor·ornament·potion·food "3 3" | 구조 CONFIRMED / 두 숫자 = 아래·위 편차 LIKELY / 기준 레벨 (몬스터·플레이어) UNKNOWN |
| ContentDb worldDropItemMaxLevel | aa/kr/th/jp 블록 모두 79 | 값 CONFIRMED / T1 런타임에 적용되는 countryCode 블록 UNKNOWN |
| item pool (ItemTable **b21 = isWorldDrop**) | 1,120 = 장비 1,072 (armor 855 · weapon 197 · ornament 20) + food 30 + potion 18 | 필드 이름 CONFIRMED (클라이언트 구조) / 선택 출처 = 풀 LIKELY / 선택 규칙 UNKNOWN |
| GameConstDb monsterEv_* | money 0.4 · worldDrop 0.3 · monsterDrop 0.3 | 값 CONFIRMED / 별도 층 LIKELY / **런타임 3-way roll 여부 UNKNOWN** |
| ANOMALY | T1 에 빈 `<WorldItemDropTable mapGroupId="n7"/>` 가 완전한 n7 요소 앞에 한 번 더 있음 | 적용 순서 UNKNOWN |

## 3. Monster Drop 과의 관계 (STATIC_CONFIRMED 와 UNKNOWN 분리)
- **STATIC_CONFIRMED**: World Drop 풀 ↔ b31 normal drop 아이템 교집합 **0**, ↔ Quest drop **0**, ↔ b31 PiItemDrop 0. 표·키·파일이 다름 (구조적으로 별도 layer).
- **UNKNOWN**: `monsterEv_money / worldDrop / monsterDrop` 이 실제 런타임에서 money → world drop → monster drop 의 3-way roll 인지, 독립 판정인지, 다른 계산의 가중치인지.
- **INFERENCE**: 몬스터의 rank (veteran/chief) 는 MonsterTable 이 아니라 스폰 시 결정 (K 맵 XML 의 spawnVeteranPb / spawnChiefPb). T1 맵 데이터로는 미확인.

## 4. 검증 (world-drop-catalog-verify.json)
T1 = T2 (파싱 결과·원본 파일 해시 모두), raw 왕복 (Prob 태그 496 = 파싱 행 496, count/item 행 문자열 원문 일치), 합계 검사, map group 참조 누락 0, 선택자 등급·ItemClass 이름 모두 exe enum 에 존재, 풀 1,120/1,120 이 Item Catalog 에 존재.

## 5. 캡처 대조
T1/T2 캡처의 PdItemSpawn / PdItemAppear 96 건 (아이템 10 종: 돈 0, 202010004/005/011, 204511001/009, 204524002, 231002100, 231003000) 중 World Drop 풀 아이템 **0** → World Drop 은 **NOT_OBSERVED** (T1 기준 normal 1.8 % 로 적은 처치 수에서는 관측되지 않을 수 있음 — 없다는 증거 아님).
