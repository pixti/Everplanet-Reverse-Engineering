# Quest Catalog — Data Catalog 4단계 (2026-09-30)

생성: `python tools/quest_catalog.py` (item_catalog.py, npc_catalog.py 뒤). 서버·fixture·원본 데이터·캡처 무변경.
기준: T1 QuestTable **2,337건** (T2 와 dttb 바이트 동일, 레코드 전체 동일). K QuestTable 은 2,349건 — T1 id 는 전부 K 에 있음 (K 제목은 참고용).

## 1. 결과물
| 파일 | 내용 |
|---|---|
| `analysis/catalog/quest-catalog.json` / `.csv` | 2,337 퀘스트: `raw` (b0–b45 원본) / npc (시작·보고) / chain (다음·선행) / requirements / missions / drops / accept·reward items / observed |
| `analysis/catalog/quest-field-definitions.json` | b0–b45 해석·상태·근거, 미션 kind 정의 |
| `analysis/catalog/quest-links.json` | NPC↔Quest, Quest↔Item (수락 지급·보상·b38·미션 대상·퀘스트 드롭), Quest↔Monster (처치 미션·드롭 출처), 퀘스트 체인 |
| `analysis/catalog/quest-catalog-verify.json` | 검증 결과 |
| 신규 입력 | `analysis/dttb-json/T2/QuestTable.json` |

## 2. 검증 — 전부 통과
| 항목 | 결과 |
|---|---|
| 행 수 / ID 중복 / JSON·CSV round-trip | 2,337 = QuestTable = CSV / 0 / 0·0 |
| T1 == T2 | 동일 |
| 구조 해석 실패 (b30 미션, b31 드롭, b26·b37·b38 아이템 목록, b19 선행 목록) | 0 |
| 참조 누락: 시작/보고 NPC ∉ NpcTable, 미션 대상 몬스터 ∉ MonsterTable, 미션·보상·드롭 아이템 ∉ ItemTable, 다음/선행 퀘스트 ∉ QuestTable | 전부 0 |
| 캡처 수락 NPC == b15 | T1 8/8, T2 3/4 (예외 = 퀘스트 64, b15 없는 알림형 수락) |
| 캡처 보고 NPC == b32 | T1 7/7 (요청 [0] 의 NPC), T2 2/3 (예외 = 3574, T2 요청 [0]=0 이라 "마지막 Hello" 로 대체한 NPC) |
| 보상 아이템 (b37) ⊂ PrQuestReport 아이템 | 3/3 |
| 수락 지급 (b26) ⊂ PrQuestAccept 아이템 | 1/1 |
| 미션 최종 진행 수 == b30 count | 5/5 (T1 18·20·21, T2 39 미션 0·1) |
| 퀘스트 드롭: 캡처 PdItemSpawn 직전 처치 몬스터 ∈ b31 출처 | **15/15** (231002100 ← 3010022 ×9, 231003000 ← 3010002 ×6) |
| b35 값이 같은 퀘스트 PrQuestReport 에 있음 | 7/7 |

## 3. QuestTable 필드
| 필드 | 채움 | 해석 | 상태 | 근거 |
|---|---|---|---|---|
| b0 | 2,337 | 제목 | LIKELY | K 한국어 제목 |
| b6 | 2,332 | 요약 텍스트 (`{n:NPC id}` 태그) | LIKELY | |
| b7 | 2,337 | [비트 플래그 256/768/2048…, 작은 수] | UNKNOWN | |
| b9 | 309 | 1–3 | UNKNOWN | exe 에 반복 enum (limitless/daily/weekly) 이 있으나 K 제목 "(반복)" 과 대응 안 됨 |
| b12 | 227 | QuestGroup | LIKELY (참조 CONFIRMED 227/227) | |
| **b14** | 987 | **다음 퀘스트** | **CONFIRMED** | 다음 퀘스트 존재 987/987 + 그 퀘스트의 b19 가 이 퀘스트를 포함 987/987 + T1-1 18→19, 20→22, 21→23 |
| **b15** | 2,001 | **시작 NPC** | **CONFIRMED** | T1 8/8 |
| b16 / b33 / b41 | ~2,300 | 시작 / 보고 / 완료 대사 | LIKELY | 텍스트 내용 |
| b17 | 2,240 | 레벨 조건 | LIKELY | 64: b17=10, T2 에서 레벨 10 도달 20 s 뒤 수락 |
| **b19** | 1,366 | **선행 퀘스트 목록** | **CONFIRMED** | b14 와 상호 일치 987/987; 형식 [n, int / u64 두 개 / hex] 전부 해석 |
| b21 | 171 | 직업 조건 (exe JobClass) | LIKELY | 64: [cadetMagician] ↔ K 제목 "마법사 전직 안내장" |
| **b26** | 628 | **수락 시 지급 아이템** | **CONFIRMED** | 20 → 231002000 |
| **b30** | 1,759 | **미션 목록** | **CONFIRMED** | 아래 4절 |
| **b31** | 330 | **퀘스트 드롭** | **CONFIRMED** | 15/15 |
| **b32** | 2,297 | **보고 NPC** | **CONFIRMED** | T1 7/7 |
| b34 | 1,807 | 1–80 | UNKNOWN | PrQuestReport 에 없음 |
| b35 | 1,672 | 보고 보상 값 (종류 미상) | LIKELY | PrQuestReport 에 (1, b35) 쌍으로 7/7. 경험치·돈 중 무엇인지 UNKNOWN |
| **b37** | 1,143 | **보상 아이템** | **CONFIRMED** | 18·17·93 PrQuestReport. 목록 형식 = NpcTable b9 와 같음 (mask, item, qty, extra). T2 39: 보고 요청 [2]=1 → b37 두 번째 아이템 지급 (선택 번호 LIKELY) |
| b38 | 99 | 아이템 목록 | UNKNOWN | 미관측 |
| b39 | 47 | [n, 17xxxxxx] | UNKNOWN | 해당 id 공간 테이블 없음 |
| b40 | 45 | 보상 칭호 | LIKELY (참조 CONFIRMED TitleTable 45/45) | |
| b42 | 40 | Pi* 스크립트 객체 | LIKELY (발동 시점 UNKNOWN) | |
| b5, b8, b10, b11, b13, b18, b20, b23–b25, b27, b28, b36, b43, b45 | | | UNKNOWN | |
| b1–b4, b22, b29, b44 | 0 | | ABSENT | |

