# Cross-Catalog Validation — Data Catalog 7단계 (2026-09-30)

생성: `python tools/cross_catalog.py` (모든 카탈로그 도구 뒤). 원본 Data/·캡처·서버·fixture 무변경, 기존 카탈로그 파일 무변경 (읽기만).
목적: Item → Skill → Buff → Monster → Quest → NPC → Map 사이 참조 무결성과 T1/T2 분리 상태 검사. **새 의미 해석·상태 승격 없음.**
방법: 두 카탈로그가 같은 관계를 각자 가진 경우 양쪽에서 따로 만든 뒤 비교 (예: Item 카탈로그 raw b28 ↔ Skill 카탈로그 역참조).

산출물: `analysis/catalog/cross-catalog-links.json` (관계별 링크, 맵→NPC→퀘스트, 캡처 체인), `cross-catalog-verify.json`, `cross-catalog-summary.csv`.

## 1. 카탈로그별 행 수 (모두 T1 = T2, K 행 미포함)
| Catalog | 행 수 | K 행 수 (참고, 미포함) | ID 중복 |
|---|---|---|---|
| Item | 22,943 | 23,278 | 0 |
| NPC | 1,154 | 1,164 | 0 |
| Quest | 2,337 | 2,349 | 0 |
| Monster | 1,668 | 1,711 | 0 |
| Skill | 4,415 | 4,489 | 0 |
| Buff (BuffTable, 카탈로그 아님) | 4,592 | 4,636 | – |

## 2–4. 방향별 참조 수 · broken reference · 양방향 일치
| 관계 | 참조 (고유 쌍) | BROKEN_REFERENCE | 양방향 (반대쪽 카탈로그) | 원래 상태 |
|---|---|---|---|---|
| Item → Skill (ItemTable b28) | 787 | 0 | **787/787** (Skill F_item) | CONFIRMED |
| Quest → Item (b26 수락·b37 보상·b38) | 3,052 | 0 | **3,052/3,052** (Item xref) | b26·b37 CONFIRMED, b38 UNKNOWN |
| Quest → Item (b31 퀘스트 드롭) | 402 (원 참조 455) | 0 | – | CONFIRMED |
| Quest → Item (b30 kind 2 수집 미션) | 1,324 | 0 | – | CONFIRMED |
| Skill → Buff (SrBuff·기타 객체·b7) | 3,932 (원 참조 3,960) | 0 | – (BuffTable 에 스킬 역참조 필드 없음) | SrBuff 클래스 CONFIRMED / 기타 LIKELY / b7 의미 UNKNOWN |
| Monster → Skill (b31) | 3,062 (원 참조 3,481) | 0 | **3,062/3,062** 고유, 원 참조 **3,481/3,481** | CONFIRMED |
| Skill → Monster (Pi*/Sr* 객체) | 87 | 0 | – | LIKELY |
| Skill → Item (Pi*/Sr* 객체) | 33 | 0 | – | LIKELY |
| Skill → Quest (PiQuestAchieve/Filter) | 51 | 0 | – | PiQuestAchieve 클래스 CONFIRMED / Filter LIKELY |
| Monster → Item (NORMAL_DROP) | 2,026 | 0 | – | CONFIRMED |
| Monster → Item (PI_DROP) | 23 | 0 | – | LIKELY |
| Quest → Monster (b30 처치 / b31 드롭 출처) | 557 (원 참조 613) | 0 | **557/557** 고유, 원 참조 **613/613** (Monster quest_links) | CONFIRMED |
| Quest → NPC (b15 시작 / b32 보고) | 4,298 | 0 | **4,298/4,298** (NPC quests) | CONFIRMED |
| NPC → Item (b9 상점 목록) | 5,534 (원 항목 5,545) | 0 | **5,534/5,534** (Item xref NpcTable.b9) | CONFIRMED (목록), 구매 가능 여부는 관측분만 |
| NPC → Service (b8) | 485 NPC-서비스 쌍 | 0 (전부 GameServiceType 범위) | – | 의미 CONFIRMED 코드 7개 / 나머지 enum 이름만 |
| NPC → Map | K_STATIC 737 / 캡처 T1 51·T2 28 | – | 캡처 맵 ⊂ K 배치 맵: T1 50/51, T2 27/28 (예외 = 0x70107045) | instance 규칙 50/50 |
| Monster → Map | K_STATIC 11,762 / 캡처 T1 15·T2 9 | K 맵 스폰의 몬스터 id 중 T1 에 없는 것 0 | 캡처 맵 ⊂ K 스폰 맵: T1 15/15, T2 9/9 | instance 규칙 109/109 (257·258·260·263), 261·262 UNKNOWN 유지 |

