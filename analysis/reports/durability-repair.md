# 내구도 감소 / 수리 — 정적 분석 + T1/T2 캡처 차분 (2026-10-02)

기준 exe: T1 `EverPlanet_Free_Server/GameClient.exe`(정적 분석). 캡처: T1 4세션 + T2 4세션(`analysis/net/T*/events.jsonl`, 읽기 전용).
데이터: `extracted/T1/GameDb/@th/` 의 GameConstDb, ItemStatCalcDb, LevelDb(이 세 파일은 T1 = T2 = K 동일), `analysis/dttb-json/T1/ItemTable.json`, `ItemStatPresetTable.json`.
상태 표기: CONFIRMED(정적 코드 또는 캡처 바이트 일치) / LIKELY / UNKNOWN / NOT_OBSERVED.

## 1. 캡처 수집 결과
S2C 전 패킷에서 `[kind 3|7][u16 slot][아이템 기록]` 형태의 장비 기록 중 내구도가 있는 기록은 **98건**이고, 그중 kind 7 은 3건입니다.
98/98 모두 0 ≤ 내구도 ≤ ItemTable b52 입니다(selftest part10).

| 세션 | 패킷 | kind | 슬롯 / 아이템 | 내구도 | 의미 |
|---|---|---|---|---|---|
| T2-20260928-205605 t=120824 | PdStatArchive 76 B (로그인) | 3 | 9/10/12/16 | 30/30/30/30 | 착용 장비 기록 |
| T2-20260929-031832 t=56539 | 같은 형식 (로그인) | 3 | 9/10/12/16 | 30/30/30/30 | |
| **T2-20260929-031832 t=145156** | **PdStatArchive 52 B** | **7** | **9 (201012001), 10 (201022001)** | **29, 29** | **감소 (유일한 1건)** |
| T2-20260929-191400 t=71251 | 로그인 | 3 | 9/10/12/16 | **29**/**30**/30/30 | slot 10 이 다시 30 |
| T2-20260929-200603 t=53751 | 로그인 | 3 | 9/10/12/16 | 29/30/30/30 | |
| T1-20260930-125822 (T1-4) PrChaSelect t=54696 | | 기록 | 16 (201526001) | 29 | 수리 전 |
| **T1-4 t=629336** | **PrRepair 50 B** | **7** | **16 (201526001)** | **30** | **수리 (유일한 1건), 돈 −9** |
| T1-2 / T1-4 PdChaAppear | 다른 플레이어 | 3 | 9/10/12/16 | 27, 29, 30 | 참고용 (내구도 값 분포) |

- T2 kind 7 은 slot 9·10 만 바뀌었고, slot 12(foot)·16(mainHand) 은 그대로입니다.
- **slot 10 이 다음 로그인에서 30 으로 돌아온 원인은 UNKNOWN 입니다.** 캡처되지 않은 수리인지, 저장되지 않은 것인지 구분할 근거가 없습니다.

## 2. 패킷 구조 [CONFIRMED]
### 2.1 인벤토리 항목 kind 7
- 형식: `[u8 07][u16 slot][아이템 기록]`
- reader 0x44f880: 점프 표의 kind 7 이 kind 3 과 **같은 코드**(0x44f8d3: `u16 slot` + 기록 reader 0xa24f30)를 씁니다.
- 적용 0x44f440 → kind 7 은 0x44f815: 슬롯을 찾은 뒤 `cmp [item],0` 으로 **슬롯이 비어 있으면 무시**하고, 아니면 kind 3 과 같은 기록 교체(0xa24e60)를 합니다.
  → kind 7 = "이미 차 있는 슬롯의 기록 갱신", kind 3 = "슬롯 내용 설정".
