# NPC Catalog — Data Catalog 3단계 (2026-09-30)

생성: `python tools/npc_catalog.py` (Item Catalog 뒤에 실행, 입력 무수정). 서버 코드·fixture·원본 CHI/DTTB/BML·캡처 무변경.

## 0. ItemTable / NpcTable 건수 차이 — 원인 확인 (CONFIRMED)
| 데이터 | 경로 | ItemTable | NpcTable |
|---|---|---|---|
| K (한국 공식) | `extracted/official/GameDb/@kr` | **23,278** | **1,164** |
| T1 | `extracted/T1/GameDb/@th` | **22,943** | **1,154** |
| T2 | `extracted/T2/GameDb/@th` | 22,943 (T1 과 dttb 바이트 동일) | 1,154 (동일) |
- 23,278 / 1,164 는 2026-09-28 DTTB 분석 (WORK.md 1914·1939행, `dttb-schema.md`, `dttb-fields.md`) 이 **K 데이터**로 집계한 값. T1 과 섞인 것이 아니라 세트가 다름.
- 조치: `dttb-schema.md`·`dttb-fields.md` 에 "K 기준, T1/T2 건수는 …" 주석 추가 (기존 숫자는 수정하지 않음). T1 id 는 K 에 모두 존재 (Item 22,943/22,943, Npc 1,154/1,154). K 에만 있는 NPC 10개: 4080039, 4081190–4081198.
- 요청서의 "NpcTable 1,164건" 도 K 값 → 이번 카탈로그는 **T1 1,154건** 기준.

## 1. 결과물
| 파일 | 내용 |
|---|---|
| `analysis/catalog/npc-catalog.json` / `.csv` | 1,154 NPC: `raw` (b0–b13 원본) / 서비스 / 상점 요약 / 퀘스트 / `k_static_placements` (K_STATIC) / `capture_spawns` (CAPTURE_CONFIRMED) / 상호작용 / `capture_status` |
| `analysis/catalog/npc-field-definitions.json` | b0–b13 해석·상태·근거·통계 |
| `analysis/catalog/npc-services.json` | GameServiceType 52값: value/enum_name/source (**값 확인**) ↔ `meaning_capture_confirmed` (**의미 캡처 확인**) ↔ static_npcs / capture_npcs (**NPC 제공 여부**) 분리 |
| `analysis/catalog/npc-shop-links.json` | 171 상점: NPC → 항목(mask, item, qty, extra) → Item Catalog, `listed` vs `buy_observed` 분리 |
| `analysis/catalog/npc-quest-links.json` | 2,298 퀘스트: 시작 NPC(b15)·보고 NPC(b32)·수락 지급(b26)·보상(b37) + 캡처 관측 |
| `analysis/catalog/npc-catalog-verify.json` | 검증 결과 |
| 신규 입력 | `analysis/dttb-json/T2/NpcTable.json` (T2 디코드, 0 not clean) |

상태 구분: **STATIC_CONFIRMED** (T1 GameDb 에 존재) · **K_STATIC** (K 맵 파일의 배치 — T1 데이터 아님) · **CAPTURE_CONFIRMED** (T1/T2 캡처에서 봄) · **NOT_OBSERVED** (캡처에 없음 ≠ 게임에 없음). 필드 해석은 CONFIRMED / LIKELY / UNKNOWN.
`npc_id` (NpcTable 키, 예 4010003) 와 `instance` (맵 오브젝트 id, 예 0x70102001) 는 항상 다른 필드. instance → npc_id 는 캡처의 **PdNpcAppear 로만** 연결 (추정 없음).