**DUPLICATE (반복 참조, 오류 아님)**: Monster→Skill 419 (한 몬스터 b31 에 같은 스킬이 여러 번 — 레벨 차이 등), Quest→Monster 56 (한 퀘스트의 여러 미션/드롭에 같은 몬스터), NPC→Item 11 (한 상점에 같은 아이템이 다른 항목 mask 로 두 번), Quest 드롭 53, Skill→Buff 28.
QUEST_DROP 아이템이 같은 몬스터의 NORMAL_DROP 에도 있는 경우: 0 (두 데이터는 분리 유지). Quest 드롭 출처 중 kind 1 (몬스터 아님) 23 — UNKNOWN 유지.

서비스 쌍 상태: 의미 CONFIRMED 코드 × 캡처로 제공 확인 13 / 의미 CONFIRMED 코드 × 미관측 94 / enum 이름만 × 캡처 제공 확인 5 (0x03·0x04·0x26 등, 창만 열림) / enum 이름만 × 미관측 373.

## 5. T1 / T2
- 테이블: Item·NPC·Quest·Monster·Skill (+Buff) 모두 **T1 = T2 바이트/레코드 동일** (`tables_identical` 전부 true).
- 혼합 검사: 캡처 관측 레코드 중 세트 (T1/T2) 표시가 없는 것 0 (Item 관측·NPC spawn·Monster 맵·Skill 이벤트).
- 차이 (각각 별도 기록, 통합 안 함):
  | 항목 | T1 | T2 | 상태 |
  |---|---|---|---|
  | 스킬 2110230 사용 후 버프 | 사용 없음 | 1011001 관측 (정적 SrBuff 1011101) | **ANOMALY/UNKNOWN** (오류 아님) |
  | 몬스터 instance | 0x70xxxxxx 맵 기반 (109/109) | 0x400000xx 순번 | 별도 구조 |
  | PcMonsterAppear 레벨/HP 위치 값 | 레벨·HP (공식 663/667) | 레벨 표 범위 밖 | T2 UNKNOWN |
  | PqQuestReport [0] | NPC instance | 0 | CONFIRMED 차이 |

## 6. 실제 캡처로 검증된 관계
| 관계 | 결과 |
|---|---|
| Item → Skill (슬롯 사용) | T1 1 (203031003 → 2119009, 후보 1개 CONFIRMED) / T2 7 (후보 여러 개 LIKELY) |
| Skill → Buff (사용 직후) | T1 9/11 일치 (불일치 2 = 이미 걸린 탈것 버프가 시간 창에 잡힘) / T2 1/5 (불일치 4 = 2110230 ANOMALY) |
| Monster → Skill (시전) | 7/7 |
| Monster → Item (드롭) | T1 NORMAL 16 · QUEST 15 · 돈 24 / T2 NORMAL 7, 미설명 0 |
| Quest → Item | 수락 지급 1/1 (퀘스트 20 → 231002000, 캡처 PrQuestAccept 231002000) · 보상 3/3 |
| Quest → NPC | 시작 T1 8/8 · T2 3/4 / 보고 T1 7/7 (요청 [0]) · T2 2/3 (마지막 Hello 대체) |
| Quest → Monster (퀘스트 드롭 출처) | 15/15 |
| NPC → Map / Monster → Map | 캡처 맵이 K 배치 맵에 포함: NPC T1 50/51·T2 27/28, Monster T1 15/15·T2 9/9 |
| 전 구간 관측 체인 | Item→Skill→Buff 1 (203031003 → 2119009 → 1118006), Map→Monster→Skill/Drop→Quest 11 몬스터 (예 3010001: 257 → 2061020 시전 → 202010004 드롭 → 퀘스트 18 처치 미션 관측, 3010022: 258 → 2061341 → 퀘스트 21 드롭 9), Quest→NPC→Map 15 퀘스트 |
정적 맵 → NPC → 퀘스트 경로 (플레이 가능 경로로 확정하지 않음): 257 NPC 3·시작 퀘스트 9 (캡처 수락 17·18·19·93), 258 NPC 3·시작 5 (캡처 20·21·22·23), 259 NPC 12·시작 3, 260 5·7, 261 4·8 (캡처 64 는 "마지막 Hello" 추정 NPC 라 약한 근거), 262 4·10, 263 20·22 (캡처 2·3544·5112).