- 바이트 근거:
  - T1-4 PrRepair 의 kind 7 기록 `0d f10a030c 0400 1e00 bda4010000000000` = 수리 전 PrChaSelect 의 slot 16 기록 `… 0400 1d00 …` 에서 **내구도 u16 하나만** 다릅니다(serial 107709 포함 나머지 동일).
  - T2 kind 7 기록 `05 2133fb0b 0400 1d00` = 로그인 kind 3 기록 `… 0400 1e00` 에서 내구도만 다릅니다.

### 2.2 아이템 기록 (reader 0xa24f30)
PrChaSelect, kind 3, kind 7 이 **모두 같은 구조**입니다. 장비 장착/해제(equipment-move.md)에서 보존하는 `Inventory.records` 와 같은 바이트입니다.

| flags 비트 | 필드 | 저장 위치 |
|---|---|---|
| 0x01 | `u32 item` (ItemTable ref) | +0 |
| 0x02 | `vint count` (없으면 1) | +4 |
| 0x04 | 장비 하위객체 (0xf0 B 객체, reader 0x974e90) | +0x20 |
| 0x08 | `u64 serial` | +8 |
| 0x10 | `u16`, `u16` | +0x10, +0x12 |
| 0x20 | 4 B | +0x14 |
| 0x40 | 4 B | +0x18 |
| 0x80 | `vint` | +0x1c |

### 2.3 장비 하위객체 (reader 0x974e90)
| sub 비트 | 필드 | 저장 위치 | 상태 |
|---|---|---|---|
| 0x001 | `u32 ItemStatPreset id` (테이블 0xea4590) | +8 | CONFIRMED |
| 0x002 | `u8` | +0xc | 의미 UNKNOWN |
| **0x004** | **`i16 내구도`** (movsx) | **+0xe** | **CONFIRMED** |
| 0x008 | `u8` | +0x10 | 의미 UNKNOWN |
| 0x010 | `u8` | +0x11 | 의미 UNKNOWN |
| 0x020 | 가변 길이 (0x9751b0) | +0x14 | **UNKNOWN** |
| 0x040 | 소켓: `[u8][u8 n]` n×`[u8 idx][u32 gem item]` (0x973fc0) | +0x24, +0x28+idx×4 | 구조 CONFIRMED, 수리 비용 영향 UNKNOWN |
| 0x080 | `u32` | +0x3c | 의미 **UNKNOWN** |
| 0x100 / 0x200 / 0x400 | 가변 길이 (0x9740e0 / 0x974490 / 0x974250) | +0x40 / +0x88 / +0xb0 | **UNKNOWN** |

내구도 앞에는 고정 길이 필드(sub 0x1, 0x2)만 있으므로, 어떤 기록에서도 내구도 위치를 찾고 고칠 수 있습니다.

### 2.4 최대 내구도는 패킷에 없음 [CONFIRMED]
- 기록에는 내구도 값 하나만 있습니다. **최대 내구도 필드는 wire 에 없습니다.**
- 클라 비용 함수 0x9933a0 은 아이템 정의의 **+0xfc** 를 최대값으로 읽습니다(`<= 0` 이면 비용 0, `내구도 >= +0xfc` 이면 비용 0).
- +0xfc = **ItemTable b52** 입니다. 근거: `tools/item_struct_offsets.py`(DTTB 리더 Unicorn 실행) → `analysis/catalog/item-struct-offsets.json` 의 b52 → 0xfc.
- 캡처 일치: 201526001·201012001·201022001·201032001·201402001 = 30, 201047003 = 40(T1-4 kind 3 에서 내구도 40).

### 2.5 이전 해석 정정
- 이전 문서에 있던 `[u16 dur][u16 max]` 해석은 **틀렸습니다**. `04 00 1e 00` 의 첫 u16(0x0004)은 최대 내구도가 아니라 **하위객체 sub 플래그**입니다.
- 반례:
  - `14 00 28 00 02` = sub 0x14 (내구도 40 다음에 sub 0x10 의 u8)
  - `05 04 4d7b8900 1e00 …` = sub 0x405 (preset u32 다음에 내구도)
