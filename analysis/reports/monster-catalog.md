# Monster Catalog — Data Catalog 5단계 (2026-09-30)

생성: `python tools/monster_catalog.py` (quest_catalog.py 뒤). 서버·fixture·원본 데이터·캡처 무변경, 기존 Item/NPC/Quest Catalog 무변경.

## 0. 건수 (행 수 구분)
| 구분 | 건수 | 비고 |
|---|---|---|
| K (@kr) MonsterTable | 1,711 | 요청서의 숫자. **이 카탈로그에 포함하지 않음** (K 에만 있는 43건은 T1/T2 에 없음) |
| T1 MonsterTable = **Monster Catalog 전체 행 수** | **1,668** | T2 와 dttb 바이트 동일·레코드 동일. T1 id 전부 K 에 존재 |
| 그중 이름이 있는 행 (MonsterCardTable) | 101 | 부분 자료 |
| 그중 캡처로 스폰이 관측된 행 | T1 11 / T2 7 | 나머지 NOT_OBSERVED |
| 그중 K 맵 스폰 지점에 등장하는 행 | 364 | K_STATIC |
→ "1,711 행 중 1,668 행만 분석 가능" 이 아니라, **카탈로그 행 = T1 1,668 행 전부**이고 1,711 은 다른 세트 (K) 의 건수.

## 0.1 상태 요약 (엄격 표기)
| 항목 | 상태 | 의미 |
|---|---|---|
| b7 | CONFIRMED | CombatStatPresetDb 전투 프리셋 이름 |
| T1 HP 공식 | CONFIRMED | 기본 maxHp × preset hpMultiplier — 663/667 정확 일치, 3건 피해 상태로 설명 가능, **1건 ANOMALY (원인 UNKNOWN, 오류로 규정하지 않음)** |
| 스폰 레벨 범위 | CONFIRMED | 캡처 410/410 이 minLevel~maxLevel 범위 |
| b31 스킬 목록 | CONFIRMED | 캡처 몬스터 스킬 7/7 이 목록에 존재 |
| b31 일반 드롭 | CONFIRMED | 캡처 드롭과 연결 (미설명 0) |
| 퀘스트 드롭 | CONFIRMED | Quest ↔ Monster ↔ Item 연결 |
| regenTime=5000 | 관측과 부합 (CONFIRMED 아님) | T1-1 약 5.6 s 재등장과 맞음 |
| T1 instance 규칙 | 부분 CONFIRMED | 단일 스폰 지점 맵 4곳 109/109 |
| 261/262 instance 규칙 | UNKNOWN | 2마리 스폰 가능 지점 때문에 1:1 규칙 적용 불가 |
| b37 출현 맵 | UNKNOWN | 캡처 맵 포함 12/24 — 맵 목록으로 볼 수 없음 |
| 몬스터 EXP | UNKNOWN | 대응 근거 없음 |
| T2 instance / 등장 값 | 별도 구조 | T1 과 통합하지 않음 |
| 몬스터 이름 | 부분 자료 | MonsterCardTable 101개만 연결 |

## 1. 결과물
| 파일 | 내용 |
|---|---|
| `analysis/catalog/monster-catalog.json` / `.csv` | 1,668 몬스터: `raw` (b1–b37 원본) / 이름 (MonsterCardTable) / combat_preset / base_level / skills / buffs / normal_drops / pi_drops / quest_links / K 스폰 지점 / capture / spawn_status (T1·T2 별) |
| `analysis/catalog/monster-field-definitions.json` | 필드 해석·상태·근거, b31 하위 구조 |
| `analysis/catalog/monster-quest-links.json` | Quest → 처치 미션 181 / 퀘스트 드롭 455 (Quest Catalog 에서) |
| `analysis/catalog/monster-drop-links.json` | NORMAL_DROP / QUEST_DROP / PI_DROP 구분, 관측 여부 |
| `analysis/catalog/monster-spawn-links.json` | K 맵 MoMonster 스폰 지점 6,570 (후보 몬스터·P값·레벨 범위·재생성 시간 원본) + T1 instance 규칙 검사 |
| `analysis/catalog/monster-capture-links.json` | 캡처 이벤트 (appear / 피격·HP / 사망 / 제거 / 드롭 / 스킬), T1·T2 instance 패턴 분리 |
| `analysis/catalog/monster-catalog-verify.json` | 검증 결과 |
| 신규 입력 | `analysis/dttb-json/T2/MonsterTable.json` |

상태: STATIC_CONFIRMED (T1 GameDb) · K_STATIC (K 맵 파일 스폰 지점) · SPAWN_CONFIRMED (T1/T2 캡처 PcMonsterAppear, 세트별) · NOT_OBSERVED. 몬스터 id ≠ instance id (instance → 몬스터는 PcMonsterAppear 로만).