## 7. ANOMALY 목록 (전부 기존 판정 유지)
1. T2 스킬 2110230 사용 후 버프 1011001 ≠ 정적 SrBuff 1011101 (4회) — ANOMALY/UNKNOWN.
2. T1 사용 직후 버프 시간 창 잡음 2건 (2030004 → 1011102, 2110322 → 1071209) — 이미 걸린 버프, 데이터 모순 아님.
3. T1 몬스터 등장 HP 공식 초과 1건 — ANOMALY/UNKNOWN.
4. 몬스터 스킬 이름 태그: 없는 몬스터 id 7건, 태그 ≠ b31 사용 몬스터 12건.
5. NPC 0x70107045 (4010051) — T1/T2 캡처에 있으나 K 맵 263 파일에 없음.
SOURCE_MISMATCH: K 맵 파일 MonsterSpawn 이 T1 에 없는 몬스터를 가리키는 경우 0.

## 8. UNKNOWN / NOT_OBSERVED 대표 사례
- UNKNOWN: 261·262 몬스터 instance 배정, Quest b38 아이템 목록 의미, Quest 드롭 kind 1 출처 23, 서비스 0x03·0x04·0x26 등의 창 이후 동작, Skill b7 의미, Skill 객체 비트, 몬스터 EXP, T2 등장 값.
- NOT_OBSERVED: 상점 목록 5,545 항목 중 구매 관측 2건 외 전부, NPC 1,107·몬스터 1,657 (T1)·스킬 4,379·퀘스트 2,320 이 캡처에 없음, 서비스 의미 확정 코드도 94 쌍은 미관측.

## 9. 기존 카탈로그와 달라진 항목
**없음.** 이전 단계 수치 11개 전부 재현: Item↔Skill 787, Monster↔Skill 3,481, Quest↔Monster 613, 상점 항목 5,545 / 아이템 1,709, 퀘스트 드롭 캡처 15/15, 몬스터 시전 7/7, NPC instance 50/50, 몬스터 instance 109/109, 시작 NPC T1 8/8, 보고 NPC T1 7/7.
(처음 실행에서 Monster↔Skill 3,062, Quest↔Monster 557 로 나온 것은 이번 도구가 고유 쌍을 세서 생긴 차이 — 원 참조 수로 세면 이전과 같음. 두 수를 모두 기록.)

## 10. 새로 CONFIRMED 로 올릴 수 있는 항목
**올리지 않음.** 이번 검증은 모순이 없음을 보였을 뿐, 새 독립 근거를 추가하지 않았다. 후보로만 기록:
- NpcTable b9 qty = 판매 묶음 (현재 LIKELY, 3 표본) — 추가 구매 캡처 필요.
- Skill→Quest (PiQuestAchieve) 19 링크 — 클래스는 확인됐으나 스킬 경로 캡처 없음.
- Map→NPC→Quest 정적 경로 — 캡처 수락 12 퀘스트와 모순 없음, 경로 자체는 미확정.