## 4. 미션 (b30) 구조 — CONFIRMED
항목 = `[mask, kind, target (bit0), count (bit1), extra (bit2), text (bit3)]`, 2,337/2,337 정확히 해석.
| kind | 해석 | 상태 | 미션 수 | 근거 |
|---|---|---|---|---|
| 0 | 몬스터 처치 (target = MonsterTable id) | CONFIRMED | 181 | 대상 181/181 MonsterTable, 18: 3010001 ×3 → 진행 1→3 |
| 2 | 아이템 수집 (target = ItemTable id) | CONFIRMED | 1,324 | 대상 1,324/1,324 ItemTable, 21: 231002100 ×3 줍기마다 1→2→3 |
| 3 | 대상 없음 (스크립트·조사형, 텍스트로 설명) | LIKELY | 728 | 20: 아이템 231002000 의 스크립트 PiQuestAchieve(20) 로 진행 1 |
| 1 | 대상 = 작은 id (2051, 1568 …) | UNKNOWN | 13 | 참조 테이블 미확인 |
퀘스트당 미션 수: 1개 1,462 · 2개 163 · 3개 90 · 4개 32 · 5개 12. PdQuestUpdateMission = [quest, 미션 순번, ?, 이전 값, 새 값].

## 5. 분류 통계 (2,337)
- NPC: 시작 NPC 2,001 · 보고 NPC 2,297 · 둘 다 없음 39 · 시작=보고 1,458.
- 체인: 다음 퀘스트 987 · 선행 1,366 · 체인 351개 (가장 긴 체인 55단계: 3002 에서 시작, 31단계: 777, 29단계: 27).
- 레벨 조건 (b17) 2,240: 1–10 298 · 11–20 184 · 21–30 271 · 31–40 278 · 41–50 314 · 51–60 315 · 61–70 306 · 71–80 249 · 81–90 22 · 91–100 3.
- 아이템: 수락 지급 628 퀘스트 · 보상 1,143 · 퀘스트 드롭 330 (455 항목: 몬스터 출처 432, kind 1 출처 23) · b38 99 · 칭호 45.
- 직업 조건 171 · QuestGroup 227.

## 6. 캡처 연결 (17 퀘스트 CAPTURE_CONFIRMED, 2,320 NOT_OBSERVED)
| 퀘스트 | 관측 (T1) | | 퀘스트 | 관측 (T2) |
|---|---|---|---|---|
| 17 | 수락·보고 (T1-2) | | 1, 3575 | 진입 시 자동 PrQuestAccept |
| 18 | 수락·미션 3·보고 (T1-1, T1-2) | | 2, 3544, 5112 | 수락 |
| 19, 22 | 수락·보고 | | 39 | 수락·미션 8·보고 (선택 1) |
| 20 | 수락·미션 1 (아이템 스크립트)·보고 | | 64 | 알림형 수락 |
| 21 | 수락·미션 3 (줍기)·보고 | | 5111 | 보고 |
| 23 | 수락 | | 3574 | T1 수락 2 (NPC 미상) / T2 보고 |
| 93 | 수락·보고 (T1-2) | | | |

## 7. 이전 결과와의 관계
- NPC Catalog 의 퀘스트 연결 (b15/b32) 과 동일 판정. Item Catalog 의 QuestTable.b26/b37 CONFIRMED 와 동일.
- `dttb-schema.md` 8절 "b26/b37/b38 아이템 참조(보상/요구 추정)" → b26 수락 지급·b37 보상 CONFIRMED, b38 UNKNOWN 유지. "b12 QuestGroup id" 유지.
- 모순 없음.

## 8. 다음 (로드맵, 사용자 지정 순서)
1. Monster Catalog (MonsterTable ↔ 드롭·맵·전투; 이번에 b30 kind 0·b31 출처로 몬스터 181+432 참조 확보)
2. Skill Catalog (SkillTable ↔ Buff·Item b28·전투)
3. 카탈로그 간 교차 검증 (NPC↔Quest↔Item, Monster↔Item, Item↔Skill, Skill↔Buff, NPC↔Shop↔Item, Map↔NPC/Monster)
4. localhost 구현: NPC/Dialogue → Service → Shop → Quest → Map/Portal → Monster Spawn → Player State → Combat → Drop/EXP
