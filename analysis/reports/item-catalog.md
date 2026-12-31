# Item Catalog — Data Catalog 2단계 결과 (2026-09-30)

생성: `python tools/item_structure.py && python tools/item_catalog.py` (언제든 재생성, 입력 무수정).
기준: T1 ItemTable 22,943건 (T2 와 dttb 바이트 동일), 구조 근거는 `item-table-structure.md`.

## 1. 결과물

| 파일 | 내용 |
|---|---|
| `analysis/catalog/item-catalog.json` (55 MB) | 22,943 항목: `raw` (b0–b68 원본 그대로) / `classification` / `properties` / `xref` / `observed` 분리 |
| `analysis/catalog/item-catalog.csv` (15 MB, UTF-8 BOM) | 22,943 행: 해석 열 (각 해석 열 옆에 `bN_…_raw` 원본값·`…_status`) + 원본 `b0`–`b68` (JSON 텍스트) |
| `analysis/catalog/item-field-definitions.json` | b0–b68: `raw_field`, `interpreted_field`, status, evidence, enum, 통계 |
| `analysis/catalog/item-category-tree.json` | ItemCategory 83: value, name, enum_source, `value_status` / `parent`·`path`·`hierarchy_status` 분리 |
| `analysis/catalog/item-catalog-verify.json` | 검증 결과 |
| 보조 | `analysis/dttb-json/T1/*.json` (T1 전 테이블 디코드, 0 not clean — 교차참조용), `item-enums.json`, `item-field-profile.json`, `item-crosstab.json` |

해석값 규칙: 모든 해석값은 `raw_field` + `raw_value` 를 같이 가진다. enum 해석은 `enum` 이름 + `enum_source` (exe 배열 VA·인덱스) + 상태.
빈 값 = 근거 없음 (UNKNOWN). 예: 무기 플래그가 비어 있으면 "무기 아님" 이 아니라 "근거 없음".

## 2. 검증 — 전부 통과
| 항목 | 결과 |
|---|---|
| 행 수 (catalog / ItemTable / CSV) | 22,943 / 22,943 / 22,943 |
| ID 중복 | 0 |
| JSON round-trip (catalog.raw == ItemTable 레코드) | 불일치 0 |
| CSV round-trip (b0–b68 JSON 텍스트 → 역변환 == 원본) | 불일치 0 |
| T1 ItemTable == T2 ItemTable (레코드 전체) | 동일 |
| enum 변환 (decoded == enum[raw], raw == 원본 필드값) | 오류 0 |
| UNKNOWN 필드에서 파생된 해석값 | 없음 |
| 기존 보고서와 모순 | 1건 갱신: b2 를 UNKNOWN → LIKELY (4절). 나머지 일치 (dttb-schema 의 b0/b1/b31/b32/b35 해석, t2-action-mapping 의 판매 1/4 LIKELY) |

## 3. 22,943건 분류 결과

### 3.1 ID 그룹 (앞 3자리, 라벨 LIKELY)
| 그룹 | 라벨 | 건수 | 근거 |
|---|---|---|---|
| 201 | equipment | 9,413 | ItemClass 무기·방어구·장신구, 리소스 Avatar/Equip |
| 251 | overlay_avatar | 4,894 | 리소스 Avatar/Overlay, hair/body/expression 포함 |
| 203 | consumable_use | 2,048 | itemCapsule·potion·food·vehicleCapsule … |
| 231 | quest_item | 1,815 | b15=1 1,805건 |
| 206 | gem_stone_coin | 1,181 | gem 587 · magicStone 303 · coin 40 |
| 253 | utility_cash | 766 | beauty*·확장권·확성기 |
| 205 | recipe | 495 | *Recipe 495/495 |
| 204 | ingredient | 486 | 재료 계열 |
| 207 | furniture | 399 | furni 396 |
| 202 | misc_material | 272 | ItemClass 없음 268 (드롭 재료) |
| 208 | monster_card | 202 | monsterCard 202/202 |
| 301·302·304·307 | event | 941 | 혼합 |
| 252 | pet | 7 | |
| 399 | dev_test | 24 | K 이름 #개발용 |

