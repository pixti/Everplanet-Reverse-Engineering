# ItemTable 구조 분석 — Data Catalog 1단계 (2026-09-30)

목적: "어떤 필드가 어떤 분류를 결정하는가" 를 근거와 함께 확정. 카탈로그 생성(2단계)은 이 구조를 확인받은 뒤 진행.
원본 무수정: `extracted/*/GameDb/*.dttb`, CHI, BML, 캡처, 서버 코드·fixture 전부 읽기만.

## 0. 데이터 출처

| 데이터 | 경로 | 비고 |
|---|---|---|
| T1 ItemTable (기준) | `analysis/dttb-json/T1/ItemTable.json` (신규) | `tools/dttb_emu.py` 원본 역직렬화 (T1 exe) + `dttb_parse.DIR=extracted/T1/GameDb/@th`. **22943 레코드, 0 not clean** |
| T2 ItemTable | `analysis/dttb-json/T2/ItemTable.json` (신규) | **T1 과 dttb 바이트 동일** (sha256 be8fdd9e…) → T1 결과가 T2 에도 그대로 적용 |
| K ItemTable (참고) | `analysis/dttb-json/ItemTable.json` (기존) | 23278 레코드. **T1 id 22943 개 전부 K 에 존재** → 한국어 이름을 사람용 참고 이름으로만 사용 (K 원본값으로 표기) |
| enum 이름 | T1 `GameClient.exe` .rdata UTF-16 문자열 포인터 배열 | `tools/item_structure.py` → `analysis/catalog/item-enums.json` |
| 사람용 라벨 | T1/K `StringBag.bml.xml` 그룹 ItemClass·ItemCategory·EquipSlotType·ItemGrade·ArmorMaterial·BagCategory·ItemBindType | 값 이름(k) ↔ 현지화 문자열(v) |
| 리소스 | `extracted/official/Avatar/Equip`, `Avatar/Overlay` (K 리소스) | 아이콘·모델 파일명 |
| 실측 | T1-1/T1-4 캡처 (`analysis/net/T1-*`) | 가격·사용 시간·스킬·스크립트 효과 검증 |

필드 이름은 DTTB 에 없다 (위치식 마스크 비트, `dttb-schema.md` 1절). 아래의 `bN` 이 **원본 필드 식별자**이고, 해석 이름은 별도 열에만 쓴다.

## 1. enum 값 규칙 — CONFIRMED

exe 에 enum 이름 배열이 연속 저장돼 있고 각 enum 은 `'none'` 으로 시작한다. **배열 위치 = 숫자 값 (`none` = 0)**.
검증: GameServiceType 배열 (0xe7cad0) 의 위치와 캡처된 `PuNpcInteractService` 서비스 번호가 모두 일치.

| 캡처 서비스 번호 | 배열 위치의 이름 | 캡처 상황 |
|---|---|---|
| 0x02 | shopGeneral | 상점 (T1-1, T1-4, T2) |
| 0x09 | transport | 노란뱀 운송조합 → PqChaTransport (T1-4) |
| 0x0e | postBox | → PdOnOpenPostBox (T1-4) |
| 0x10 | findGuild | 길드 검색 (T2, PdUiOpen 로 확인) |
| 0x16 | guildNewbieJoin | → PqGuildApplyMember (T1-4) |
| 0x21 | repair | → PqRepair (T1-4) |
| 0x33 | openMonsterCardBook | → PqMonsterCardBookOpen (T1-4, T2) |
7/7 일치 → 같은 방식으로 저장된 아이템 enum 들의 숫자 값도 이 규칙을 따른다고 본다 (같은 테이블 구역 0xe7b828 / 0xe7cad0 / 0xe7e5b4).

추출한 enum (`analysis/catalog/item-enums.json`):
ArmorMaterial(5) · ItemGrade(7) · 이름 없는 19값 enum @0xe7b828+12 · ItemBindType(4) · BagCategory(7) · EnchantableType(11) · ItemCategory(83) · ItemClass(126) · GameServiceType(52) · EquipSlotType(31) · 아바타 폴더 목록(40, `01Upper`…`53FireGauntlet`).

## 2. ID 규칙

9자리 `GGG SS NNNN` (예: 201 **52** 6001).