## 2. 검증 — 전부 통과
| 항목 | 결과 |
|---|---|
| 행 수 (catalog / NpcTable / CSV) | 1,154 / 1,154 / 1,154 |
| NPC ID 중복 | 0 |
| JSON·CSV round-trip (b0–b13) | 불일치 0 / 0 |
| T1 NpcTable == T2 | 동일 |
| enum 변환 오류 / enum 범위 밖 서비스 값 | 0 / 없음 |
| b8·b9 구조 해석 실패 | 0 / 0 |
| 상점 목록 아이템 중 Item Catalog 에 없는 것 | 0 (1,709 종 전부 연결) |
| QuestTable 이 참조하는 NPC 중 NpcTable 에 없는 것 | 0 |
| 캡처 instance → npc_id 충돌 (같은 instance 에 다른 NPC) | 0 |
| 캡처 서비스 코드 ⊂ 그 NPC 의 b8 | 13 NPC 전부 (예외 0) |
| instance 규칙 (K 맵 MoNpc 순서 → 0x70000000\|map<<12\|순번) vs T1 캡처 | **50/50 일치** |
| b11 "start" 대사 == 캡처 PdNpcInteractResponse 대사 | **21/21 NPC 일치** |
| STATIC/CAPTURE/NOT_OBSERVED 구분 오류 | 0 (CAPTURE 인데 spawn 없음 0, NOT_OBSERVED 인데 spawn 있음 0, K 배치가 CAPTURE 로 표시 0) |
| 기존 문서와 모순 | 없음. `dttb-schema.md` 8절 "Npc.b9 아이템 목록(상점 추정)" → CONFIRMED 로 강화, "b11 대화(키 start)" → CONFIRMED |

## 3. NpcTable 구조 (T1 1,154건)
| 필드 | 채움 | 형 | 해석 | 상태 | 근거 |
|---|---|---|---|---|---|
| id | 1,154 | u32 | NPC ID | CONFIRMED | 기본 키, PdNpcAppear [1] 과 일치 |
| b0 | 1,142 | str | 이름 | LIKELY | K 같은 id 에 한국어 이름 |
| b1 | 931 | str | 직함 | LIKELY | K 직함 (무기 상인·방어구 상인·잡화상인) 이 b8 서비스와 맞음 |
| b4 | 14 | str "a" | | UNKNOWN | ItemTable b5 와 같은 형태 |
| b5 | 298 | int | 다른 NPC 참조 | 참조 CONFIRMED (298/298 NpcTable id) / 의미 UNKNOWN | |
| b6 / b7 / b10 | 40 / 44 / 23 | int | | UNKNOWN | |
| **b8** | 370 | list | **서비스 목록 (GameServiceType)** | **CONFIRMED** | 캡처 서비스 13 NPC·17 쌍 전부 b8 안. 형식 3종: `[1, code]` · `[2, u64 = 두 u32]` · `[n, u32 LE hex 문자열]` — 전부 분해 성공 |
| **b9** | 171 | list | **상점 판매 목록** | **CONFIRMED** (아이템) | 4010003: T1-1 구매 203010001, localhost 구매 요청 203020001 모두 목록 안. 항목 = [mask, item(bit0), qty(bit1), extra(bit2·bit3·bit4·bit5)] |
| b11 | 1,153 | list | 대화 스크립트 (키 "start" 다음 대사) | **CONFIRMED** | 21/21 NPC 가 캡처 Response 대사와 동일 |
| b12 | 26 | list | 추가 대화 키 ("Q1", "done", "GiveLvItem") | LIKELY | |
| b13 | 1,154 | list | (일부에 말풍선 같은 문장 + 150000·60000 같은 수) | UNKNOWN | |
| b2, b3 | 0 | | | ABSENT | T1 데이터에 없음 |

### 3.1 상점 목록 b9 세부
- 171 NPC · 5,545 항목 · 아이템 1,709 종 (전부 Item Catalog 연결).
- mask 분포: 5 (item+bit2) 3,927 · 1 (item) 1,017 · 3 (item+qty) 543 · 9·13·33·57·27·17·25 소수.
- qty (bit1) = **판매 묶음 수 LIKELY**: 4010003 의 203010001 qty 5 ↔ T1-1·T2 구매 요청 수량 5; 4010003 의 203020001 은 qty 없음 ↔ localhost 요청 수량 1. (3건 일치, 코드 미확인)
- bit2 이후 extra (장비 상점의 `[20, 30, 2]` 등) = UNKNOWN.
- 상점 서비스(02–08) 없이 b9 만 있는 NPC 5명 — 목록 존재 ≠ 상점 제공.
- **실제 구매 관측**: 4010003 × 203010001 (T1-1), 4010031 × 203010001 (T2-C) 두 건뿐. 나머지 5,543 항목은 `buy_observed = NOT_OBSERVED`.