## 2. 검증 — 전부 통과
| 항목 | 결과 |
|---|---|
| 행 수 / ID 중복 / JSON·CSV round-trip | 1,668 = MonsterTable = CSV / 0 / 0·0 |
| T1 == T2 | 동일 |
| Quest → Monster (처치 미션 181, 퀘스트 드롭 출처 432) | 누락 0. 나머지 23 개 드롭 출처는 kind 1 (몬스터 아님, Quest Catalog 에서도 UNKNOWN) |
| Quest 링크가 몬스터 레코드에도 있음 (양방향) | 613/613 |
| Monster → Item (일반 드롭 2,036, PI 드롭 49), 퀘스트 드롭 아이템 | Item Catalog 누락 0 |
| 캡처 instance → 몬스터 id 충돌 | 0 |
| 캡처 몬스터 스킬 ∈ 그 몬스터 b31 스킬 | 7/7 (이슈 0) |
| 캡처 처치 후 드롭 분류 | T1: NORMAL 16 · QUEST 15 · 돈 24 / T2: NORMAL 7 / **미설명 0** |
| QUEST_DROP 아이템이 NORMAL_DROP 목록에도 있는 경우 | 0 (서로 다른 데이터) |
| T1 instance 규칙 (0x70000000\|map<<12\|NPC 수 + MoMonster 순번) | 단일 스폰 맵 257·258·260·263 **109/109**. 261·262 는 스폰 지점에 `spawnNumber2Pb` (2마리) 가 있어 규칙 미적용 (캡처 37·61 > 지점 30·44) |
| 캡처 등장 레벨 ∈ K 맵 MonsterSpawn minLevel..maxLevel | T1 **410/410** (레벨 속성 없는 지점 122 제외) |
| 캡처 등장 HP == DefaultPreset[레벨].maxHp × Preset(b7).hpMultiplier | T1 **663/667** (3 = 낮음·피해 입은 상태로 설명 가능, 1 = 높음 — **ANOMALY / UNKNOWN**, 오류로 규정하지 않음). T2 는 같은 위치 값이 레벨 표 범위 밖 189/189 → 구조 다름, 통합 안 함 |
| STATIC/SPAWN/K_STATIC/NOT_OBSERVED 구분 오류 | 0 |
| 기존 카탈로그와 모순 | 없음 (Quest Catalog 드롭 15/15 과 같은 결과) |

## 3. MonsterTable 필드
| 필드 | 채움 | 해석 | 상태 | 근거 |
|---|---|---|---|---|
| id | 1,668 | 몬스터 ID (3XX YYYY, 그룹 300–308, 399) | CONFIRMED | PcMonsterAppear [1] |
| 이름 | – | **MonsterTable 에 이름 필드 없음** | – | MonsterCardTable 101장에만 이름 (카드 이름, LIKELY). 나머지 1,567 은 이름 UNKNOWN (생성하지 않음) |
| b2 | 850 | 다른 몬스터 참조 | 참조 CONFIRMED / 의미 UNKNOWN | |
| **b7** | 1,668 | **전투 프리셋 이름** (fighter 1,103 · archer 332 · eliteFighter 156 · eliteArcher 44 · pet 12 · Minion 7 · little 6 …) | **CONFIRMED** | CombatStatPresetDb `<Preset name>` 과 1,668/1,668 일치 + HP 배율 검증 663/667. 목록형 `["archer", 2]` 의 두 번째 값 UNKNOWN |
| b20–b22, b9 | | float 비트 패턴 (1.0f 등) | UNKNOWN | |
| b25 | 1,425 | 사망 사운드 경로 (`…Die`) | LIKELY | |
| b26 | 1,333 | 1–7 | UNKNOWN | |
| b27 | 1,407 | 기본 레벨 후보 | LIKELY | 실제 스폰 레벨은 맵 MonsterSpawn 범위에서 결정 (410/410); b27 의 정확한 역할 UNKNOWN |
| **b31** | 1,668 | 복합 구조: [?, mask, 스킬(bit1), 버프(bit2), 스크립트(bit3), 배율, 드롭 수, (아이템, 수량, 확률)×n] | 부분 CONFIRMED | 드롭 목록 CONFIRMED (캡처 드롭 미설명 0), 스킬 CONFIRMED (7/7), 버프 LIKELY (BuffTable id), PiItemDrop LIKELY, 배율 UNKNOWN |
| b33 | 15 | 아이템 id 포함 목록 | UNKNOWN | |
| b34–b36 | 12–15 | 큰 수 (보스급) | UNKNOWN | |
| b37 | 1,668 | [x, n, 값…] | UNKNOWN | 일부 값이 맵 id 이지만 캡처 맵 포함 12/24 → 출현 맵 목록으로 볼 수 없음 |
| b1, b3–b6, b10, b11, b13–b15, b17–b19, b23 | | 플래그·소수 값 | UNKNOWN | |

확률값: BML 의 `P` 표기는 1,048,576 = 100 % (스폰 지점 `spawnNumber1Pb P786432 + spawnNumber2Pb P262144 = 1,048,576`). b31 드롭 확률 원본값도 같은 크기라 같은 스케일일 가능성이 높지만 (LIKELY) **변환하지 않고 raw 로 보존**. 가장 흔한 값: 209715 (≈20 %) 206 · 104857 (≈10 %) 201 · 1048576 124 · 419430 (≈40 %) 104.