| 부분 | 의미 | 상태 | 근거 |
|---|---|---|---|
| GGG (`id // 1e6`) | 대분류 그룹 17개 (201~399) | 그룹 경계 CONFIRMED, 그룹 이름은 LIKELY | 그룹마다 ItemClass 분포가 뚜렷이 다름 (4절) |
| SS (`id // 1e4 % 100`), 그룹 201·251 | **장비 종류 = 아바타 폴더 번호** | **CONFIRMED** | exe 목록 `01Upper…53FireGauntlet` 번호와 일치, 리소스 경로 `Equip/%s/E%06d`: 201526001 → `Avatar/Equip/52ThunderHammer/6/E526001.ava` 실제 존재. 251 → `Overlay/%s/V%06d` (251110001 → `Overlay/11Body/0/V110001.ava`). SS ↔ b45 ItemClass 일치: 201 의 SS 37종 중 33종 100 %, 01Upper 85 % (나머지 = onepiece·hood, 상의 계열), 14Ring·33Bow·38Sword 98 %+ |
| SS, 그 외 그룹 | 소분류 번호 | UNKNOWN (이름 대응 근거 없음) | |
| NNNN | 일련번호. 첫 자리 = 리소스 하위 폴더 | 폴더 CONFIRMED (E526001 → `/6/`) | |
| 아이콘 | `<같은 경로>_Icon.png` | CONFIRMED (201·251, K 리소스) | 파일 존재 |

## 3. 필드 전체 (T1, 22943 레코드) — 통계 + 해석 + 상태

통계 전체: `analysis/catalog/item-field-profile.json`. 채움 = 값이 있는 레코드 수.

