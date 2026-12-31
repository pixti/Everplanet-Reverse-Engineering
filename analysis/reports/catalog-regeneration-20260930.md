# Catalog 재생성 기록 (2026-09-30, Catalog/Data Model 정리 단계)

기록 파일: `analysis/catalog/catalog-baseline-v3.json` (v1·v2 무수정). 재생성 전 상태: `analysis/catalog-archive/2026-09-30-pre-regen/` (pre-regen-snapshot.json = 57 개 catalog 파일 sha256·크기, row count 6 종, 소스 파일 52 개 sha256 + 재생성 대상 16 개 파일 사본).

## 1. 절차
1. 스냅샷·사본 저장.
2. **결정성 확인**: 수정 전 도구를 그대로 다시 실행 → 16/16 파일 바이트 동일.
3. 수정: `tools/item_flag_names.py` (신규, b15–b27 이름 증거), `tools/item_catalog.py` (필드 정의 b15–b27 + 근거 + `_provenance`), `tools/monster_catalog.py` (b31 정의에 확률 scale/semantics 분리 + World Drop 관계 + `_provenance`), `tools/world_drop_catalog.py` (신규).
4. 재생성: item, monster, world-drop + 검증용 재실행 npc, quest, skill, map, cross.
5. 비교: 스냅샷 대비 파일 해시, row count, 소스 해시, 각 verify.

## 2. 결과
| 항목 | 결과 |
|---|---|
| row count | Item 22,943 · NPC 1,154 · Quest 2,337 · Monster 1,668 · Skill 4,415 · Map 452 — **모두 전과 동일** |
| ID 중복 | 0 (모든 catalog) |
| raw field 왕복 (JSON / CSV) | 불일치 0 (item, monster, npc, quest, skill) |
| T1 = T2 | true (item, monster, npc, quest, skill, world drop) |
| cross-catalog broken reference | **0** (cross-catalog-verify.json 바이트 동일) |
| 기존 validation | 모든 기존 `*-verify.json` 바이트 동일, item verify ok = true |
| 소스 파일 | 52/52 해시 동일 |
| **값 변경** | **없음** — item / monster / npc / quest / skill / map catalog 행 (json·csv) 바이트 동일 |
| 바뀐 파일 | `item-field-definitions.json`, `monster-field-definitions.json` = **메타데이터만** (필드 이름·근거·상태 노트). `cross-catalog-links.json` = **순서만** (링크 multiset 동일 — 원래부터 set 순회 순서라 실행마다 다를 수 있음, 이번 단계와 무관) |
| 새 파일 | item-flag-name-evidence.json, world-drop-catalog.json / .csv, world-drop-field-definitions.json, world-drop-item-links.json, world-drop-catalog-verify.json (ok = true) |

## 3. Item b15–b27 필드 정의 (item-field-definitions.json)
각 필드에 `interpreted_field` (이름), `status` = `name_status` = CONFIRMED (클라이언트 구조), `struct_offset`, `xml_loader_compare_at`, `behaviour_status` (게임 안 동작) 를 따로 둠. 기존 b0–b68 번호·raw·JSON/CSV 구조 불변.
| b | 이름 | offset | behaviour |
|---|---|---|---|
| b15 | isShownAsQuestItem | +0x40 | LIKELY (231 그룹 1805/1815; 행의 is_quest_item 은 기존 LIKELY 근거 유지) |
| b16 | isWithdrawableQuestItem | +0x41 | UNKNOWN (4 건, 값 0) |
| b17 | isInalienable | +0x42 | UNKNOWN |
| b18 | isReusable | +0x43 | UNKNOWN |
| b19 | isOverlayEquip | +0x44 | UNKNOWN |
| b20 | isNoRndStat | +0x45 | UNKNOWN |
| **b21** | **isWorldDrop** | **+0x46** | **LIKELY** — 근거 4 가지: DTTB 리더 (+0x46 에 1 바이트), XML 로더 (0x997fd3 비교 후 +0x46 저장), 오프셋 일치, 실제 풀 1,120 = World Drop 선택자 계열 (weapon/armor/ornament + potion/food) |
| b22 | isForceIssuedSn | +0x47 | UNKNOWN |
| b23 | isCashItem | +0x48 | UNKNOWN |
| b24 | isOverlayDecomposable | +0x49 | UNKNOWN |
| b25 | isNotExtenderble | +0x4a | UNKNOWN |
| b26 | isActiveInQuickSlot | +0x4b | UNKNOWN |
| b27 | isPoloItem | +0x4c | UNKNOWN |

## 4. 확률 표기 (monster-field-definitions.json `_b31_parts`)
- `probability_scale` = **LIKELY (강한 정적 근거)**: rate_raw / 2^20 (최대 1,048,576, 초과 0; 퀘스트 드롭 432/432 가 짧은 소수 × 2^20; K 맵 spawnNumber Pb 합 = 2^20 ± 3 이 9,612/9,814).
- `probability_semantics` = **UNKNOWN**: 57/1,106 몬스터 합 > 1.0, 독립 판정·배율·런타임 계산식 미확인. % 로 바꾸지 않음. 행의 rate_note 는 기존 문구 그대로.
