# K 클라 DTTB 테이블 — 의미 모르는 필드 전수 목록

생성: `python tools/field_inventory.py` (입력 analysis/dttb-json = K 데이터). 상세 = `analysis/catalog/field-inventory.json`.

- 상태: CONFIRMED / LIKELY = 의미 확인·추정, **UNKNOWN = 값은 있는데 의미 모름**, EMPTY = K 데이터에 값 0건 (조사 불필요)
- 의미 출처: 기존 *-field-definitions.json (09-30) + 이후 localhost 코드·문서에서 확인된 것 (tools/field_inventory.py REGISTRY)
- "자동 힌트"는 값 모양으로 본 추정(SUSPECTED)일 뿐 — 확정은 클라 역직렬화 코드(dttb-schema.md 2장 deser VA)·사용처 분석 필요
- 필드 이름은 DTTB 바이너리에 없지만, 클라에 같은 테이블의 **XML 로더**가 남아 있어 속성 이름 → 구조체 오프셋을 얻을 수 있음.
  DTTB 리더(Unicorn 실행)의 bN 오프셋과 같으면 이름 확정 → `tools/dttb_field_names.py` → `analysis/catalog/dttb-field-names.json`

## 0. 핵심 발견 (2026-10-10)

- 이름 복원 전 UNKNOWN 173 → 복원·구조 해석 후 **8** (아래 2장). 나머지는 이름은 있으나 enum 값 의미 미해독 (3장).
- 독립 근거 일치로 방법 검증: ItemTable b52 = maxDurability, b53 = defaultPrice (기존 내구도·상점가 분석과 같음), b38 = requiredLevel (기존 장착 검사 +0x90), MonsterTable b21/b22 = defaultMoveSpeed/combatMoveSpeed (기존 걷기/달리기 속도), b11 = isHostile (기존 선공).
- localhost 코드와 어긋난 해석 2건 (동작은 현재 데이터에서 같음):
  - BreakableTable b2 = statPreset (값 hardBreakable/breakable/little = 전투 프리셋 이름), b3 = isShowDamage, **b4 = isDeathless** — 서버는 "hardBreakable + b3" 을 안 부서짐으로 처리 중. 원본 의미대로면 안 부서짐 = b4 (현재 데이터는 샌드백 2종만 b3=b4=1 이라 결과 동일).
  - ReactorTable b3 = isStationary (고정형) — 서버는 이 값으로 맵 안 순번(ordinal)을 매김. 순번 규칙 근거 재확인 필요.
- T3 패치노트 관련 데이터 위치: 세트 효과 = ItemSetTable b0(세트 능력치)·b2(구성품)·b3(단계), 버프 해제/교체 = BuffTable b1 rid·b2 gid·b3 glevel·b11 maxStackAmount·b15 isNotDetach·b18 nextBuffId·b19 nextBuffAttachAfter, 반사 = BuffTable b22, 몬스터 기절 면역 = MonsterTable b19 isNoStunImmobilize, 퀘스트 반복 = QuestTable b9 repeatableType·b10 repeatCount·b11 acceptableDay, 배타 퀘스트 = b20.

## 1. 테이블별 요약

| 우선 | 테이블 | 레코드 | 필드 | CONFIRMED | LIKELY | **UNKNOWN** | EMPTY |
|---|---|---|---|---|---|---|---|
| 1 | BuffTable | 4636 | 26 | 17 | 7 | **2** | 0 |
| 1 | ItemTable | 23278 | 65 | 28 | 36 | **1** | 0 |
| 1 | MonsterTable | 1711 | 29 | 20 | 9 | **0** | 0 |
| 1 | QuestTable | 2349 | 39 | 28 | 11 | **0** | 0 |
| 1 | SkillTable | 4489 | 16 | 11 | 4 | **1** | 0 |
| 2 | AchvTable | 533 | 14 | 11 | 3 | **0** | 0 |
| 2 | ItemSetTable | 680 | 5 | 1 | 4 | **0** | 0 |
| 2 | ItemStatPresetTable | 530 | 9 | 3 | 3 | **3** | 0 |
| 2 | NpcTable | 1164 | 12 | 8 | 4 | **0** | 0 |
| 2 | ReactorTable | 2861 | 8 | 6 | 2 | **0** | 0 |
| 2 | RecipeTable | 1275 | 11 | 8 | 3 | **0** | 0 |
| 3 | BingoTable | 22 | 4 | 1 | 3 | **0** | 0 |
| 3 | BreakableTable | 98 | 9 | 8 | 1 | **0** | 0 |
| 3 | EventSpaceTable | 225 | 3 | 3 | 0 | **0** | 0 |
| 3 | GeneralScriptTable | 45 | 2 | 2 | 0 | **0** | 0 |
| 3 | GuardianTable | 20 | 3 | 1 | 2 | **0** | 0 |
| 3 | QuestGroupTable | 28 | 3 | 3 | 0 | **0** | 0 |
| 3 | RegionTable | 733 | 6 | 5 | 0 | **1** | 0 |
| 3 | TitleTable | 305 | 6 | 5 | 1 | **0** | 0 |
| 3 | VehicleTable | 152 | 4 | 4 | 0 | **0** | 0 |
| 4 | CoupleTable | 1 | 3 | 1 | 2 | **0** | 0 |
| 4 | MapRegenRateTable | 0 | 0 | 0 | 0 | **0** | 0 |
| | **합계** | | 277 | 174 | 95 | **8** | 0 |