| 필드 | 채움 | 형 | 고유 | 범위/대표값 | 해석 (사람용) | 상태 | 근거 |
|---|---|---|---|---|---|---|---|
| id | 22943 | u32 | 22943 | 201010001–399000905 | 아이템 ID | CONFIRMED | 기본 키, 캡처 ItemTable 참조(0xea46cc) 해석 |
| b0 | 22943 | str | 21934 | 태국어 | 이름 | LIKELY | 전 레코드 문자열, K 판 같은 id 에 한국어 아이템 이름 |
| b1 | 15581 | str | 12721 | | 설명 | LIKELY | 문장형 텍스트 |
| b2 | 8543 | int | 3678 | ItemTable id | 모델/아이콘 원본 아이템 (2단계에서 갱신) | 참조 CONFIRMED / 의미 LIKELY | 값 전부 ItemTable id. 자기 아이콘이 없는 장비 중 b2 보유 5,076건 전부 b2 아이템 아이콘 존재 (item-catalog.md 4절) |
| b3 | 14 | str | 5 | `Fx/Etc/StarBox01…` | 이펙트 경로 | UNKNOWN (용도) | |
| b5 | 156 | str | 1 | "a" | | UNKNOWN | |
| b7 | 1980 | int | 40 | 1–10000 | | UNKNOWN | 231(퀘스트) 1394건. 231002100: b7=3 = 퀘스트 21 요구 수 3 과 같음 (1건, 우연 배제 불가) |
| **b8** | 3462 | int | 41 | 2–10000 (5·50·20·10) | 최대 중첩 수 | LIKELY | 장비(201)에 0건, 소비·재료에만. 캡처: 203010001(b8=50) 5개 한 슬롯, 202010004(b8=20) 5개 한 슬롯 — 상한 자체는 미검증 |
| **b9** | 10599 | int | 2 | 2, 3 | ItemBindType (2 bindWhenGet / 3 bindWhenUse) | LIKELY | enum 값 영역 일치 (noBind=1 은 한 건도 없음 → 비귀속 = 필드 없음 추정). 퀘스트·초보 아이템 = 2, 일반 장비 다수 = 3 |
| b12 | 517 | int | 5 | 0x3f…(float 1.3/0.8) | | UNKNOWN | float 비트 패턴 |
| b13 | 11 | int | 8 | 5–27 | | UNKNOWN | |
| **b15** | 1852 | int | 1 | 1 | 퀘스트 아이템 플래그 | LIKELY | 231 그룹 1805/1815. exe 툴팁 키 `questItem` 존재 |
| b16–b27, b65 | 3–5636 | int | 1 | 1 | 불리언 플래그들 | UNKNOWN | 값이 1 뿐. 그룹 편중만 있음 (b19: 251·201, b23: 251·253, b24/b26: 201) |
| **b28** | 787 | int | 493 | SkillTable id | 사용 시 발동 스킬 | **CONFIRMED** | T1-4: 슬롯의 203031003(b28=2119009) 사용 → PuCharUseSkill_Buff 스킬 2119009. T1 localhost: 캐릭터 인벤토리(PrChaSelect)의 물약은 203020101/203021101 (b28=2111103/2111104) 뿐이고, 물약 사용 요청 스킬 = 2111103/2111104 |
| **b29** | 787 | int | 19 | 1–23 | b28 스킬 레벨 | LIKELY | 캡처 스킬 u64 상위 32bit = 1 = b29 (203031003) |
| **b30** | 2692 | int | 19 | 100–10000 | 사용 시전 시간(ms) | **CONFIRMED** | T1-1 231002000(b30=2000): UseItem→PqInvenUse **2000 ms**. T1-4 203065173(b30=2500): **2500 ms** |
| b31 | 2699 | str | 755 | "เปิดลูกแก้ว"(구슬 열기) | 사용 동작 이름 | LIKELY | b30 과 거의 같은 레코드 집합 |
| **b32** | 2931 | list[Pi*] | 2660 | PiRandomItemGive, PiQuestAchieve, PiBuffAttach, PiRegionCheck, PiLearnRecipe… | 사용 효과 스크립트 | **CONFIRMED** (2건) | 231002000: PiQuestAchieve 퀘스트 **20** → 사용 후 PdQuestUpdateMission(20) (T1-1). 203065173: PiRandomItemGive 후보에 203080710 → PrInvenUse 로 203080710 지급 (T1-4) |
| b33 / b34 | 100 | list | 9 | PiBuffAttach / PiBuffDetach | (장비) 버프 부착/해제 | LIKELY (조건 UNKNOWN) | 201 만 |
| b35 | 2547 | str | 1600 | | 사용 설명 | LIKELY | |
| b36 | 88 | str | 35 | `Sound/Surround/…` | 사운드 경로 | UNKNOWN (용도) | |
| b37 | 101 | int | 10 | 52428–734003 | | UNKNOWN | |
| **b38** | 6368 | int | 100 | 1–100 | 레벨 관련 (착용/사용 제한 추정) | LIKELY | 201 에 5551건, b38==b44 가 4715/5945 |
| b39 | 23 | int | 6 | 10–60 | | UNKNOWN | |
| b40 | 5104 | list[n, bytes] | 59 | [12, 01 05 09 0a 15 16 2b…] | 작은 정수 목록 (직업 제한 후보) | UNKNOWN | exe JobClass 순서로 풀면 계열이 섞임 → 값 체계 미확정 |
| **b41** | 1478 | int | 2 | 1, 2 | 성별 제한 (1 male / 2 female) | LIKELY | exe enum `none, male, female`. K 이름: b41=1 → "남자/남성" 15건·"여자" 0건, b41=2 → "여자/여성" 28건·"남자" 0건 |
| b42 | 408 | list | 26 | | | UNKNOWN | |
| **b43** | 3665 | int | 4 | 1–4 | ArmorMaterial (1 metal / 2 cloth / 3 softLeather / 4 hardLeather) | **CONFIRMED** | enum 값 영역 일치 + 방어구 ItemClass(upper/lower/foot/cap/glove)에만 존재 + K 이름: 1 → 갑옷 158·흉갑 101, 2 → 로브 86, 3·4 → 가죽 43 |
| b44 | 11866 | int | 88 | 1–4710 | 레벨 관련 (아이템 레벨 추정) | LIKELY/UNKNOWN | exe EquipSlotType 인접 enum 에 `itemLv` 존재. b38 과 대부분 같음 |
| **b45** | 20251 | int | 121 | 2–125 | **ItemClass** | **CONFIRMED** | exe ItemClass 0–125 와 범위 일치. 201 SS ↔ b45 일치 (위 2절), 208=monsterCard 202/202, 207=furni 396/399, 205=5종 recipe, 204=재료 계열, 203031003/203020001=potion, 203010001=food, 203065173=itemCapsule, 203080710=vehicleCapsule(→ PdVehicleAcquired, T1-4) |
| **b46** | 7192 | int | 5 | 2–6 | ItemGrade (2 uncommon … 6 relic) | LIKELY (5 는 CONFIRMED 급) | enum 영역 일치, 1(common) 0건 → 기본값 생략 추정. K 이름: b46=5 에 "(유물)" 14건 = artifact |
| b47 | 886 | int | 14 | −1–13 | | UNKNOWN | 206 만 |
| **b48** | 14122 | int | 18 | 0–18 | 이름 없는 enum @0xe7b828+12 (public/cloth/leather/metal/shield/metalWeapon/woodWeapon/bow/potion/ring/necklace/book/scroll/food/herb/ore/soft/hard) | 값↔종류 대응 CONFIRMED / 용도 UNKNOWN | 방패=5 shield 165/165, 책=12 book 21/21, 지팡이·마법봉=7 woodWeapon, 활·장궁·하프=8 bow, 반지=10 ring, 목걸이=11 necklace, 음식=14 food, 물약=9 potion, 묘목=15 herb. 방어구는 b43 재질과 대응 (metal→4 metal 1387건). 용도 (획득/드롭 효과음 등) 는 미확인 |
| b49 / b50 | 7729 / 6866 | list | | [n, statType, 0, float…] | 스탯 보너스 목록 | LIKELY | 201·251 편중, float 값 |
| b51 | 56 | u64 | 22 | (1<<32)\|2010103 | 스킬 (레벨<<32 \| id) | LIKELY | 캡처 스킬 u64 형식과 같음 |
| **b52** | 6690 | int | 10 | 20–110 | 최대 내구도 | LIKELY | 201 만. PrRepair(T1-4) 201526001 응답에 30 = b52 |
| **b53** | 10660 | int | 474 | −28650–1410065408 | 상점 가격 | **CONFIRMED** | 203010001 b53=40: 구매 5개 = **200**, 판매 5개 = **50** (=40/4). 202010004 b53=60: 판매 5개 = **75** (=60/4). 음수·1 의 의미는 UNKNOWN |
| b54 | 926 | u64 | 202 | | | UNKNOWN | |
| b55 | 672 | u64 | 3 | 0, 1<<32\|1, 2<<32\|1 | | UNKNOWN | |
| b56–b62, b64, b67, b68 | ≤347 | | | | | UNKNOWN | 희소 |
| b63 | 2946 | int | 222 | −1–253170008 | | UNKNOWN | |