- 또, T2 로그인의 76 B PdStatArchive 는 kind 3 입니다. kind 7 은 T2-031832 t=145156 의 1건뿐입니다.

### 2.6 PqRepair / PrRepair
- **PqRepair**: `[u32 type][u32 slot]`. 객체 +0xc / +0x10, 생성 함수 0x9577e0. 호출처 3곳:

| type | 호출처 | 상태 |
|---|---|---|
| **4** | IfRepairList 0xa8c17e: `push slotIdx; push 4` (단일 슬롯). 캡처 `[4][16]` | **CONFIRMED** |
| 5 | IfRepairEquip 0x79b580 `push 0; push 5`(직전 함수가 착용 30칸 비용 합산), IfRepairList slotIdx == −1 | LIKELY (착용 전체 수리). 응답 형식은 캡처 없음 |
| 6 | IfRepairList slotIdx == −2 | UNKNOWN |

- **PrRepair**: `[u32 result][인벤토리 블록 (mask 000000000000000000000000040000)]`.
  - T1-4 캡처: `[0]`, count 2, kind 7 (slot 16 전체 기록, 내구도 30), kind 1 (vint −9).
  - 서버 빌더 `messages.pr_repair` 로 **바이트 동일** 재구성 [CONFIRMED].
- **감소 패킷 (T2)**: `PdStatArchive [mask 000000000000000000000200040000][00][u32 player][u32 n][kind 7 …]`.
  - `messages.pd_stat_archive_inv` 로 **바이트 동일** 재구성 [CONFIRMED].
- GeSelfDurabilityChanged: 0x8c04b6 에서 archive mask 비트(인자 +0x1c & 0x10)가 있을 때 캐릭터 +0xd8/+0xda 두 u16 으로 생성됩니다. T2 감소 패킷에는 이 비트가 없습니다.
  - **2026-10-04 갱신: T1 서버가 보냄 (OBSERVED)** — 전투 중 `[1][1]`, 사망 `[3][−20]`. 클라 0x56fc50 이 종류별로 착용 장비 내구도를 **직접** 깎습니다 (kind 7 없이). 종류 3 = 사망 페널티 20 %. 상세: `analysis/world/features/field-death.md` 3장. 서버 구현: 사망만 (`Inventory.death_penalty`), 전투 마모 [1] 은 미구현.

## 3. 수리 비용
### 3.1 클라이언트 공식 (정적 분석으로 일반화한 부분)
`0xa24210`: `cost = count(+4) × 0x9933a0(ItemStatCalcDb, 아이템 정의, grade, 장비 객체)`

- **grade**: 장비 객체에 preset(+8)이 있으면 preset +0x10, 없으면 아이템 정의 +0xc8.
  - preset +0x10 = ItemStatPresetTable **b3** (DTTB 리더 Unicorn 실행으로 확인)
  - +0xc8 = ItemTable **b46**. b46 이 없으면 기본값 **1 (common)** (같은 방법으로 201526001 등에서 확인)

`0x9933a0`:
```
max = def+0xfc (b52);  max <= 0 → 0;  dur(+0xe) >= max → 0
loss = f32(1 − dur/max)
gem  = 1.0 + Σ GameConstDb RepairCost[gem grade]  (소켓 +0x28..+0x38, GameConstDb +0x50c + grade×4)
mult = (+0x3c != 0) ? 1.05 : 1.0                   (상수 0xd99568 / 0xd8f6ec)
c    = f32(value × ItemStatCalcDb[+0x43c + grade×4] × loss × gem × mult)
cost = max(1, ceil(c))                             (0x421760 → CRT ceil 0xc2d130, ftol)
```
- +0x43c + grade×4 = repairCostModRate_Common(+0x440) … Relic(+0x454). 로더에서 오프셋을 확인했습니다. 값: 0.3 / 0.45 / 0.6 / 1.5 / 3.0 / 4.5.

