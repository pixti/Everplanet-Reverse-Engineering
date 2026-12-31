# Skill Catalog — Data Catalog 6단계 (2026-09-30)

생성: `python tools/skill_catalog.py` (monster_catalog.py 뒤). 원본 Data/·캡처·서버·fixture 무변경, 기존 Item/NPC/Quest/Monster Catalog 결과 무변경.

## 0. 행 수 구분
| 구분 | 건수 | 비고 |
|---|---|---|
| K (@kr) SkillTable | 4,489 | 이 카탈로그에 포함하지 않음 (K 에만 있는 74건) |
| **T1 SkillTable = Skill Catalog 전체 행 수** | **4,415** | T2 와 dttb 바이트 동일 (sha256 1bcffe8b…), 레코드 동일. T1 id 전부 K 에 있음 |
| 레벨 목록 (b17) 이 있는 행 | 4,406 | 9행은 b17 없음 |
| Monster b31 이 참조하는 행 | 3,053 | |
| Item b28 이 참조하는 행 | 493 | |
| SrBuff 로 버프를 가리키는 행 | 1,690 | |
| 캡처로 관측된 행 | 36 | 나머지 4,379 NOT_OBSERVED |
BuffTable: T1 4,592 (T2 동일, sha256 d14dbbb4…).

## 1. 결과물
| 파일 | 내용 |
|---|---|
| `analysis/catalog/skill-catalog.json` / `.csv` | 4,415 스킬: `raw` (b0–b17 원본) / A_static / B_buffs / C_effect / D 캐릭터 사용 / E_monster / F_item / capture |
| `analysis/catalog/skill-field-definitions.json` | 필드 해석·상태·근거, 캡처 참조맵 표 |
| `analysis/catalog/skill-buff-links.json` | Skill → Buff 3,960 (SrBuff / 기타 객체 / b7 구분) |
| `analysis/catalog/skill-item-links.json` | Item b28 → Skill 787 + 스킬 객체 안 아이템 참조 33 |
| `analysis/catalog/skill-monster-links.json` | Monster b31 → Skill 3,481 (관측 여부 포함) |
| `analysis/catalog/skill-links.json` | 스킬 객체 안 Monster 233 / Quest 54 참조 |
| `analysis/catalog/skill-capture-links.json` | 캡처 이벤트 (D 캐릭터 사용 / E 몬스터 시전 / F 아이템 사용 / 습득 / 로그 / 사용 직후 버프) |
| `analysis/catalog/skill-catalog-verify.json` | 검증 결과 |
| 신규 입력 | `analysis/dttb-json/T2/SkillTable.json`, `T2/BuffTable.json` |

## 2. 필수 검증
| 항목 | 결과 |
|---|---|
| 행 수 / ID 중복 / JSON·CSV round-trip | 4,415 = SkillTable = CSV / 0 / 0·0 |
| T1 == T2 | 동일 (SkillTable, BuffTable 모두) |
| Monster → Skill (b31 3,481 참조) | 없는 스킬 0, 양방향 3,481/3,481 |
| Item → Skill (b28 787 참조) | 없는 스킬 0, 양방향 787/787, 아이템 b29 > 스킬 레벨 수 0 |
| Skill → Buff (3,960 링크) | 없는 버프 0 |
| 캡처 스킬 ID ∈ SkillTable | 누락 0 (T1·T2 전부) |
| 캡처 레벨 ≤ 해당 스킬 b17 레벨 수 | 36/36 스킬 |
| 캡처 몬스터 시전 스킬 ∈ 그 몬스터 b31 | 7/7 |
| 캡처 아이템 슬롯 사용 스킬이 어떤 아이템의 b28 | 5/5 |
| 존재하지 않는 Skill/Buff/Item 참조 | 0 (단 이름 태그 이상치는 7절) |

## 3. 이번 단계에서 CONFIRMED 된 필드·구조
| 항목 | 근거 |
|---|---|
| b0 = 스킬 id 복사 | 4,415/4,415 |
| **b17 = 레벨 목록 [n, Skill 객체 × n]** | 개수 일치 4,406/4,406, 캡처 레벨 전부 ≤ n (사용·시전·습득) |
| **SrBuff 객체 → BuffTable id** | 스킬 2119009 (신속물약) → SrBuff 1118006: 사용 직후 PdStatArchive 버프 참조 1118006 (T1-2, T1-4). 탈것 2110322 → 1011102 (3회), 2110323 → 1011103 (3회) |
| 캡처 참조맵 `0xea4560` = BuffTable | 132/132 (Item `0xea46cc`, ItemStatPreset `0xea4590` 10/10, Achv `0xea4584` 7/7, Quest `0xea470c` 3/3 도 확인) |
| Monster b31 스킬 = SkillTable | 양방향 3,481, 캡처 시전 7/7 |
| Item b28 = SkillTable (Item Catalog 결과 재확인) | 양방향 787, 캡처 아이템 슬롯 사용 5/5 |
| 스킬 객체 안 PiQuestAchieve v[4] = 퀘스트 | 클래스·위치는 Item 231002000 (퀘스트 20) 에서 확인된 것과 같음 — 스킬 쪽 19 링크는 캡처 미관측 |