## 4. 분류를 결정하는 필드 (결론)

| 분류 축 | 결정 필드 | 상태 |
|---|---|---|
| 아이템 종류 (무기 세부·방어구 부위·소비·재료·제조법·보석·가구·카드·치장·캐시 기능 등 125종) | **b45 = ItemClass** | CONFIRMED |
| 장비 모델/아이콘 폴더 = 장비 종류 | **ID 4–5번째 자리 (그룹 201·251)** — b45 와 이중 확인 | CONFIRMED |
| 장비(201) vs 치장(251) vs 소비(203) … 대분류 | ID 앞 3자리 | 경계 CONFIRMED / 이름 LIKELY |
| 방어구 재질 | **b43 = ArmorMaterial** | CONFIRMED |
| 등급 | b46 = ItemGrade (없음 = common 추정) | LIKELY |
| 귀속 | b9 = ItemBindType (없음 = 비귀속 추정) | LIKELY |
| 성별 제한 | b41 | LIKELY |
| 퀘스트 아이템 | b15 (+ 그룹 231) | LIKELY |
| 재질/소리 계열 | b48 | 값 대응 CONFIRMED, 용도 UNKNOWN |
| 장착 슬롯 (EquipSlotType: cap/upper/…/finger1·2/mainHand/subHand) | **ItemTable 에 직접 필드 없음** — ItemClass 로부터 결정되는 것으로 보임 | LIKELY (코드 미확인) |
| 인벤토리 가방 (BagCategory equip/consume/ingredient/quest/etc/cash) | **직접 필드 미발견** | UNKNOWN. 캡처 슬롯: 203·231002000(ItemClass potion) → 4xx, 202010004(ItemClass 없음) → 1001 |
| 가격 / 중첩 / 사용 | b53 / b8 / b28·b29·b30·b31·b32 | 3절 참조 |

## 5. 캡처 아이템 테스트 케이스