### 3.2 ItemClass (b45, CONFIRMED) — 값 있음 20,251 / 없음 2,692
없음 2,692 = 231 퀘스트 1,789 · 202 드롭 268 · 기타. 상위 클래스: cap 1,850 · upper 1,518 · foot 1,435 · lower 1,432 · itemCapsule 1,344 · glove 995 · back 692 · gem 587 · onepiece 425 · ear 410 · …

### 3.3 ItemCategory 경로 (LIKELY) — 부여 11,158 / UNKNOWN 11,785
| 상위 | 건수 | 하위 (상위 건수) |
|---|---|---|
| armor | 4,504 | back 692, metal×5 1,500, hardLeather×5 968, cloth×5 614, softLeather×5 513, subArmor 217 |
| weapon | 2,843 | dagger 335, sword 312, staff 273, bow 271, subWeapon 255, sword2 238, fireGauntlet 148, magicHammer 145, axe 144, axe2 131, thunderHammer 122, mace2 121, mace 120, longbow 116, polearm 112 |
| consume | 1,302 | gem 587, potion 372, food 271, scroll 72 |
| accessory | 1,111 | ear 410, ring 373, necklace 328 |
| ingredient | 506 | extra 126, blacksmith 95, cooking 75, ore 53, herbs 43, tailoring 43, metalsmith 36, metalBar 28, wood 4, starDust 3 |
| recipe | 496 | tailoring 143, metalsmith 143, blacksmith 84, cooking 77, alchemy 49 |
| furni | 396 | |
| **UNKNOWN** | **11,785** | ItemClass 없음 2,692 · itemCapsule 1,344 · 재질(b43) 없는 방어구 부위 cap 1,163 / upper 734 / foot 733 / lower 670 / glove 335 (주로 251 치장·코스튬) · onepiece 425 · mouth 374 · magicStone 303 · overlayEnchantScroll 280 · hair 221 · eye 208 · monsterCard 202 · wand·gun·thrown·spear·crossbow (T1 ItemCategory 에 이름 없음) … |

규칙: ItemClass 이름 == ItemCategory 이름이면 그 카테고리, 방어구 부위는 b43 재질이 있을 때만 `<재질><부위>`. 그 외는 채우지 않음.
**모호 1건**: `staff` 는 배열에서 `weaponMagician, weaponBomby` 두 헤더 뒤에 있어 부모가 둘 중 어느 쪽인지 순서만으로 정할 수 없음 → `hierarchy_status = AMBIGUOUS` (현재 parent weaponBomby, alt_parent weaponMagician).

### 3.4 기타 분류
| 항목 | 값 있음 | 분포 | 상태 |
|---|---|---|---|
| 장비 종류 (ID 4–5자리, 201/251) | 14,307 | 40 종 | CONFIRMED |
| 방어구 재질 b43 | 3,665 | metal 1,570 · hardLeather 968 · cloth 614 · softLeather 513 | CONFIRMED |
| 등급 b46 | 7,192 | rare 3,072 · uncommon 3,063 · epic 787 · artifact 259 · relic 11 (없음 15,751 = 채우지 않음) | LIKELY |
| 귀속 b9 | 10,599 | bindWhenGet 6,474 · bindWhenUse 4,125 | LIKELY |
| 성별 b41 | 1,478 | female 809 · male 669 | LIKELY |
| 무기 / 방어구 / 장신구 / 소비 플래그 | 2,843 / 8,139 / 1,111 / 1,302 | ItemCategory 하위 여부 | LIKELY |
| 퀘스트 아이템 (b15) | 1,852 | | LIKELY |
| 사용 가능 (b28·b30·b32 중 하나) | 3,720 | | CONFIRMED (사용 데이터 존재) |
| 가격 b53 | 10,660 | 1 이하·음수는 의미 UNKNOWN 으로 표시 | CONFIRMED (>1) |
| 판매가 추정 b53/4 | b53>1 인 항목 | | LIKELY (2개 품목만 검증) |

### 3.5 필드 상태 (b0–b68)
CONFIRMED 6: b28 사용 스킬, b30 사용 시간, b32 사용 효과, b43 재질, b45 ItemClass, b53 가격.
LIKELY 20: b0 이름, b1 설명, **b2 리소스 원본 아이템 (신규)**, b8 최대 중첩, b9 귀속, b15 퀘스트 플래그, b29 스킬 레벨, b31 동작 이름, b33/b34 장비 버프, b35 사용 설명, b38/b44 레벨, b41 성별, b46 등급, b48 이름 없는 enum, b49/b50 스탯 목록, b51 스킬, b52 내구도.
UNKNOWN 39: b3, b5, b6, b7, b11–b13, b16–b27, b36, b37, b39, b40, b42, b47, b54–b65, b67, b68. ABSENT 4: b4, b10, b14, b66 (T1 데이터에 한 번도 없음).