`value = 0x9928b0(def, 0)`:
```
slot = 0x521bb0(ItemClass b45, overlay b19);  −1 → 0
lvl  = clamp(b44(+0xc0), 0, LevelDb 최대);  v = f32(LevelDb.ev[lvl] × shopPriceEvMultiply(67) + shopPriceInit(−340))
무기 클래스 (0x5994b0)        → × itemValueModRate_{Onehand 1, Twohand 2, Subhand 3, Throw 4, Longbow 5}  (+0x2f4 + t×4)
클래스 39-45, 48, 50          → × itemValueModRateEquipSlot_[slot]  (+0x278 + slot×4: Cap 7, Glove 8, Upper 9, Lower 10, Back 11, Foot 12, SubHand 17)
장신구 (0x599530)             → × itemValueModRate_{Ring 1, Necklace 2, Ear 3}  (+0x30c + t×4)
value = trunc(v × 0.01 + 0.5) × 100
```
- 모든 오프셋 ↔ 키 매핑은 ItemStatCalcDb 로더(0x98f…–0x991…)의 `push key` → `movss [reg+off]` 에서 추출했습니다.

### 3.2 실제 캡처 대조 (1건만)
- T1-4 201526001(ItemClass 37 = 무기 유형 2 Twohand, b44 = 1, grade 1 common, 소켓 없음, +0x3c 없음), 내구도 29/30:
  - value = (17×67 − 340) × 1.0 = 799 → trunc(8.49) × 100 = **800**
  - c = 800 × 0.3f × f32(1/30) = 8.0000007 → f32 로 8.00000095 → **ceil 9** = 캡처 −9 와 **일치**
- 정수 계산으로는 8 이 나옵니다. f32 반올림까지 재현해야 9 가 됩니다.
- LevelDb ev 인덱스 = 레벨: ev[1] = 17 일 때만 9 와 맞습니다(0 부터 세면 10~11). 이것도 이 1건으로만 확인했습니다.

### 3.3 일반화 범위
- **캡처로 검증된 것**: grade common, 무기 Twohand, 아이템 레벨 1, 1/30 손실, 소켓·+0x3c 없음 — 이 1점뿐입니다.
- **정적 분석으로만 맞춘 것** (캡처 미검증): 다른 grade(preset grade 포함), 다른 무기 유형, 방어구 부위, 장신구 계수, 다른 레벨, 손실 비율 > 1/30, 수량 곱.
- **서버가 수리를 거부**하는 경우 (UNKNOWN): 소켓 보석 있음, +0x3c ≠ 0, sub 0x20 이 있는 기록(소켓 위치를 알 수 없음), 로더에 계수가 없는 부위/장신구 유형.

## 4. 내구도 감소 규칙 — LIKELY / UNKNOWN
- **GameConstDb** (T1 = T2 = K): durabilityLossChanceAtk 0.005, AtkLvlPenalty 0.005, Def 0.01, DefLvlPenalty 0.01, DeathPenalty 20, DeathPenaltyProtected 14.
  - 클라는 GameConstDb +0x1a4~+0x1b8 에 로드만 합니다(로더 0x62a1b4…).
  - 싱글턴 0xea4608 을 읽는 곳 근처에서 이 오프셋을 쓰는 코드는 찾지 못했습니다(휴리스틱 검색) → 서버 측 값으로 판단 (LIKELY).
- **T2 관찰 (1건)**: kind 7 직전까지 플레이어 피격 14회(몬스터 스킬 0x1f731e/f), 대상이 있는 공격 약 9~10회. 마지막 피격(t=100137) 후 **약 45초 뒤**(t=145156)에 상의·하의가 동시에 −1 됐고, foot·mainHand 는 그대로였습니다.
- **T1 관찰**: 대상이 있는 공격 33회, 피격 0회 → 감소 0건.
- 따라서 다음은 모두 **UNKNOWN** 입니다: 발생 조건(공격/피격/주기), 시점(즉시 vs 지연), 대상 아이템 선택, 감소량, LvlPenalty·DeathPenalty 적용 조건, slot 10 이 30 으로 돌아온 원인.