우선 = localhost 기능 영향 (1 전투·성장 핵심, 2 콘텐츠, 3 부가, 4 거의 무관).

## 2. UNKNOWN 필드 상세 (우선순위 순)

### BuffTable (UNKNOWN 2 / 26)

| 필드 | 채움 | 종류 | 서로 다른 값 | 자동 힌트 | 예시 |
|---|---|---|---|---|---|
| b16 | 3718 (80%) | list 3718 | 77 | - | `[4, "04000000080000002000000040000000"]` · `[1, 2]` |
| b26 | 32 (1%) | list 32 | 8 | - | `[1, 1050253722]` · `[1, 1067282596]` |

### ItemTable (UNKNOWN 1 / 65)

| 필드 | 채움 | 종류 | 서로 다른 값 | 자동 힌트 | 예시 |
|---|---|---|---|---|---|
| b42 | 410 (2%) | list 410 | 26 | - | `[1, 39]` · `[2, 146028888082]` |

### SkillTable (UNKNOWN 1 / 16)

| 필드 | 채움 | 종류 | 서로 다른 값 | 자동 힌트 | 예시 |
|---|---|---|---|---|---|
| b14 | 480 (11%) | list 480 | 1 | - | `[1, 1]` |

### ItemStatPresetTable (UNKNOWN 3 / 9)

| 필드 | 채움 | 종류 | 서로 다른 값 | 자동 힌트 | 예시 |
|---|---|---|---|---|---|
| b10 | 14 (3%) | list 14 | 12 | - | `[15, 17179869185, 5, "000000006400000082000000a0000000be000000", 1051260355, 21, "01020...` · `[15, 17179869185, 5, "0000000064000000780000008c000000a0000000", 1054951342, 21, "01020...` |
| b8 | 8 (2%) | list 8 | 4 | - | `[1, 1]` · `[1, 2]` |
| b9 | 8 (2%) | list 8 | 4 | - | `[8, 1446519769708168449]` · `[4, 202049026]` |

### RegionTable (UNKNOWN 1 / 6)

| 필드 | 채움 | 종류 | 서로 다른 값 | 자동 힌트 | 예시 |
|---|---|---|---|---|---|
| b7 | 733 (100%) | list 733 | 246 | - | `[0, 7, "01020000010300000104000012050000120600000407000001080000"]` · `[0, 43, "030100000601000007010000010200000202000003020000040200000502000006020000080200...` |

## 3. 이름은 확인, 값(enum) 의미는 미확인

속성 이름은 클라 원본으로 확정됐지만 숫자 값이 무엇을 뜻하는지 아직 모르는 열거형 필드. exe 의 enum 이름 배열(item-enums.json 방식)로 풀 수 있는 후보.

| 테이블 | 필드 | 속성명 | 값 분포 |
|---|---|---|---|
| BuffTable | b9 | castership | 1×4 |
| BuffTable | b10 | elementalType | 1×15, 2×525, 3×162, 4×339, 5×7, 6×95 |
| BuffTable | b17 | type | 1×22, 2×32, 3×5, 5×185, 6×8, 7×140, 8×281, 9×1050, 10×1, 11×156, 12×5, 13×104, 14×64, 15×20 … |
| ItemTable | b6 | elementalType | 2×1 |
| ItemTable | b47 | stoneGrade | -1×431, 1×35, 2×35, 3×35, 4×35, 5×35, 6×35, 7×35, 8×50, 9×50, 10×50, 11×20, 12×20, 13×20 |
| ItemTable | b58 | usableZoneType | 1×4, 3×81, 4×10, 8×20, 16×2, 32×4, 35×1, 39×1, 64×3, 131×22, 135×108, 199×91 |
| ItemTable | b59 | partyUseType | 1×4, 2×1 |
| ItemTable | b60 | temporaryZoneType | 1×2, 2×7 |
| ItemTable | b62 | autoUseType | 1×1, 2×1 |
| MonsterTable | b5 | baseRank | 4×110, 5×122 |
| MonsterTable | b6 | elementalType | 6×1 |
| MonsterTable | b26 | unitMaterial | 1×598, 2×120, 3×104, 4×138, 5×198, 6×150, 7×61 |
| QuestTable | b9 | repeatableType | 1×96, 2×197, 3×18 |
| QuestTable | b23 | requiredProfessionType | 1×5, 2×4, 3×4, 4×4, 5×4, 7×4, 8×4, 9×3 |
| QuestTable | b24 | requiredProfessionGrade | 1×16, 2×16 |
| SkillTable | b9 | elementalType | 1×6, 2×127, 3×31, 4×39, 5×37, 6×23 |
| SkillTable | b13 | targetFaction | 1×3 |
| SkillTable | b15 | specialUsage | 1×9 |
| ItemStatPresetTable | b3 | grade | 2×183, 3×139, 4×142, 5×64, 6×2 |
| ItemStatPresetTable | b4 | bindType | 2×7, 3×505 |
| NpcTable | b6 | interactMsgType | 1×35, 2×3, 4×2 |
| RecipeTable | b6 | grade | 1×225, 2×699, 3×214 |
| RecipeTable | b7 | professionType | 2×13, 3×294, 4×130, 5×107, 7×349, 8×373 |
| TitleTable | b2 | grade | 2×39, 3×52 |

