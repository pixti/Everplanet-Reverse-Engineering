# Catalog Baseline (기준점) — 2026-09-30

이 문서와 `analysis/catalog/catalog-baseline.json` (`python tools/catalog_baseline.py`, 읽기 전용) 은 **현재 카탈로그 상태를 고정**한다.
카탈로그를 재생성하지 않았고 어떤 값도 바꾸지 않았다. 이후 변경은 JSON 의 파일 sha256·검증 결과와 비교해 기준점이 유지되는지 확인한다.

## 0. 고정 규칙 (재해석 금지)
1. Original / K / T1 / T2 분리. 카탈로그 행은 **T1** (T2 는 모든 대상 테이블이 바이트 동일). K 는 참고용 (행 미포함).
2. 원본 무수정, raw 보존, 해석은 raw 와 분리, 상태 CONFIRMED / LIKELY / UNKNOWN / ANOMALY / NOT_OBSERVED 유지, UNKNOWN 을 추측으로 채우지 않음.
3. 캡처 사실과 정적 사실 분리. 정적으로 존재 ≠ 게임에서 동작.
4. T1·T2 카탈로그 데이터가 같아도 캡처 동작 차이는 별도 기록 (예: T2 스킬 2110230 버프 1011001 ANOMALY).
5. **259 → 263 직접 이동 없음.** T1-4 관측 경로 = 259 → 260 → 261 → 262 → 263 (정적 포털도 259 → 258, 260 뿐).
6. NPC placement / MonsterSpawn point / spawn candidate / Monster row / 캡처 instance 는 서로 다른 개념.
7. 263 의 NPC 0x70107045 (4010051) = T1 캡처에 있고 K 맵 파일에 없는 ANOMALY.
8. 261/262 몬스터 instance 배정 UNKNOWN. i/e/h 그룹 맵 id 규칙 UNKNOWN.
9. NPC 서비스 0x03 / 0x04 / 0x26 등 의미 미확인 (의미 CONFIRMED = 02, 09, 0E, 10, 16, 21, 33 만).
10. Monster EXP, Skill 객체 내부 값, Buff 구조 등 기존 UNKNOWN 은 추측하지 않음.

## 1. 카탈로그 요약
| Catalog | 행 (T1) | K 행 (참고) | 소스 (T1 = T2 sha256 앞 12) | 생성 도구 | 마지막 검증 |
|---|---|---|---|---|---|
| Item | 22,943 | 23,278 | ItemTable be8fdd9ee80b | item_structure.py + item_catalog.py | 행·중복·JSON/CSV round-trip·T1=T2·enum·UNKNOWN 파생 전부 통과 |
| NPC | 1,154 | 1,164 | NpcTable b40cd989a8f4 | npc_catalog.py | round-trip 0, 서비스 캡처 13 NPC ⊂ b8, instance 규칙 50/50, b11 대사 21/21 |
| Quest | 2,337 | 2,349 | QuestTable a00453698bcf | quest_catalog.py | 참조 누락 0, b14↔b19 987/987, NPC T1 15/15, 드롭 15/15, 미션 5/5 |
| Monster | 1,668 | 1,711 | MonsterTable 4d5d64ed51ef | monster_catalog.py | 드롭 미설명 0, 시전 7/7, 스폰 레벨 410/410, HP 663/667 (+ANOMALY 1), instance 109/109 |
| Skill | 4,415 | 4,489 | SkillTable 1bcffe8bbcf7, BuffTable d14dbbb47a1b | skill_catalog.py | Monster↔Skill 3,481, Item↔Skill 787, Skill→Buff 누락 0, 캡처 스킬 누락 0 |
| Map | 452 | 455 | MapDb 3d2eaece3593 (+ K 맵 파일 356) | map_catalog.py | 키·숫자 id 중복 0, 포털 이동 19/19, 리액터 144/144, 기존 수치 재현 |
| Cross-Catalog | – | – | 위 카탈로그 | cross_catalog.py | 관계 14종 broken 0, 양방향 전부 일치, 이전 수치 11개 재현 |
캡처 raw 13 세션의 events.jsonl sha256 도 JSON 에 기록 (T1-1 d122e0c0…, T1-2 83dd73d3…, T1-3 f6e2ab17…, T1-4 9e42d12f…, T2 5 세션).

