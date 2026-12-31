# DTTB 게임 데이터 테이블 — 정적 스키마 분석

Date: 2026-09-28
대상: `EverPlanet_Free_Server\GameClient.exe` (태국, 언패킹본) — 정적 분석 전용, 실행 없음
도구: `tools/dttb_scan.py` (로더/역직렬화/stride/필드 추출), `tools/dttb_parse.py` (파일 파싱/ID 추출)
데이터: `extracted/official/GameDb/@kr/*.dttb` (한국 공식 `Data/pk_24460834.chi` 에서 추출)


> **건수 기준 주의 (2026-09-30 추가)**: 이 문서의 레코드 수는 **K (한국 공식, `extracted/official/GameDb/@kr`)** 데이터 기준이다. T1·T2 (`extracted/T1|T2/GameDb/@th`, 서로 dttb 동일) 는 ItemTable 22,943 / NpcTable 1,154 / QuestTable 2,337 / SkillTable 4,415 / MonsterTable 1,668 / BuffTable 4,592 / ReactorTable 2,827 / RegionTable 721 / ItemSetTable 636 / AchvTable 515 / TitleTable 304 / VehicleTable 150 / EventSpaceTable 215 / BingoTable 19 (RecipeTable 1,275 등은 동일). 숫자는 통합하지 않는다.

## 0. pk → DTTB → 테이블 연결 (정적)

```
Data/aaa.pk (인덱스)  →  ChiFroup fileName="pk_24460834.chi" path="GameDb"
pk_24460834.chi       →  GameDb/@kr/<Name>.dttb  (23개) + GameDb/@kr/<Name>.bml (45개, XML)
GameClient.exe        →  <Name>Table_Load (외부 로더) → *_LoadDttb → 레코드 역직렬화 함수
```
- `.dttb` = 바이너리 테이블(23개, 아래). `.bml` = 명명된 XML 테이블(45개, 이미 추출: MapDb/PetDb/JobClassDb/… + **StringBag\*** 현지화 텍스트).
- 상태: pk_24460834.chi ↔ GameDb ↔ 각 .dttb 파일 매핑 = **CONFIRMED** (aaa.pk 인덱스 + 추출 성공).

## 1. 레코드 프레이밍 — CONFIRMED

로더 루프(NpcTable_LoadDttb 0x8c45f0 등)와 역직렬화 함수(0x8c29b0 등)를 정적으로 재현.
아래 모델로 23개 테이블 전부가 **버퍼 끝까지 정확히(consumed==len) 파싱**되고 레코드 수·ID가 타당 → 프레이밍 확정.

```
파일:  "DTTB" u32 rawSize  +  QuickLZ 블록
압축해제 스트림:
   u32 recordCount
   recordCount × record
record:
   u32 recordLen            ; 나머지 레코드의 바이트 길이 (로더가 읽음; 필드 몰라도 레코드 건너뛰기 가능)
   u8[K] presenceMask       ; K = 역직렬화가 읽는 마스크 바이트 수 (1..9)
   u32 id                   ; 무조건 존재하는 기본 키 (in-memory 오프셋 0)
   present 필드들            ; 마스크 비트별: wstr | intN | 중첩/벡터
필드:
   wstr  = u32 charCount + charCount*2 바이트 UTF-16   (Reader_ReadWString 0xadc820)
   intN  = N 바이트 (N∈{1,2,4})                        (reader read, vtable +0x24)
   벡터/중첩 = 별도 서브함수 (크기 미모델링)
리더 vtable(DttbReader 0xd8d3c4): +0x24 = read(dst,n),  +0x30 = read u32.
```
주의: 필드 **이름은 바이너리에 없음**(위치식 비트마스크). 이름은 대응 .bml/.xml 없이는 UNKNOWN.
문자열 값은 인라인 UTF-16(예: NpcTable에 한국어 이름 인라인 확인) — StringBag 참조가 아님.

## 2. 테이블 목록 (CONFIRMED: count/K/stride/deser/ID범위)

recordLen 접두사로 전 레코드의 ID를 추출 → `analysis/reports/dttb-ids/<Name>.ids.txt`.