## 4. 의미가 있는 필드 (전체)

클라 원본 속성명 = 클라이언트 XML 로더의 속성 이름이 DTTB 리더와 같은 구조체 오프셋에 저장됨 (tools/dttb_field_names.py, CONFIRMED) / L = 순서 추정.

| 테이블 | 필드 | 클라 원본 속성명 | 의미 (해석) | 상태 | 출처 |
|---|---|---|---|---|---|
| AchvTable | b0 | name |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x4) |
| AchvTable | b1 | desc |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x8) |
| AchvTable | b2 | devNoTranCc |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0xc) |
| AchvTable | b3 | score |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x10) |
| AchvTable | b4 | isSubAchv |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x14) |
| AchvTable | b5 | reqAchvId |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x18) |
| AchvTable | b6 | mapGroupId |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x1c) |
| AchvTable | b7 | recommendMapGroupId |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x20) |
| AchvTable | b8 | recommendLevel |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x24) |
| AchvTable | b9 |  | 달성 조건 목록 (dungeonClear 등 조건 문자열 + 대상 id) | LIKELY | 데이터 구조 |
| AchvTable | b10 |  | 보상 아이템 [n, (개수, 아이템)..] | LIKELY | 데이터 구조 |
| AchvTable | b11 |  | 보상 칭호 [1, TitleTable id, ?] | LIKELY | TitleTable 참조 203/203 |
| AchvTable | b12 | flagIdx |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x58) |
| AchvTable | b13 | isDuplicateInBingo |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x5a) |
| BingoTable | b0 | squareSize |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x8) |
| BingoTable | b1 |  | 빙고 칸 업적 id 목록 (25칸) | LIKELY | AchvTable 참조 398 |
| BingoTable | b2 |  | 줄 완성 보상 아이템 | LIKELY | 데이터 구조 |
| BingoTable | b3 |  | 빙고 수별 보상 아이템 | LIKELY | 데이터 구조 |
| BreakableTable | b0 | name | 이름 | LIKELY | ep_server 로그 표기 |
| BreakableTable | b2 | statPreset |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0xc) |
| BreakableTable | b3 | isShowDamage |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x10) |
| BreakableTable | b4 | isDeathless |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x11) |
| BreakableTable | b5 | modelPath |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x14) |
| BreakableTable | b6 | hitSound |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x18) |
| BreakableTable | b7 | breakVisual |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x1c) |
| BreakableTable | b8 | breakSound |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x20) |
| BreakableTable | b9 |  | 파괴 결과 [n,(flags,pb/1048576,[actions])..] | CONFIRMED | world_state.breakable_outcomes, T1 100/100 |
| BuffTable | b0 |  | ID 복사 (모든 행 값 = id) | CONFIRMED | 데이터 4636/4636 |
| BuffTable | b1 | rid | 버프 그룹 (같은 그룹 교체) | LIKELY | ep_server._buff_on |
| BuffTable | b2 | gid |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x8) |
| BuffTable | b3 | glevel |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0xc) |
| BuffTable | b4 | name | 이름 | CONFIRMED | world_state.region_info |
| BuffTable | b5 | desc | 설명 문구 | CONFIRMED | world_state.region_info |
| BuffTable | b7 | devNoTranCc |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x1c) |
| BuffTable | b8 | level |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x20) |
| BuffTable | b9 | castership |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x24) |
| BuffTable | b10 | elementalType |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x28) |
| BuffTable | b11 | maxStackAmount |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x2c) |
| BuffTable | b12 | duration | 지속 시간 ms | CONFIRMED | T1 버프 만료, ep_server |
| BuffTable | b13 | interval | 틱 주기 ms | CONFIRMED | features/region-debuff.md |
| BuffTable | b14 | isHideIcon |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x38) |
| BuffTable | b15 | isNotDetach |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x39) |
| BuffTable | b17 | type |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x50) |
| BuffTable | b18 | nextBuffId |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x54) |
| BuffTable | b19 | nextBuffAttachAfter |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x58) |
| BuffTable | b20 |  | 능력치 변경 목록 statMod [n,(종류,스탯,?,f32)..] — 설명문 {statMod:0:x1} 이 참조 | LIKELY | 데이터 구조 + b5 설명 치환자 |
| BuffTable | b21 |  | 효과 목록 (b21[1]=17 HP/MP 회복, [2] 1 HP 2 MP, [3] f32 양) — 나머지 효과 종류 UNKNOWN | LIKELY | world_state.buff_tick, region-debuff |
| BuffTable | b22 |  | 피해 반사 [9,-1,f32 비율] (피해 반사·화염 보호막·방패 버프만) | LIKELY | 버프 이름 대조 + XML 하위 로더 reflectRatio/reflectDamage |
| BuffTable | b23 |  | 확률 부착 버프 [3, 확률/1048576, 버프 id] (정의·신궁·극기) | LIKELY | XML 하위 로더 buffProb/buffId + 데이터 |
| BuffTable | b24 |  | 시각·소리 효과 목록 (Fx/Sound 경로, f32 크기) | LIKELY | 데이터 구조 |
| BuffTable | b25 |  | 연결 대상 id (탈것 24xxxxxx · 아이템 · 가디언) | LIKELY | ID 참조 대조 (인력거 타기 → 24000001) |
| CoupleTable | b0 | name |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x4) |
| CoupleTable | b2 |  | 단계 기준값 u32 목록 (10000/500000/1000000/2000000/5000000) | LIKELY | hex 해독 |
| CoupleTable | b3 | endPlayTimeForRewardXpMoney (첫 칸만) | 커플 칭호 + 능력치 [7, 칭호 id, ..] | LIKELY | TitleTable 19002001 참조 |
| EventSpaceTable | b0 | name | 이름 | CONFIRMED | world_state.region_info |
| EventSpaceTable | b3 |  | 진입 액션 (PiBuffAttach 등) | CONFIRMED | features/region-debuff.md |
| EventSpaceTable | b4 |  | 이탈 액션 | CONFIRMED | features/region-debuff.md |
| GeneralScriptTable | b0 |  | 스크립트 이름 (설명) | CONFIRMED | 데이터 |
| GeneralScriptTable | b1 |  | 스크립트 액션 (PiReactorCall/PiQuestFilter/..) | CONFIRMED | 데이터 (리액터 상태머신과 같은 Pi* 객체) |
| GuardianTable | b0 | name |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x4) |
| GuardianTable | b1 | modelPath (첫 칸만) | [modelPath, posOffset f32×3] | LIKELY | XML modelPath@0x8 + posOffset@0xc |
| GuardianTable | b2 |  | [n, 스킬 u64, 주기 ms 2000] | LIKELY | 데이터 구조 |
| ItemSetTable | b0 | name (첫 칸만) | 세트 이름 + (값 있으면) 세트 능력치 [이름, n, (스탯,0,f32)..] | LIKELY | XML name + 데이터 (명품 세트 74~78/4/5) |
| ItemSetTable | b1 |  | 세트 효과 이펙트 [?, Fx 경로, 부착 노드] | LIKELY | 데이터 구조 |
| ItemSetTable | b2 |  | 세트 구성 아이템 id 목록 (u32 hex) | CONFIRMED | 용맹한 독수리 세트 → 상의·하의·신발·모자·장갑 |
| ItemSetTable | b3 |  | [n, ?, 필요 개수] 세트 단계 (1,1,2 / 1,1,3 ..) — 세부 UNKNOWN | LIKELY | 데이터 분포 |
| ItemSetTable | b4 |  | 서비스 국가 목록 [n, "kr", "jp"..] | LIKELY | 데이터 |
| ItemStatPresetTable | b0 | name |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x4) |
| ItemStatPresetTable | b3 | grade | 스탯 프리셋 값 목록 | LIKELY | inventory.py presets |
| ItemStatPresetTable | b4 | bindType |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x14) |
| ItemStatPresetTable | b5 | minLevel (첫 칸만) | 능력치 목록 [n,(스탯,0,f32)..,..] | LIKELY | 데이터 구조 (XML minLevel 첫 칸) |
| ItemStatPresetTable | b6 | widReason |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x30) |
| ItemStatPresetTable | b7 |  | 적용 아이템 분류 목록 (u32 hex = ItemClass 값) | LIKELY | 값 16~57 = b45 itemClass 범위 |
| ItemTable | b0 | name |  | LIKELY | item-field-definitions.json |
| ItemTable | b1 | description |  | LIKELY | item-field-definitions.json |
| ItemTable | b2 | visualLinkId | resource_source_item | LIKELY | item-field-definitions.json |
| ItemTable | b3 | attrCapsuleFx |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x10) |
| ItemTable | b5 | devNoTranCc |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x18) |
| ItemTable | b6 | elementalType |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x1c) |
| ItemTable | b7 | maxPossessCount |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x20) |
| ItemTable | b8 | maxStackCount | max_stack | LIKELY | item-field-definitions.json |
| ItemTable | b9 | bindType | bind_type | LIKELY | item-field-definitions.json |
| ItemTable | b11 | weaponBlurSfxId |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x30) |
| ItemTable | b12 | weaponLength |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x34) |
| ItemTable | b13 | itemPowerDamage |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x38) |
| ItemTable | b15 | isShownAsQuestItem |  | CONFIRMED | item-field-definitions.json |
| ItemTable | b16 | isWithdrawableQuestItem |  | CONFIRMED | item-field-definitions.json |
| ItemTable | b17 | isInalienable |  | CONFIRMED | item-field-definitions.json |
| ItemTable | b18 | isReusable |  | CONFIRMED | item-field-definitions.json |
| ItemTable | b19 | isOverlayEquip | 장착 관련 bool 플래그 | LIKELY | inventory.equip_info |
| ItemTable | b20 | isNoRndStat |  | CONFIRMED | item-field-definitions.json |
| ItemTable | b21 | isWorldDrop |  | CONFIRMED | item-field-definitions.json |
| ItemTable | b22 | isForceIssuedSn |  | CONFIRMED | item-field-definitions.json |
| ItemTable | b23 | isCashItem |  | CONFIRMED | item-field-definitions.json |
| ItemTable | b24 | isOverlayDecomposable |  | CONFIRMED | item-field-definitions.json |
| ItemTable | b25 | isNotExtenderble |  | CONFIRMED | item-field-definitions.json |
| ItemTable | b26 | isActiveInQuickSlot |  | CONFIRMED | item-field-definitions.json |
| ItemTable | b27 | isPoloItem |  | CONFIRMED | item-field-definitions.json |
| ItemTable | b28 | sclass | 사용 스킬 | CONFIRMED | inventory.item_use |
| ItemTable | b29 | slevel | use_skill_level | LIKELY | item-field-definitions.json |
| ItemTable | b30 | useDuration | 사용 시전 ms | CONFIRMED | inventory.item_use |
| ItemTable | b31 | useText | use_action_label | LIKELY | item-field-definitions.json |
| ItemTable | b32 |  | 사용 스크립트 (PiRandomItemGive 등) | CONFIRMED | inventory.item_use, K 644종 |
| ItemTable | b33 |  | equip_buff_attach | LIKELY | item-field-definitions.json |
| ItemTable | b34 |  | equip_buff_detach | LIKELY | item-field-definitions.json |
| ItemTable | b35 | useDescription | use_description | LIKELY | item-field-definitions.json |
| ItemTable | b36 | useSfx |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x88) |
| ItemTable | b37 | successProbability (L) |  | LIKELY | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x8c) |
| ItemTable | b38 | requiredLevel | 요구 레벨 | LIKELY | T3 목록 라벨 23,278/23,278 + 장착 검사 사용 (t3-itemcode-compare.md) |
| ItemTable | b39 | limitedLevel |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x94) |
| ItemTable | b40 |  | 착용 가능 직업 비트열 [?, hex] | LIKELY | inventory.equip_info |
| ItemTable | b41 | requiredGender | gender_restriction | LIKELY | item-field-definitions.json |
| ItemTable | b43 | armorMaterial | armor_material | CONFIRMED | item-field-definitions.json |
| ItemTable | b44 | level | 아이템 레벨 | LIKELY | T3 목록 라벨 23,278/23,278 |
| ItemTable | b45 | itemClass | item_class | CONFIRMED | item-field-definitions.json |
| ItemTable | b46 | grade |  | LIKELY | item-field-definitions.json |
| ItemTable | b47 | stoneGrade |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0xcc) |
| ItemTable | b48 | sfxType | enum_e7b828_12 | LIKELY | item-field-definitions.json |
| ItemTable | b49 |  | stat_list_a | LIKELY | item-field-definitions.json |
| ItemTable | b50 |  | stat_list_b | LIKELY | item-field-definitions.json |
| ItemTable | b51 | slevelBonus | skill_u64 | LIKELY | item-field-definitions.json |
| ItemTable | b52 | maxDurability (L) | max_durability | LIKELY | item-field-definitions.json |
| ItemTable | b53 | defaultPrice (L) | shop_price_unit | CONFIRMED | item-field-definitions.json |
| ItemTable | b54 | coinPrice (L) |  | LIKELY | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x104) |
| ItemTable | b55 | gemSocketCountRange (L) |  | LIKELY | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x10c) |
| ItemTable | b56 | isNotGemSocketExtendable (L) |  | LIKELY | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x114) |
| ItemTable | b57 | reqHordeSkillPoint (L) |  | LIKELY | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x118) |
| ItemTable | b58 | usableZoneType (L) |  | LIKELY | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x11c) |
| ItemTable | b59 | partyUseType (L) |  | LIKELY | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x11d) |
| ItemTable | b60 | temporaryZoneType (L) |  | LIKELY | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x11e) |
| ItemTable | b61 | enhanceLevelLimit (L) |  | LIKELY | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x11f) |
| ItemTable | b62 | autoUseType (L) |  | LIKELY | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x125) |
| ItemTable | b63 | iParam (L) |  | LIKELY | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x128) |
| ItemTable | b64 | fParam (L) |  | LIKELY | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x12c) |
| ItemTable | b65 | isManualPricedEquip (L) |  | LIKELY | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x130) |
| ItemTable | b67 |  | 장비 발동 스킬 [7, n, 스킬 u64, 확률/1048576] (얼어붙은 귀걸이 3%) | LIKELY | 데이터 구조 |
| ItemTable | b68 |  | 알 부화 결과표 [7, (3, 결과, 확률/1048576)..] (토토 씨알·앵무새 알) | LIKELY | 데이터 구조 |
| MonsterTable | b1 | isNamed |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x8) |
| MonsterTable | b2 | modelId |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0xc) |
| MonsterTable | b3 | createStateTime |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x10) |
| MonsterTable | b4 | idleActionNumber |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x14) |
| MonsterTable | b5 | baseRank |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x18) |
| MonsterTable | b6 | elementalType |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x19) |
| MonsterTable | b7 | statPreset | combat_preset_name | CONFIRMED | monster-field-definitions.json |
| MonsterTable | b9 | combatRadius |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x24) |
| MonsterTable | b10 | fixedNiIdx |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x28) |
| MonsterTable | b11 | isHostile | 선공 여부 (값 있으면 선공) | LIKELY | profile_t1 monster_aggressive |
| MonsterTable | b13 | isTumbleDie |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x2e) |
| MonsterTable | b14 | isPonderous |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x2f) |
| MonsterTable | b15 | isLinkAwakable |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x30) |
| MonsterTable | b17 | isNoAltitudeCheck |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x32) |
| MonsterTable | b18 | isDetectWithNoLevelDelta |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x33) |
| MonsterTable | b19 | isNoStunImmobilize |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x34) |
| MonsterTable | b20 | detectabilityScale |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x38) |
| MonsterTable | b21 | defaultMoveSpeed | 걷기 속도 f32 (×4 = 패킷 단위) | LIKELY | profile_t1 monster_speed |
| MonsterTable | b22 | combatMoveSpeed | 달리기 속도 f32 (×4) | LIKELY | profile_t1 monster_speed |
| MonsterTable | b23 | movingTerrain (첫 칸만) | [movingTerrain, behaviorInWater] 짝 (XML 0x44/0x48 연속) | LIKELY | dttb-field-names PARTIAL + XML 순서 |
| MonsterTable | b25 | dieSoundPath | death_sound_path | LIKELY | monster-field-definitions.json |
| MonsterTable | b26 | unitMaterial |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x50) |
| MonsterTable | b27 | devAvgLevel | 기본 레벨 | LIKELY | world_state.monster_level_range |
| MonsterTable | b31 | bonusMoneyRate (첫 칸만) | 스킬·버프·드롭 묶음 [?,?,n,(u64 skill/lv<<32, 쿨 ms)×n, f32, drops..] — 앞 2칸·f32 UNKNOWN | LIKELY | world_state.monster_attack_profile |
| MonsterTable | b33 |  | 피격 중 드롭 목록 (live drop; liveItemDropHpDiff/liveMoney* 와 같이 쓰임, 샌드백류) | LIKELY | 데이터 + XML live* 속성 이웃 |
| MonsterTable | b34 | liveItemDropHpDiff |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x98) |
| MonsterTable | b35 | liveMoneyTotalDrop |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x9c) |
| MonsterTable | b36 | liveMoneyMaxPerDrop |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0xa0) |
| MonsterTable | b37 |  | [f32 소유 반경?, n, 출현 맵 id..] (3010001 → 257) | LIKELY | 데이터 (맵 번호) + XML liveDropOwnershipRadius 이웃 |
| NpcTable | b0 | name |  | LIKELY | npc-field-definitions.json |
| NpcTable | b1 | title |  | LIKELY | npc-field-definitions.json |
| NpcTable | b4 | devNoTranCc |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x14) |
| NpcTable | b5 | modelId |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x18) |
| NpcTable | b6 | interactMsgType |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x1c) |
| NpcTable | b7 | forcedNpcIcon |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x20) |
| NpcTable | b8 |  | service_list | CONFIRMED | npc-field-definitions.json |
| NpcTable | b9 |  | shop_list | CONFIRMED | npc-field-definitions.json |
| NpcTable | b10 | stopId |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x44) |
| NpcTable | b11 |  | 대화 상태머신 | CONFIRMED | npc_dialog.py |
| NpcTable | b12 |  | 대화 보조 키/값 쌍 | LIKELY | npc_dialog.py sb |
| NpcTable | b13 |  | 혼잣말 말풍선 [?, n, 문구, 간격 ms, ..] | LIKELY | 데이터 (150000 ms) |
| QuestGroupTable | b0 | name |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x4) |
| QuestGroupTable | b1 | mapGroupId |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x8) |
| QuestGroupTable | b2 | desc |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0xc) |
| QuestTable | b0 | name | title | LIKELY | quest-field-definitions.json |
| QuestTable | b5 | devNoTranCc |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x18) |
| QuestTable | b6 | shortDesc | summary_text | LIKELY | quest-field-definitions.json |
| QuestTable | b7 | mapGroupId (첫 칸만) | [mapGroupId, level] — XML mapGroupId@0x20 + level@0x24 연속 (profile_t1 은 [1] 을 퀘스트 레벨로 사용) | CONFIRMED | dttb-field-names + profile_t1 |
| QuestTable | b8 | isShowNotRepeatable |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x28) |
| QuestTable | b9 | repeatableType |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x2c) |
| QuestTable | b10 | repeatCount |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x30) |
| QuestTable | b11 | acceptableDay |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x34) |
| QuestTable | b12 | questGroupId | quest_group | LIKELY | quest-field-definitions.json |
| QuestTable | b13 | isAcceptableAllMode |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x3c) |
| QuestTable | b14 | nextQuestId | next_quest | CONFIRMED | quest-field-definitions.json |
| QuestTable | b15 | startNpcId | start_npc | CONFIRMED | quest-field-definitions.json |
| QuestTable | b16 | startText | start_dialog | LIKELY | quest-field-definitions.json |
| QuestTable | b17 | levelLimit | level_requirement | LIKELY | quest-field-definitions.json |
| QuestTable | b18 | acceptableMaxLevel |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x50) |
| QuestTable | b19 |  | prerequisite_quests | CONFIRMED | quest-field-definitions.json |
| QuestTable | b20 |  | 배타 퀘스트 목록 (자객 492 ↔ 의적 493 등) | LIKELY | 데이터 대조 |
| QuestTable | b21 |  | job_class_requirement | LIKELY | quest-field-definitions.json |
| QuestTable | b23 | requiredProfessionType |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x94) |
| QuestTable | b24 | requiredProfessionGrade |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x98) |
| QuestTable | b25 | requiredProfessionMinLevel |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x9c) |
| QuestTable | b26 |  | accept_items | CONFIRMED | quest-field-definitions.json |
| QuestTable | b27 | isSelfAccept |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0xb0) |
| QuestTable | b28 | selfAcceptMapId |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0xb4) |
| QuestTable | b30 |  | missions | CONFIRMED | quest-field-definitions.json |
| QuestTable | b31 |  | quest_drops | CONFIRMED | quest-field-definitions.json |
| QuestTable | b32 | finishNpcId | report_npc | CONFIRMED | quest-field-definitions.json |
| QuestTable | b33 | finishBeforeText | report_dialog | LIKELY | quest-field-definitions.json |
| QuestTable | b34 | rewardXpMob | 보상 경험치 단위 | CONFIRMED | profile_t1, T1 보상 일치 |
| QuestTable | b35 | rewardMarble | 보상 마블 | CONFIRMED | profile_t1, T1 보상 일치 |
| QuestTable | b36 | isRewardChoosable | 1 = 보상 선택형 (b37 중 1개) | CONFIRMED | PqQuestReport +12 선택번호 |
| QuestTable | b37 |  | 보상 아이템 [flags][item][가변] | CONFIRMED | profile_t1 |
| QuestTable | b38 |  | 고정 보상 (항상 지급) | CONFIRMED | T1 quest 23 |
| QuestTable | b39 |  | [1, 1701NNNN] 전직 지정 | CONFIRMED | progression quest_jobs, T1 3557→18 |
| QuestTable | b40 |  | reward_title | LIKELY | quest-field-definitions.json |
| QuestTable | b41 | rewardText | completion_dialog | LIKELY | quest-field-definitions.json |
| QuestTable | b42 |  | script_objects | LIKELY | quest-field-definitions.json |
| QuestTable | b43 | isSwitchOn |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x140) |
| QuestTable | b45 | isSharable |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x142) |
| ReactorTable | b0 | name | 이름 | CONFIRMED | world_state.reactor_name |
| ReactorTable | b1 | regenTime | 재생성 ms | LIKELY | reactor_engine regen |
| ReactorTable | b2 | regenRatio |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0xc) |
| ReactorTable | b3 | isStationary | isStationary (고정형) — localhost 는 이 값으로 맵 안 ordinal 을 매김 (해석 재검토 필요) | CONFIRMED | dttb-field-names; world_state reactors |
| ReactorTable | b4 | highlightFxPath |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x14) |
| ReactorTable | b6 | devNoTranCc |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x1c) |
| ReactorTable | b7 |  | 상태머신 | CONFIRMED | reactor_machine.py (파서 98%) |
| ReactorTable | b8 | isOwnerOnly (첫 칸만) | [?, n, 맵 id..] 배치 맵 목록 (5010001 평평한 바위 → 260) | LIKELY | 데이터 (맵 번호) |
| RecipeTable | b0 |  | ID 복사 | CONFIRMED | 데이터 1275/1275 |
| RecipeTable | b1 | name |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x4) |
| RecipeTable | b2 | duration |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x8) |
| RecipeTable | b3 | regionId |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0xc) |
| RecipeTable | b4 | learnCost |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x10) |
| RecipeTable | b5 | text |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x14) |
| RecipeTable | b6 | grade |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x1c) |
| RecipeTable | b7 | professionType |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x24) |
| RecipeTable | b8 | professionLevel (첫 칸만) | 제작 결과 아이템 [?, 개수, 아이템] | LIKELY | 데이터 구조 (이름 "제조법: X" ↔ 아이템 X) |
| RecipeTable | b9 |  | 대성공 결과 [확률/1048576, .., 아이템, 프리셋] | LIKELY | XML criticalPb 이웃 + 데이터 |
| RecipeTable | b10 |  | 재료 목록 [n, (개수, 아이템)..] | LIKELY | 데이터 구조 |
| RegionTable | b0 |  | ID 복사 | CONFIRMED | 데이터 733/733 |
| RegionTable | b1 | name | 지역 이름 (여행 거점 등) | CONFIRMED | ep_server 부활 [3] |
| RegionTable | b4 | eventSpaceId | EventSpace 참조 | CONFIRMED | features/region-debuff.md |
| RegionTable | b5 | desc |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x14) |
| RegionTable | b6 | descFilterQuestId |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x18) |
| SkillTable | b0 |  | ID 복사 | CONFIRMED | 데이터 + skill-field-definitions |
| SkillTable | b1 | name |  | LIKELY | skill-field-definitions.json |
| SkillTable | b4 | devNoTranCc |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x10) |
| SkillTable | b5 | isPassive |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x14) |
| SkillTable | b6 | isUsableOnVehicle |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x15) |
| SkillTable | b7 | coolTimeBuffId | buff_reference | LIKELY | skill-field-definitions.json |
| SkillTable | b8 | isServerCoolTime |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x1c) |
| SkillTable | b9 | elementalType |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x1d) |
| SkillTable | b10 | isBuffAffectForceFalse |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x1e) |
| SkillTable | b11 | isMovingAction |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x1f) |
| SkillTable | b12 | isJumpAttack |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x20) |
| SkillTable | b13 | targetFaction |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x21) |
| SkillTable | b15 | specialUsage | 1 = 스킬 포인트 비용 없음 | LIKELY | progression.skills |
| SkillTable | b16 |  | 기본 스킬 객체 (재사용 대기 포함) | LIKELY | world_state.skill_cooldown_ms, T1 7/7 |
| SkillTable | b17 |  | 레벨별 객체 (최대 레벨·요구 레벨·hit ms·SrDamage) | CONFIRMED | world_state.monster_skill |
| TitleTable | b0 | name |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x4) |
| TitleTable | b1 | devNoTranCc |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x8) |
| TitleTable | b2 | grade |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0xc) |
| TitleTable | b3 | descWhenUnavailable |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x10) |
| TitleTable | b4 | descWhenAvailable |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x14) |
| TitleTable | b5 |  | 칭호 능력치 [n,(17,스탯,f32)..] | LIKELY | 버프 효과 17 = 능력치 변경과 같은 형식 |
| VehicleTable | b0 | name |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x4) |
| VehicleTable | b1 | desc |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x8) |
| VehicleTable | b4 | isExtendable |  | CONFIRMED | dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 0x14) |
| VehicleTable | b5 | skId (첫 칸만) | [탑승 스킬 u64, ..] | CONFIRMED | inventory.vehicles, 탈것 스왑 실기 |