## 4. 분류 통계 (1,668)
- 그룹: 308 566 · 303 288 · 306 213 · 305 187 · 304 167 · 302 111 · 300 56 · 307 37 · 301 29 · 399 14 (그룹 의미 데이터 없음 — UNKNOWN).
- 스킬 보유 1,573 (참조 3,481) · 버프 참조 758 · 일반 드롭 목록 1,106 (항목 2,036, 아이템 395 종) · PI 드롭 22 몬스터 (49).
- 퀘스트 연결 419 몬스터: 처치 미션 대상 162 · 퀘스트 드롭 출처 300 · 둘 다 43.
- K 맵 스폰 지점에 등장 364 몬스터 (지점 6,570).
- 캡처: T1 SPAWN_CONFIRMED 11 몬스터 / T2 7 몬스터, 나머지 NOT_OBSERVED.

## 5. T1 / T2 비교 (분리 기록)
| 항목 | T1 | T2 |
|---|---|---|
| MonsterTable | 동일 (1,668) | 동일 |
| instance id | `0x7010Mxxx` (맵 기반, 스폰 지점 순서 규칙 109/109) | `0x400000xx` (순번형) — 규칙 미확인 |
| 등장 패킷 | PcMonsterAppear, StatArchive mask `07…04`, [3]=레벨·[4]=HP (검증) | 같은 클래스·같은 mask, 같은 위치 값이 레벨 표 범위 밖 (예 57, 7622) — 의미 UNKNOWN |
| 사망 | PdIntelChangeState (instance) | 같음 |
| 드롭 | PdItemSpawn, 처치 직후, 16 일반 + 15 퀘스트 + 24 돈 | PdItemSpawn, 일반 7 (필드 [5] 소유자 값 형식 다름) |
| 제거 | PcZoRemove 약 5.6 s 뒤, 같은 instance 재등장 (T1-1) — K 맵 regenTime 5000 과 **관측상 부합** (CONFIRMED 아님) | 0.2 s, 새 instance (t1-coverage.md) |
| EXP | 처치 뒤 PdChangeLevel 관측, 몬스터별 값 대응 **미확정** (UNKNOWN) | 동일하게 미확정 |

## 6. 확인된 몬스터 (예)
| 몬스터 | 카드 이름 (K) | 프리셋 | 일반 드롭 (원본 확률) | 퀘스트 | 캡처 |
|---|---|---|---|---|---|
| 3010001 | 파란슬라임 | fighter | 202010004 (349525) | 18 처치 미션 (×3) | T1 257 등장 122·사망 31·드롭 19 |
| 3010002 | 흘기기 뱀 | fighter | 204511001 (104857), 202010005 (314572) | 30 드롭 출처 (231003000) | T1 260 |
| 3010022 | 도둑 슬라임 | fighter | 202010004 (419430) | 21 드롭 출처 (231002100) | T1 258 등장 176·드롭 23 |
| 3010023 | 욕심쟁이 슬라임 | fighter | 202010004 (489335) | 21·23 드롭 출처 (231002100, 231002300) | T1 258 |
Quest Drop Item 231002100 → 3010022 / 3010023 (QuestTable 21 b31): 캡처의 231002100 드롭 9건 모두 3010022 처치 직후 (3010023 에서는 관측 없음 — NOT_OBSERVED, 모순 아님).

## 7. 상태 요약
- **CONFIRMED**: b7 전투 프리셋, b31 드롭 목록·스킬, 스폰 레벨 = K 맵 범위 (T1), HP 공식 (T1, ANOMALY 1건 별도), 퀘스트 드롭 ≠ 일반 드롭.
- **부분 CONFIRMED**: T1 instance 규칙 (단일 스폰 맵 4곳).
- **관측과 부합**: regenTime 5000 ↔ 5.6 s 재등장.
- **ANOMALY**: HP 가 공식보다 높은 등장 1건 (UNKNOWN).
- **LIKELY**: 카드 이름, b25 사망 사운드, b27 기본 레벨, b31 버프·PI 드롭, 확률 스케일 2^20.
- **UNKNOWN**: 이름 없는 1,567 몬스터, b2 의미, b26, b33–b37, 드롭 배율, T2 등장 값, 몬스터별 EXP, 그룹 번호 의미, 261·262 instance 배정.
- **NOT_OBSERVED**: 1,657 (T1) / 1,661 (T2) 몬스터의 스폰.

## 8. 다음
Skill Catalog (SkillTable ↔ BuffTable ↔ Item b28 ↔ Monster b31 스킬 3,481 ↔ 캡처 PdSkillCast). 이후 카탈로그 간 교차 검증.

## 추가 (2026-09-30, Catalog/Data Model 정리)
- b31 = Monster-ID keyed normal / script drop system — **해석 변경 없음**. 별도의 World Drop system (rank / map group / difficulty / level) 은 `world-drop-catalog.md`. 아이템 교집합 0 (STATIC_CONFIRMED), monsterEv_* 의 런타임 roll 순서 UNKNOWN.
- 확률: scale = LIKELY (강한 정적 근거, rate_raw / 2^20), semantics = UNKNOWN — monster-field-definitions.json `_b31_parts` 에 분리 기록. 행 값 무변경.