| ID | K 이름 (참고) | b45 ItemClass | 기타 원본값 | 캡처에서 관측 | 결과 |
|---|---|---|---|---|---|
| 203010001 | 배추 샐러드 | 2 food | b8 50, b28 2111101, b53 40 | T1-1 상점 구매 5 (−200), 판매 5 (+50) | b53 가격·판매 1/4 CONFIRMED |
| 202010004 | 맑은 눈물 | (없음) | b8 20, b48 17 soft, b53 60 | T1-1 드롭 줍기, T1-4 판매 5 (+75)·되사기 (−75), 슬롯 1001 | 판매 1/4 CONFIRMED |
| 203020101 / 203021101 | 초보 여행자 치유/마나 물약 | 3 potion | b28 2111103 / 2111104 | PrChaSelect 인벤토리, T1 localhost 물약 사용 스킬 2111103·2111104 | b28 CONFIRMED |
| 203021101 | 초보 여행자 마나 물약 | 3 potion | b28 2111104, b9 2 | PrQuestReport 18 보상, Heal 2111104 | 보상 = QuestTable b37 (기존) |
| 231002000 | 파란 슬라임 주스 | 3 potion | b30 2000, b32 PiQuestAchieve(20) | 수락 20 지급 → 사용 2000 ms → PdQuestUpdateMission(20) | b30·b32 CONFIRMED |
| 231002100 | 될성부른 묘목 | (없음) | b7 3, b8 3, b15 1, b48 15 herb | 줍기 → 퀘스트 21 진행 1→3 | b15 퀘스트 아이템 LIKELY |
| 203031003 | (태국: ยาน้ำเพิ่มความเร็ว I 신속물약) | 3 potion | b28 2119009, b8 100 | T1-4 사용 → 스킬 2119009 | b28 CONFIRMED |
| 203065173 | 첫맞이 탈 것 구슬 | 8 itemCapsule | b30 2500, b32 PiRandomItemGive | T1-4 사용 2500 ms → 203080710 지급 | b30·b32 CONFIRMED |
| 203080710 | 초보 검은 토토 인력거 소환권 | 93 vehicleCapsule | b9 2 | PuInvenUseFuncItem → PdVehicleAcquired [24000710] | 종류 CONFIRMED, VehicleTable 연결 LIKELY (끝 4자리 0710) |
| 201526001 | 수습 나린 번개망치 | 37 thunderHammer | ID SS 52, b48 6, b52 30, b53 10 | PrChaSelect 장비, PrRepair (값 30) | 종류 CONFIRMED, b52 LIKELY |
| 203020001 (localhost 구매 시도) | 하급 치유 물약 I | 3 potion | b53 **120** | localhost PqShopBuy [npc, 203020001, 2, 1, **120**] vs T1-1 [npc, 203010001, 0, **5**, **200**] | 요청 [3] = 수량, [4] = 수량 × b53 (2/2 일치) — [2] 는 UNKNOWN |

## 6. 분류 체계 (데이터 기반 초안)

**게임 자체의 분류 이름 목록이 exe 에 있다** — ItemCategory (83값, StringBag 에 같은 키의 한국어/태국어 이름, 상점·거래소 필터용으로 보임). 배열 순서 그대로:
```
all · weapon · weaponFighter · sword · axe · mace · weaponAron · sword2 · axe2 · mace2 · polearm · weaponMagician · weaponBomby · staff
· weaponArcher · bow · longbow · weaponRogue · dagger · subWeapon · weaponVampire · magicHammer · weaponGuarder · thunderHammer · weaponErif · fireGauntlet
· armor · metalArmor · metalCap … metalFoot · clothArmor · cloth(Cap…Foot) · softLeatherArmor · softLeather(Cap…Foot) · hardLeatherArmor · hardLeather(Cap…Foot)
· subArmor · back · accessory · ring · necklace · ear · consume · food · potion · scroll · gem
· recipe · blacksmithRecipe · tailoringRecipe · metalsmithRecipe · alchemyRecipe · cookingRecipe
· ingredient · herbs · ore · wood · cookingIngredient · metalBar · tailoringIngredient · starDust · blacksmithIngredient · metalsmithIngredient · extraIngredient
· furni · overlay · misc
```
상위(weapon/armor/accessory/consume/recipe/ingredient) → 하위 순서로 놓여 있어 트리로 읽힌다 — **트리 관계 자체는 LIKELY** (상위 분류를 계산하는 코드는 미추적).
직업 계열 이름은 StringBag (K): weaponFighter 전사, weaponAron 아론, weaponMagician 마법사, weaponBomby 타니, weaponArcher 궁수, weaponRogue 도적, weaponVampire 뱀파이어, weaponGuarder 나린, weaponErif 에리프.
ItemTable 에 ItemCategory 값 필드는 없다 → 아이템 → 카테고리는 ItemClass(+b43 재질) 로부터 유도해야 함 (LIKELY).