## 4. 새로 확인된 것 (카탈로그 생성 중)
- **b2 = 모델/아이콘을 빌려오는 원본 아이템 (LIKELY)**: K 리소스에 자기 아이콘이 없는 장비·치장 9,195건 중 b2 가 있는 5,076건은 **5,076/5,076** 모두 b2 아이템의 아이콘이 있음. 자기 아이콘이 있는 5,112건 중 b2 를 가진 것은 31건. b2 대상의 장비 종류 일치 5,101/5,107. (클라이언트 코드는 미추적 → LIKELY.) 나머지 4,119건은 아이콘 미확인 (K 리소스 추출이 부분적일 수 있음 — "없음" 아님).
- **정적 교차참조 (T1 테이블 전체 디코드)**:
  | 참조 | 의미 | 상태 | 아이템 / 레코드 |
  |---|---|---|---|
  | NpcTable.b9 | NPC 상점 판매 목록 | CONFIRMED (표본: NPC 4010003 — T1-1 구매 203010001, localhost 구매 요청 203020001 모두 목록 안) | 1,709 / 171 NPC |
  | QuestTable.b26 | 수락 시 지급 아이템 | CONFIRMED (퀘스트 20 → 231002000 = PrQuestAccept) | 794 / 628 |
  | QuestTable.b37 | 보상 아이템 | CONFIRMED (퀘스트 18 → 203021101 = PrQuestReport) | 1,007 / 1,143 |
  | QuestTable.b38 | 아이템 참조 | UNKNOWN | 41 / 99 |
  | RecipeTable.b8 / b9·b10 | 결과 / 재료 | LIKELY | 1,047 / 940·525 |
  | AchvTable.b10, BingoTable.b2·b3 | 아이템 참조 | UNKNOWN | 106 / 12 / 61 |
- **K 이름 주의**: 비텍스트 필드는 K 와 T1 이 10건 빼고 동일하지만 **이름은 다를 수 있음** — 예: 203031003 K "신속 물약 III" / T1 "ยาน้ำเพิ่มความเร็ว I" (b28 2119009 lv1 동일). K 이름은 참고용, 원본 이름은 `raw.b0`.

## 5. 캡처 연결 (observed)
관측 145 항목 / 미관측 22,798 (**NOT_OBSERVED ≠ 사용 불가**). T1/T2 구분 기록.
| usage | 출처 메시지 | 항목 수 (T1 / T2) |
|---|---|---|
| shop_buy / shop_buy_request | PrShopBuy / PqShopBuy[1] | 1 / 1 (T2 1) |
| shop_sell / shop_rebuy | PrShopSell / PrShopRebuy | 2 / 1 |
| quest_reward / quest_accept_grant | PrQuestReport / PrQuestAccept | 5 / 1 |
| inventory_use_request / inventory_use_result / func_item_use / mount_acquired | PuCharActivity_UseItem / PrInvenUse / PuInvenUseFuncItem / PdVehicleAcquired (직전 FuncItem) | 2 / 2 / 2 / 2 |
| skill_activation | PuCharUseSkill_Buff/Heal 슬롯 사용 → (b28,b29) 일치 아이템 | T1 1 (후보 1개 → CONFIRMED) / T2 7 (후보 여러 개 → LIKELY) |
| pickup / pickup_notify / drop_spawn / ground_item_appear | PrItemGet / PdItemGet / PdItemSpawn / PdItemAppear | 2+2 / 5+7 / 5+4 / 4 |
| character_snapshot / other_character_appearance / inventory_update / repair / skill_cast_notify | PrChaSelect·PrChaList·PrChaCreate / PdChaAppear / PdStatArchive / PrRepair / PdSkillCast | 28+41 / 82 / 21+4 / 1 / T2 7 |