| 테이블 | count | K | in-mem stride | deser VA | ID 범위 |
|---|---|---|---|---|---|
| QuestTable | 2349 | 6 | 0x144 | 0xa585c0 | 1 … 5336 |
| BuffTable | 4636 | 4 | 0x174 | 0x435990 | 1011001 … 1999999 |
| SkillTable | 4489 | 3 | 0x50 | 0x8f5340 | 2010001 … 2999991 (+ 2건 20M대) |
| MonsterTable | 1711 | 5 | 0xd0 | 0x9e2480 | 3000001 … 3990016 |
| NpcTable | 1164 | 2 | 0xb0 | 0x8c29b0 | 4000001 … 4990015 |
| ReactorTable | 2861 | 2 | 0x54 | 0x53f660 | 5010001 … 15990051 |
| RegionTable | 733 | 1 | 0x34 | 0x6e0bb0 | 6000001 … 6990015 |
| EventSpaceTable | 225 | 1 | 0x28 | 0x822430 | 7000001 … 7990005 |
| ItemStatPresetTable | 530 | 2 | 0x90 | 0x5260d0 | 9000041 … 9009999 |
| RecipeTable | 1275 | 2 | 0xac | 0x79f330 | 10121001 … 10515005 |
| BreakableTable | 98 | 2 | 0x48 | 0x82ca90 | 14000001 … 14009087 |
| AchvTable | 533 | 2 | 0x74 | 0x4da350 | 16010001 … 16130098 |
| TitleTable | 305 | 1 | 0x2c | 0x5f60e0 | 19000001 … 19080004 |
| ItemSetTable | 680 | 1 | 0x3c | 0x78e6e0 | 20000001 … 20080049 |
| QuestGroupTable | 28 | 1 | 0x20 | 0xa5c5f0 | 21010002 … 21080002 |
| GuardianTable | 20 | 1 | 0x28 | 0x96bfb0 | 23000001 … 23000110 |
| VehicleTable | 152 | 1 | 0x30 | 0xa44770 | 24000001 … 24010024 |
| BingoTable | 22 | 1 | 0x40 | 0x684280 | 31000001 … 31000022 |
| CoupleTable | 1 | 1 | 0x40 | 0x97e880 | 35000001 |
| ItemTable | 23278 | 9 | 0x200 | 0x996540 | 201010001 … 399000909 |
| ItemSimpleTable | 23278 | 1 | (UNKNOWN) | (로더 미확인) | 201010001 … 399000909 (ItemTable와 동일 키) |
| GeneralScriptTable | 45 | (가변) | 0x14 | 0x433cf0 | (해시형 ID) |
| MapRegenRateTable | 0 | 1 | 0x38 | 0x58fdf0 | (빈 테이블) |

- ItemSimpleTable = ItemTable과 **동일 ID 공간**의 경량 병렬 테이블(K=1). 로더/역직렬화 주소 미특정 → deser/stride UNKNOWN, 그러나 파일 파싱은 CLEAN.
- GeneralScriptTable: 마스크 폭 자동추출 실패(가변) → 필드 모델 SUSPECTED. ID가 해시형(스크립트 이름 해시로 추정, SUSPECTED).

## 3. ID 공간 규칙 (SUSPECTED, 데이터 관찰 기반)

`type * 1_000_000 + serial` 형태로 보임:
Buff=1M, Skill=2M, Monster=3M, Npc=4M, Reactor=5M~, Region=6M, EventSpace=7M, ItemStatPreset=9M,
Recipe=10M, Breakable=14M, Reactor(2차)=15M, Achv=16M, Title=19M, ItemSet=20M, QuestGroup=21M,
Guardian=23M, Vehicle=24M, Bingo=31M, Couple=35M, Item=201M~399M(9자리, 별도 체계). Quest=1부터 순차.
→ 실제 규칙은 데이터로 확인. 코드에서 상수식은 미확인 → SUSPECTED.

## 4. 필드 레이아웃 (부분 확인)