ItemClass 기준 실제 레코드 수 (T1, 상위만; 전체는 `item-crosstab.json`):
```
장비(201)       방어구: cap 1850 · upper 1518(+onepiece 425, hood 60) · foot 1435 · lower 1432 · glove 995 · back 692 · subArmor 217
                장신구: ear 410 · ring 373 · necklace 328      얼굴 장식: eye 208 · mouth 374 · skin 150
                무기: dagger 335 · sword 312 · staff 273 · bow 271 · subWeapon 255 · sword2 238 · fireGauntlet 148 · magicHammer 145
                      axe 144 · thunderHammer 122 · mace2 121 · mace 120 · longbow 116 · wand 113 · polearm 112 · axe2 131
                      gun/thrown/spear/crossbow 각 100 (TEST 이름 다수) · book 31 · 채집 도구 5
치장(251)       위와 같은 부위 + hair 221 · body 71 · expression 174
소비(203 외)    itemCapsule 1344 · potion 372 · overlayEnchantScroll 280 · food 271 · vehicleCapsule 150 · titleScroll 98 · enchantScroll 85 …
재료(204)       extraIngredient 126 · blacksmithIngredient 95 · cookingIngredient 75 · ore 53 · herbs 43 · tailoringIngredient 43 …
제조법(205)     tailoring 143 · metalsmith 143 · blacksmith 84 · cooking 77 · alchemy 49
보석(206)       gem 587 · magicStone 303 · coin 41
가구(207) 396 · 몬스터 카드(208) 202 · 버디몬(252) 7 · 뷰티/편의(253) · 이벤트(301/302/304/307) · 개발용(399)
ItemClass 없음  2692 (202 드롭 재료 268, 231 퀘스트 1789, 이벤트 일부)
```

## 7. 상태 목록

**CONFIRMED**: 레코드 구조·전 레코드 clean 디코드, T1=T2 ItemTable, enum 배열 위치 = 값 (서비스 7/7), ID SS = 장비 종류·리소스 경로·아이콘,
b45 ItemClass, b43 ArmorMaterial, b28 사용 스킬, b30 사용 시간, b32 사용 효과 (퀘스트 진행·아이템 지급), b53 가격 (구매가, 판매 = 1/4), b2 가 ItemTable 참조라는 사실, b48 값↔종류 대응.
**LIKELY**: b0 이름, b1 설명, b8 최대 중첩, b9 귀속, b15 퀘스트 아이템, b29 스킬 레벨, b31 사용 동작명, b33/34 장비 버프, b35 사용 설명, b38/b44 레벨, b41 성별, b46 등급, b49/b50 스탯, b51 스킬, b52 내구도, 그룹(GGG) 이름, ItemCategory 트리 모양, 장착 슬롯이 ItemClass 로 결정됨.
**UNKNOWN**: b2 의미, b3, b5, b7, b12, b13, b16–b27·b65 플래그, b36, b37, b39, b40 (값 체계), b42, b47, b48 의 용도·enum 이름, b54–b64, b67, b68, 인벤토리 가방 결정 방식, 비장비 그룹의 SS 의미, b53 음수·1 값의 의미.

## 8. 공통 Catalog 구조 제안 (NPC/Quest/Monster/Skill 재사용)
```
analysis/catalog/
  <table>-enums.json            exe enum 배열 (이름, 값, 출처 VA)
  <table>-field-profile.json    필드 통계 (자동 생성)
  <table>-fields.json           필드 사전: {field: bN, interp, type, enum, status, evidence[]}   ← 사람이 관리
  <table>-catalog.jsonl         레코드: {id, raw:{bN: 원본값}, derived:{…, status}, xref:{…}, observed:[캡처 근거]}
  <table>-catalog.md            사람용 요약표
```
- `raw` = 원본 필드값 그대로 (해석값과 절대 섞지 않음). `derived` 각 값은 `fields.json` 의 규칙 id 와 상태를 가짐.
- `xref` = 다른 테이블 참조 (예: Item.b28 → SkillTable, Item.b32 PiQuestAchieve → QuestTable, QuestTable.b37 → Item, NpcTable.b9 → Item).
- `observed` = 캡처 세션·시각·메시지 (T1/T2 구분, 정적 데이터와 분리).
- 같은 enum 추출기(`tools/item_structure.py` 의 Exe 클래스)를 NPC·Quest·Monster·Skill 에 그대로 사용.

## 9. 다음 (확인 후)
2단계: `tools/item_catalog.py` → `analysis/catalog/item-fields.json`, `item-catalog.jsonl` (22943건, raw/derived 분리), `item-catalog.md` (분류 요약표·캡처 연결 아이템 목록).