## 4. NPC ID 구조
`4 0X YYYY` — 그룹 (id // 10000): 400 (41) · 401 (50) · 402 (114) · 403 (162) · 404 (162) · 405 (147) · 406 (181) · 407 (59) · 408 (227) · 499 (11).
- 기존 규칙 "type × 1,000,000 + serial" (dttb-schema.md 3절, SUSPECTED) 과 모순 없음 (전부 4,000,000–4,999,999).
- **그룹 40X 의 X 와 K 맵 배치의 행성(MapGroup n1–n8) 이 대응** — LIKELY: 401 → n1 40/43, 402 → n2 84/90, 403 → n3 109/112, 404 → n4 105/105, 405 → n5 95/97, 406 → n6 129/129, 407 → n7 55 (+ 그룹 255 29), 408 → n8 54 (+ 여러 행성). 400 = 우체통·금고·밭 등 기능 오브젝트, 499 = 배치 없음 (K 이름 땡캉·엔클립스 매니저 등). 그룹 의미를 정의한 데이터는 없음 → LIKELY/UNKNOWN.

## 5. GameServiceType ↔ NPC
값·이름은 exe 배열 (CONFIRMED, 52값). **의미를 캡처로 확인한 코드 7개**: 0x02 shopGeneral, 0x09 transport, 0x0E postBox, 0x10 findGuild, 0x16 guildNewbieJoin, 0x21 repair, 0x33 openMonsterCardBook.
b8 에 쓰인 코드 47종 — 제공 NPC 수 상위: 0x2C event 123 · 0x08 shopCoin 56 · 0x02 shopGeneral 49 · 0x21 repair 30 · 0x05 shopIngredient 28 · 0x09 transport 23 · 0x03 shopArms 16 · 0x04 shopArmor 13 · 0x26 professionCooking 11 …
캡처로 "이 NPC 가 이 서비스를 연다" 가 확인된 코드: 0x02 (4 NPC), 0x03 (2), 0x04 (2), 0x09 (1), 0x0E (1), 0x10 (1), 0x16 (1), 0x21 (4), 0x26 (1), 0x33 (1). 0x03·0x04·0x26 은 창만 열어 **의미는 enum 이름뿐** (meaning_capture_confirmed = false).

## 6. Quest ↔ NPC
2,298 퀘스트에 NPC 연결 (시작 b15 2,001 · 보고 b32 2,297). 수락 지급 b26·보상 b37 은 Item Catalog 연결.
캡처 관측 (npc-quest-links.json):
| 퀘스트 | b15 시작 | b32 보고 | 수락 관측 | 보고 관측 |
|---|---|---|---|---|
| 17 | 4010001 | 4010002 | T1 4010001 ✓ | T1 4010002 ✓ |
| 18 | 4010041 | 4010041 | T1 ✓ | T1 ✓ |
| 19 | 4010041 | 4010004 | T1 ✓ | T1 ✓ |
| 20 | 4010004 | 4010004 | T1 ✓ | T1 ✓ |
| 21 | 4010003 | 4010003 | T1 ✓ | T1 ✓ |
| 22 | 4010004 | 4010003 | T1 ✓ | T1 ✓ |
| 23 | 4010003 | 4010003 | T1 ✓ | – |
| 93 | 4010001 | 4010002 | T1 ✓ | T1 ✓ |
| 2, 39, 3544, 5111, 5112 | | | T2 ✓ | T2 ✓ |
T1 관측 **15/15 일치** (NPC 를 알 수 있는 T1 수락 8 + 보고 7; T1-2 의 3574 수락 2건은 직전 Hello 가 없어 NPC 미상 → 비교 제외) → b15 = 시작 NPC, b32 = 보고 NPC **CONFIRMED**.
불일치로 보이는 2건 (모순 아님, instance 출처가 약함): 퀘스트 64 (b15 없음 = NPC 없는 알림형 수락, t2-action-mapping 3절) 와 3574 (T2 PqQuestReport [0]=0 → "마지막 Hello" 로 대체한 instance). 카탈로그에는 `instance_source` 와 함께 그대로 기록.

## 7. 캡처 NPC (T1-1 … T1-4, T2)
- CAPTURE_CONFIRMED 47 NPC (T1 spawn 51 instance, T2 28 instance) / NOT_OBSERVED 1,107.
- T1 맵별 spawn 수 vs K 맵 파일 MoNpc 수: 257 3/3 · 258 3/3 · 259 12/12 · 260 5/5 · 261 4/4 · 262 4/4 · **263 20/19** — 0x70107045 (4010051 모코 몬스터 연구가, 순번 0x45) 는 K 맵 파일에 없음 (T1·T2 캡처 모두에 있음; 동적 배치 여부 UNKNOWN).
- **좌표**: 캡처 PdNpcAppear x,y = round(K 맵 MoNpc pos × 4) — 50/50 (±1). K 맵과 T1 맵 배치가 같다는 강한 근거이나 T1 맵 파일은 미추출 → K_STATIC 로만 표기.
- map id = MapGroup 번호 × 256 + Map id (T1 MapDb): 257 n1:1 Bonerium Observatory, 258 n1:2 Modest Labour camp (A2), 259 n1:3 Working Camp (T1), 263 n1:7 Evergreen Pier (T2).

## 8. 259 NPC 특별 검증 (T1-4)
| instance | npc_id (K 이름) | map | 캡처 좌표 / K 좌표 | Response | b8 서비스 (정적) | 캡처 서비스 | 상점 목록 | 퀘스트 | 캡처 출처 |
|---|---|---|---|---|---|---|---|---|---|
| 0x70103001 | 4010018 스미스 (무기 상인) | 259 `Map/Evergreen/T1` | (473, 207) / (118.27, 51.77) ×4 | 확보 (b11 일치) | 0x03 shopArms, 0x21 repair | 0x03, 0x21 | 7 (무딘 검·마가목 지팡이·마가목 궁 … mask 5) | 없음 | T1-2, T1-3, T1-4 spawn; T1-4 Hello/Response/Service ×2 |
| 0x70103008 | 4010037 프리베트 (수습 요리사) | 259 | (476, 265) / (119.12, 66.24) | 확보 | 0x26 professionCooking, 0x02 shopGeneral | 0x26, 0x02 | 8 (후추·버터·소금 …, qty 5 항목 포함) | 없음 | 동일 |
| 0x70103009 | 4010019 블레니 (방어구 상인) | 259 | (389, 270) / (97.20, 67.38) | 확보 | 0x04 shopArmor, 0x21 repair | 0x04, 0x21 | 28 (수습 갑옷·여행자 로브 … mask 5) | 없음 | 동일 |
| 0x7010300A | 4010042 보로 (잡화상인) | 259 | (424, 273) / (106.09, 68.13) | 확보 | 0x02 shopGeneral | 0x02 | 9 (배추 샐러드·물약 I … 전부 qty 5) | 없음 | 동일 (Hello/Response/Service ×1) |
네 NPC 모두: 정적 (NpcTable b8/b9/b11) = STATIC_CONFIRMED, spawn·대화·서비스 창 = CAPTURE_CONFIRMED, **구매/판매 = NOT_OBSERVED** (T1-4 에서 259 상점 거래 없음).

## 9. 상태 요약
- **CONFIRMED**: b8 서비스 목록, b9 상점 목록(아이템), b11 대화 대사, QuestTable b15/b32 (NPC), instance 규칙 (K 맵 순서 기준 50/50), map id 규칙, 캡처 좌표 = K 좌표 × 4, 서비스 코드 7개 의미.
- **LIKELY**: b0 이름, b1 직함, b12 추가 대화 키, b9 qty = 판매 묶음, NPC ID 그룹 = 행성.
- **UNKNOWN**: b4, b5 의미, b6, b7, b10, b13, b9 extra, 서비스 0x03/0x04/0x26 등 창 이후 동작, 0x70107045 가 K 맵에 없는 이유.
- **NOT_OBSERVED**: 1,107 NPC 의 spawn, 5,543 상점 항목의 구매, 대부분 퀘스트의 수락/보고.

## 10. 다음 구현 단계에서 쓸 수 있는 것 (이번엔 구현 안 함)
259 NPC 4명: Response 원본 (T1-4), 서비스 창 원본 (PdInvokeGameService), 상점 목록 (b9) 은 있으나 **259 상점의 구매/판매 응답 원본은 없음** → 거래 재생에는 추가 캡처 필요.