## 2. 필드 상태 (현재 값 그대로)
| Catalog | CONFIRMED | LIKELY | UNKNOWN (수) |
|---|---|---|---|
| Item | b28 사용 스킬, b30 사용 시간, b32 사용 효과, b43 방어구 재질, b45 ItemClass, b53 가격 | b0, b1, b2, b8, b9, b15, b29, b31, b33, b34, b35, b38, b41, b44, b46, b48, b49, b50, b51, b52 | 39 (+ABSENT 4) |
| NPC | b8 서비스 목록, b9 상점 목록, b11 대화 | b0 이름, b1 직함, b12 추가 대화 키 | 6 |
| Quest | b14 다음, b15 시작 NPC, b19 선행, b26 수락 지급, b30 미션, b31 퀘스트 드롭, b32 보고 NPC, b37 보상 | b0, b6, b12, b16, b17, b21, b33, b35, b40, b41, b42 | 20 |
| Monster | b7 전투 프리셋, b31 스킬·드롭 (부분) | b25 사망 사운드, b27 기본 레벨 | 25 |
| Skill | b0 id 사본, b17 레벨 목록 (+ SrBuff 클래스) | b1 이름, b7 버프 참조, b16 공통 객체 | 11 |
| Map | 숫자 맵 id (n 그룹, 257–263), path → K 파일, 포털 targetMapId, 포털·리액터 instance·좌표 (단일 스폰 맵) | 나머지 n 맵 id, 261·262 포털·리액터 번호 | i/e/h id, 261·262 몬스터 instance, outNiIdx 등 |

## 3. ANOMALY (유지)
T2 2110230 버프 불일치 · T1 몬스터 HP 공식 초과 1 · 스킬 이름 태그 이상 19 (없는 몬스터 7, 불일치 12) · NPC 0x70107045 · SOURCE_MISMATCH: n8:1 의 K 전용 NPC 4081190·포털 목적지 i78.

## 4. 캡처 커버리지
| | T1 | T2 |
|---|---|---|
| 맵 방문 | 257–263 | 261–263 |
| NPC spawn (catalog) | 47 NPC (T1 51 instance) | 28 instance |
| 몬스터 spawn | 11 몬스터 | 7 몬스터 |
| 퀘스트 관측 | 17, 18, 19, 20, 21, 22, 23, 93, 3574 | 1, 2, 39, 64, 3544, 3574, 3575, 5111, 5112 |
| 스킬 관측 | 36 (T1+T2) | |
| 아이템 관측 | 145 항목 | |
| 포털 이동 | 17 (9 간선) | 2 |

## 5. Cross-Catalog 결과 (요약)
Item→Skill 787 · Quest→Item 3,052 · Monster→Skill 3,481 · Quest→Monster 613 · Quest→NPC 4,298 · NPC→Item 5,545 — broken 0, 양방향 전부 일치. 새 CONFIRMED 승격 없음.

## v2 업데이트 (2026-09-30) — v1 무수정
`python tools/catalog_baseline_update.py` → `analysis/catalog/catalog-baseline-v2.json` (v1 파일 sha256 참조, v1 카탈로그 파일 7 종 해시 불변 확인 7/7).
추가 항목: T1/T2 (1828)·K (1842) 소스 분리 기록 (exe·Data·PIN sha256), T1 drift (2026-09-28 스냅샷 대비 변경 7 / 추가 2 / 삭제 1, GameDb 는 BuffTable 1018502 b5 만), T1 exe provenance (62e567f8 / 7ce14cdb 별 사용 작업), K/T1 정적 비교 기준점 (859 CONFIRMED_SAME 등), 이번 단계 사실 (ItemTable b21 = isWorldDrop, drop-table-analysis, dttb-flags-check, community-evidence).
**Catalog 갱신 필요 표시**: item-field-definitions.json 의 b16–b27 은 아직 UNKNOWN — 이름이 정적으로 확정됨 (b15 isShownAsQuestItem … b27 isPoloItem). 이번 단계에서는 재생성하지 않음.

## v3 (2026-09-30, Catalog/Data Model 정리 후) — v1·v2 무수정
`python tools/catalog_baseline_v3.py` → `catalog-baseline-v3.json`: v2 내용 승계 + 재생성 기록 (값 변경 없음, 필드 정의 2 개 메타데이터만, cross links 순서만) + 재생성 후 verify + World Drop catalog + 출처 (T1 Thai GameDb, jp/kr/us 미사용) + 확률 scale/semantics 분리. 상세 `catalog-regeneration-20260930.md`.