## 4. LIKELY 로 남긴 것
- b1 이름 (K 이름 참고), b7 (59/59 BuffTable id, 의미 미상), b16 공통 Skill 객체 (설명·이펙트·타이밍 문자열 포함).
- 스킬 객체 안 PiMonsterSpawn/PiMinionSpawn → Monster (223), PiQuestFilter → Quest (35), PiItemDrop/SrCreateItem → Item (33), SrBuff 외 객체의 버프 id.
- 몬스터 스킬 이름 태그 `[몬스터id]` ↔ b31 사용 몬스터: 3,027 일치 / 12 불일치 (7절).

## 5. UNKNOWN 인 것
- Skill 객체 필드 (v[0] = presence mask) 의 비트별 의미 — 시전 시간·쿨다운·범위 후보 값 (예 2000, 9m 설명) 은 있으나 **해석하지 않음**.
- SrDamage 파라미터 (문자열 "110000" + float), SrHeal 값, SrAreaEvent 등 결과 객체 내부.
- b4 ("a"), b5, b6, b8–b15 플래그. SkillTable b2, b3 은 T1 데이터에 없음 (ABSENT).
- 그룹 번호 (201–207, 211, 215–220 …) 의 의미 (정의 데이터 없음. 이름상 201 전사, 202 마법사, 203 궁수, 204 도적, 206 몬스터, 211 아이템·탈것, 216 망치 계열 등으로 보이지만 확정 안 함).

## 6. T1/T2 차이 (통합하지 않음)
| 항목 | T1 | T2 |
|---|---|---|
| SkillTable / BuffTable | 동일 | 동일 |
| 탈것 스킬 사용 직후 버프 | 2110322 → 1011102, 2110323 → 1011103 = 스킬 SrBuff 와 일치 | 2110230 → **1011001** (4/4) ≠ 스킬 SrBuff 1011101 — 원인 UNKNOWN |
| 아이템 사용 스킬 | 2119009 (신속물약, 슬롯 404/405) | 2111101·2111102·2111103 (음식·물약, 슬롯 400–402) |
| 몬스터 시전 캡처 | 7건 (4 스킬) | 0건 (T2 몬스터 시전 패킷은 이 방식으로 식별 안 됨) |
| 스킬 습득 | PqSchoolSkillLearn → PrSchoolSkillLearn 4쌍 (2160002·2160003·2160050) | 미관측 |

## 7. 데이터 이상치 (오류로 규정하지 않음, ANOMALY)
- 몬스터 스킬 이름 태그의 몬스터 id 가 T1·K MonsterTable 어디에도 없음 7건: 2062276/2062286 → 3082017, 2062277/2062287 → 3082027, 2062278/2062288 → 3083002, 2069001 → 3990001.
- 이름 태그 몬스터 ≠ b31 사용 몬스터 12건 (대부분 인접 id: 2062234 태그 3030189 / 사용 3030188, 2063508–2063510 태그 3080077 / 사용 3080078 등).
- 사용 직후 버프 대조의 T1 불일치 2건은 이미 걸려 있던 다른 버프 (탈것 1011102, 1071209) 가 같은 시간 창에 잡힌 것 — 스킬 데이터 모순 아님.

## 8. 실제 캡처로 검증된 스킬 (36)
- D 캐릭터 사용: T1 2160001–2160004 (망치), 2030002·2030004, 탈것 2110322·2110323 / T2 2020001–2020003·2020005, 탈것 2110230.
- E 몬스터 시전 (T1): 2061010, 2061020 ([3010001] 파란슬라임 평타), 2061023, 2061341.
- F 아이템 사용: T1 2119009 / T2 2111101·2111102·2111103.
- 습득 (T1): 2160002, 2160003, 2160050. 다른 캐릭터 시전 (cast_other): T1 20 종, T2 4 종.
- 투사체: 2160003 Hammer Throw (PuCharUseSkill_AreaEvent 2건, 레벨 ≤ 15).

## 9. 새로 연결된 수
| 연결 | 수 |
|---|---|
| Monster → Skill (b31) | 3,481 참조 / 3,053 스킬 / 관측 7 시전 |
| Item → Skill (b28) | 787 참조 / 493 스킬 |
| Skill → Buff | 3,960 (SrBuff CONFIRMED 클래스, 나머지 LIKELY, b7 59) |
| Skill → Monster (소환·변신 객체) | 233 (LIKELY) |
| Skill → Quest (PiQuestAchieve 19, PiQuestFilter 35) | 54 |
| Skill → Item (PiItemDrop 23, SrCreateItem 10) | 33 (LIKELY) |
| Quest → Skill 직접 참조 | 없음 (QuestTable 에 스킬 참조 필드 발견 안 됨) |

## 10. 생성·수정 파일
- 신규: `tools/skill_catalog.py`, `analysis/catalog/skill-catalog.json`, `skill-catalog.csv`, `skill-field-definitions.json`, `skill-links.json`, `skill-buff-links.json`, `skill-item-links.json`, `skill-monster-links.json`, `skill-capture-links.json`, `skill-catalog-verify.json`, `analysis/dttb-json/T2/SkillTable.json`, `analysis/dttb-json/T2/BuffTable.json`, `analysis/reports/skill-catalog.md`.
- 수정: `analysis/reports/monster-catalog.md` (행 수 구분·상태 표기 엄격화, ANOMALY 표기), `tools/monster_catalog.py` (검증 라벨 `hp>max(ANOMALY/UNKNOWN)` 만 변경 — 재생성한 monster-catalog.json 은 이전과 바이트 동일, 회귀 없음), `analysis/catalog/monster-catalog-verify.json` (라벨), `WORK.md`.