각 역직렬화 함수에서 마스크 비트→(레코드 오프셋, 종류)를 정적 추출(`tools/dttb_scan.py <Name>`).
선두 필드 종류(wstr/intN)는 디스어셈블로 확인되나, **중첩/벡터 필드(vcall/sub)의 내부 구조와 각 필드의 의미(이름)는 미확정**.

예: NpcTable (deser 0x8c29b0, K=2, stride 0xb0)
```
off 0x00  u32 id            (무조건)                                 CONFIRMED
bit0 off? wstr  (레코드에 인라인 한국어 이름 관측)                    LIKELY = 이름
bit1..4   wstr  (off 0xc,0x10,0x14 등)                               필드 의미 UNKNOWN
bit5..7   int4  (off 0x18,0x1c,0x20)                                 필드 의미 UNKNOWN
bit8~     벡터/중첩 (off 0x24 = std::vector)                          구조 UNKNOWN
```
→ 필드 오프셋/종류는 부분 CONFIRMED, **필드 이름·의미는 UNKNOWN/SUSPECTED**. 정밀 매핑은
   (a) 각 역직렬화 함수 수동 분석 또는 (b) 대응 명명 테이블 교차참조 필요.

## 5. 드롭(WorldDrop) — SUSPECTED

- RTTI `PiItemDrop`/`PiItemWorldDrop`/`PiMoneyDrop`/`PiZoMoneyDrop` 존재하나, 생성자가 네트워크 코드
  영역(0x75f8f0/0x760a70/0x761860/0x761f30, 로그인/서버체크 인근)에 위치 → **서버→클라이언트 패킷 구조체로 추정**("Pi"=Packet In?).
- 독립 `WorldDropTable.dttb` **없음**. 정적 드롭 데이터는 MonsterTable/ReactorTable의 중첩 필드에 있거나
  서버 권한일 가능성. 명명 XML에는 `GameConstDb_StarDrop.bml`(별드롭 상수) 존재.
- 상태: [COMMUNITY_REPORT]("worlddrop/monster table이 CHI에 있다")는 **부분적으로만 부합** — 몬스터/리액터 테이블은 CHI에 있으나
  드롭 테이블 자체의 정적 존재는 미확인. DISPROVEN 아님, UNKNOWN.

## 6. CONFIRMED / UNKNOWN 요약

CONFIRMED (정적, 로더/역직렬화 재현 + 전 파일 clean 파싱):
- pk_24460834.chi → GameDb → 23 .dttb 매핑, 레코드 프레이밍, 각 테이블 count/K/stride/deser/전체 ID 목록.

LIKELY: NpcTable bit0 = 이름(인라인 한국어), ID = type*1e6+serial 체계.

UNKNOWN / SUSPECTED:
- 각 필드의 이름·의미, 벡터/중첩 필드 내부 구조, ItemSimpleTable 로더, 드롭 테이블 위치.
- **실제 소비 함수(게임 로직이 이 레코드를 쓰는 지점)까지는 미추적** → 필드 의미를 CONFIRMED로 표기하지 않음.

## 7. 산출물
- `analysis/reports/dttb-ids/<Name>.ids.txt` — 테이블별 전체 ID (총 ~7만 건)
- `tools/dttb_scan.py` — 로더/역직렬화/stride/필드종류 정적 추출
- `tools/dttb_parse.py` — DTTB 파일 파싱, ID 추출 (`--csv`, `<Name> ids`)

## 8. 전체 필드 디코딩 — 원본 역직렬화 함수 에뮬레이션 (2026-09-28 추가)

도구: `tools/dttb_emu.py` → `analysis/dttb-json/<Table>.json`, 프로파일 `analysis/reports/dttb-fields.md`,
내보내기 `tools/dttb_export.py` → `analysis/dttb-csv/<Table>.csv` + `analysis/dttb-csv/ids.tsv`.

방법: 각 테이블의 원본 역직렬화 함수만 Unicorn에서 실행. 가짜 리더(vtable 트랩)가 모든 read를 기록하고,
직전에 검사된 마스크 비트(`test byte ptr [ebp+loc+i], 1<<b` 주소 → 비트)에 귀속시킨다. 게임 전체는 실행하지 않음.