## 6. 특별 검증 항목
| ID | 원본 (주요) | 해석 | 캡처 | 관련 Quest/NPC/Shop | 상태 |
|---|---|---|---|---|---|
| **203010001** 배추 샐러드 | b45 2, b53 40, b8 50, b28 2111101 | food / consume/food, 가격 40, 판매 추정 10 | T1-1 구매 [0x70102001, qty 5, total 200] → PrShopBuy, 판매 → PrShopSell +50; T2-C 같은 구매 요청 | NpcTable.b9: 4010003 외 5 NPC 판매 목록, Quest 3605 b37 보상 | 가격·수량 규칙 CONFIRMED |
| **202010004** 맑은 눈물 | b53 60, b8 20, b48 17 (soft), b45 없음 | misc_material, 가격 60 | 드롭(PdItemSpawn 14)·줍기(PrItemGet 5)·판매(T1-4 +75 ×2)·되사기(−75) | 참조 없음 | 판매 1/4 CONFIRMED |
| **203020001** 하급 치유 물약 I | b45 3, b53 120, b28 2111103 | potion, 가격 120 | localhost 구매 요청 [.., 2, 1, 120] (= 1 × b53), T2 Heal 2111103 (후보 여러 개 → LIKELY) | 4010003 등 4 NPC 판매 목록, Quest 24/30/33/41… b37 보상 | 가격 CONFIRMED |
| **231002000** 파란 슬라임 주스 | b45 3, b30 2000, b32 [PiQuestAchieve(20), PiBuffAttach, PiRegionCheck] | potion 클래스·퀘스트 그룹, 사용 2000 ms | PrQuestAccept(20) 지급 → UseItem → +2000 ms PqInvenUse → PdQuestUpdateMission(20) | Quest 20 b26 (수락 지급) | CONFIRMED |
| **203080710** 초보 검은 토토 인력거 소환권 | b45 93, b9 2 | vehicleCapsule | 203065173 사용 결과 PrInvenUse 로 지급 → PuInvenUseFuncItem → PdVehicleAcquired [24000710] (VehicleTable 24000710 "Starter Black Toto Rickshaw") | 203065173 b32 후보 목록 | CONFIRMED |
| **203031003** (b28 = 2119009) | b45 3, b28 2119009, b29 1, b8 100 | potion, 사용 스킬 2119009 lv1 | T1-2 (슬롯 405)·T1-4 (슬롯 404) PuCharUseSkill_Buff 2119009 lv1 — (b28,b29) 일치 아이템 1개뿐 | Quest 17 b37 보상 (T1-2 PrQuestReport 에서 지급 관측) | CONFIRMED |

## 7. 남은 UNKNOWN (카탈로그에 빈 값으로 남긴 것)
- 인벤토리 가방 (BagCategory) 과 장착 슬롯 (EquipSlotType) 을 정하는 방식 — ItemTable 에 직접 필드 없음.
- ItemCategory 가 없는 ItemClass (itemCapsule, onepiece, hood, 얼굴 장식, 치장 부위 등) 의 상위 분류.
- b40 (직업 제한 후보), b48 용도, 플래그 b16–b27 등 39개 필드.
- b53 ≤ 1 / 음수 가격의 의미, 판매 1/4 규칙의 전체 적용 여부.

## 8. 다음
NPC Catalog 로 넘어갈 경우 재사용: exe enum 추출 (`item_structure.Exe`), T1 전 테이블 디코드 (`analysis/dttb-json/T1`), 교차참조 (NpcTable.b9 상점 목록 ↔ Item, QuestTable.b15/b32 NPC ↔ Quest), 캡처 연결 (Hello/Response/Service/GameServiceType).

## 추가 (2026-09-30, Catalog/Data Model 정리)
- b15–b27 필드 이름 확정 (클라이언트 구조: DTTB 리더 오프셋 = XML 로더 오프셋 +0x40…+0x4c, `item-flag-name-evidence.json`). **b21 = isWorldDrop** (풀 1,120 = 장비 1,072 + food/potion 48, `world-drop-catalog.md`). 동작 상태는 별도 `behaviour_status` (b15·b21 LIKELY, 나머지 UNKNOWN).
- 필드 정의 (item-field-definitions.json) 만 바뀜 — item-catalog.json / csv 행은 바이트 동일 (`catalog-regeneration-20260930.md`). 출처: T1 Thai GameDb (`catalog-provenance.md`).