## 5. localhost 구현 (tools/local_server)
- `inventory.parse_record / with_durability / max_durability / item_value / preset_grade / repair_cost / game_const`
- `Inventory.durability / set_durability / wear / repair`: 기존 `records`(PrChaSelect 원본 기록, 장비 이동 시 함께 교환)를 그대로 쓰고, **내구도 u16 만 수정**합니다.
- `ep_server.on_PqRepair`: 캡처 재생을 제거하고 일반 처리로 바꿨습니다.
  - type 4 = 단일 슬롯 (CONFIRMED)
  - type 5 = 착용 0..29 슬롯 전체 (LIKELY. 여러 kind 7 + 돈 1개 응답은 캡처 없음)
  - type 6 = 응답 안 함 (UNKNOWN)
  - 수리할 것 없음 / 거부 = 응답 안 함 (오류 코드 UNKNOWN)
  - 돈은 서버가 추적하지 않습니다(부족 여부는 클라가 검사).
- **내구도 감소 (`--durability-loss gameconst`, 기본값)**: 응답한 공격 1회마다 durabilityLossChanceAtk 로 굴려 mainHand 를 −1 합니다.
  - **이것은 원본 규칙이 확정된 것이 아닙니다.** GameConstDb 키 이름에서 추정한 **테스트용 구현**이며, 대상 아이템(mainHand)·시점(즉시) 모두 근거가 없습니다.
  - `player_hit_taken`(ChanceDef × 방어구 슬롯)은 호출하는 곳이 없습니다(몬스터 공격 미구현).
  - 끄기 `--durability-loss off`. 테스트용 `--durability-loss-scale`, `--dur-set 16=20,9=25`(구역 진입 시 kind 7 로 알림).

## 6. 검증
`python tools/local_server/ep_selftest.py` (저장소 루트): 수정 전 ALL OK → 수정 후 **ALL OK**. [정정 2026-10-02] 처음에는 part10 이 main 에 연결되지 않아 단독 실행으로만 확인했음 → 연결 후 전체 실행에서 ALL OK. part6 재구성 **154 동일**(기존과 같음), part7 AI 2100 동일, **part10 신규 OK**.

part10 내용:
- 캡처 기록 98/98 파싱, 내구도 ≤ b52
- T1-4 PrRepair 바이트 동일 재구성 (비용 9)
- T2 kind 7 PdStatArchive 바이트 동일 재구성
- 착용 4개의 비용 단조성
- stub 연결에서 `--dur-set` / type 4 / 재수리 무응답 / 감소(공격·피격) / type 5 / type 6 무응답 → 생성 패킷 5개 원본 리더 디코드 OK

part3 서버 기동 인자에 `--durability-loss off` 를 추가했습니다(재현성 목적).

실제 클라이언트에서 수리 UI·비용 표시를 확인하지는 **않았습니다**.

## 7. UNKNOWN 목록
- 감소 규칙 전체 (§4), slot 10 이 30 으로 돌아온 원인
- PqRepair type 5 응답 형식, type 6 의미
- PrRepair 오류 결과 코드
- 보석 비용 계수(RepairCost grade 인덱스 대응), +0x3c 의미, sub 0x02/0x08/0x10 의 u8 의미, sub 0x20/0x100/0x200/0x400 구조
- ~~GeSelfDurabilityChanged 를 서버가 보내는지~~ → T1 이 보냄 (2026-10-04). 종류 1 [1][1] 전투 마모의 발생 규칙은 UNKNOWN
- 내구도 0 일 때의 효과 (클라 문자열 durabilityZero 만 존재)