- [CONFIRMED] **23개 테이블 전 레코드가 recordLen 바이트를 정확히 소비** (오류 0) → 필드 경계/크기/순서 확정.
- [CONFIRMED] 리더 vtable 0xd8d3c4: +0x20 ensure, +0x24 read, +0x28/+0x2c/+0x34 u8/u16/u64, +0x30 u32,
  +0x38 readObject(u32 클래스해시 → 레지스트리 0xea4734 → 팩토리 → obj->vtable[+0xc](reader)).
- [CONFIRMED] 클래스 레지스트리: `Register 0xae8680` 정적 초기화 1378개, 해시 `h*0x1003f+ch & 0x7fffffff (0→1)`.
  데이터에 나오는 다형 객체 예: `Skill`, `SrDamage`, `PiRandomItemGive`, `PiLearnRecipe`, `PiBuffAttach/Detach`,
  `PiQuestAchieve`, `PiMonsterSpawn`, `PiReactorCall`, `PiQuestFilter`, `PiBookOpen` 등.
  → 5절의 "Pi* = 패킷 구조체" 추정은 **재검토 필요**: Pi* 는 데이터 테이블 안의 스크립트 액션/조건 객체로도 쓰인다 (CONFIRMED).
- [CONFIRMED] 문자열 = `ReadWString 0xadc820` 호출로 읽힌 값만 문자열로 표기 (휴리스틱 아님).
- [CONFIRMED] 런타임 id→레코드 맵 참조 (`hash_map::find 0x667590`), id 일치율로 대상 테이블 판별:
  `0xea46cc` = ItemTable (16861/16861), `0xea4590` = ItemStatPresetTable (1739/1739).
  참조 필드: Npc.b9, Quest.b26/b37/b38, Recipe.b8/b9/b10 (아이템 목록).

필드 의미 (값 관찰 기반, **LIKELY** — 소비 코드 미추적):

| 테이블 | 이름 | 기타 |
|---|---|---|
| ItemTable | b0 이름 | b1 설명, b35 사용 설명, b31 사용 액션명, b32~34 사용 시 Pi* 액션 |
| NpcTable | b0 이름 | b1 직함, b9 아이템 목록(상점 추정), b11 대화(키 "start" 등) |
| QuestTable | b0 제목 | b6 요약, b15/b32 NPC id, b16/b33/b41 대사, b26/b37/b38 아이템 참조(보상/요구 추정), b12 QuestGroup id |
| SkillTable | b1 이름 | b0 = id, b16/b17 `Skill` 객체(레벨별 설명·데미지) |
| BuffTable | b4 이름 | b5 설명 템플릿, b0 = id |
| ReactorTable | b0 이름 | b7 상태/애니메이션(`Birth`, Gadget 경로, `PiMonsterSpawn`) |
| RecipeTable | b1 이름 | b5 설명, b8 결과 아이템, b9/b10 재료 아이템 |
| Region/Title/ItemSet/Achv/Vehicle/EventSpace/Breakable/Guardian/QuestGroup/ItemStatPreset/Couple | b0 또는 b1 이름 | |
| MonsterTable | (없음) | b7 AI 클래스(`Minion`, `fighter`…), b25 사망 사운드. **표시 이름 UNKNOWN** |

- [UNKNOWN] 몬스터 표시 이름: MonsterTable 에 문자열 이름 없음. 추출 파일 전체 검색 결과 `MonsterCardTable.bml`(카드 몬스터 101개,
  `monsterId` 속성)에만 존재. 나머지 이름은 서버 제공이거나 미해석 리소스(.xs 등)일 가능성.
- [UNKNOWN] 정수 필드 중 float 비트 패턴(1065353216 = 1.0f 등)이 많음 — 타입은 read 크기만으로 구분 불가, 원값 그대로 기록.
- [NOTE] 에뮬레이션 보정: 콜리-세이브 레지스터 보존, NULL 페이지 매핑(파생 계산용, 결과 미사용), CRT 전역 0xeb27ac.
