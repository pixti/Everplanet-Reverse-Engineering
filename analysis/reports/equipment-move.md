# 장비 이동 (착용/해제) — 클라이언트 정적 분석 (2026-10-01)

기준 exe: T1 `EverPlanet_Free_Server/GameClient.exe` (K 클라와 메시지 read/write 코드 동일, korean-client-message-compare).
T1 캡처에 PqInvenMove / PrInvenMove 는 **0건** — 아래는 전부 클라이언트 코드(정적 + 원본 리더 Unicorn 실행)에서 확정한 것.

## 1. 요청 / 응답 구조 [CONFIRMED]
| 메시지 | 구조 | 근거 |
|---|---|---|
| PqInvenMove | `[u32 from][u32 to][i32 n]` (n = -1 = 슬롯 전체) | writer 0x6f8cf0: +0xc 에서 12 바이트 raw |
| PrInvenMove | `[u32 result][archive]` | reader 0x6fca20: u32 +0xc, archive reader 0x975ab0 |
| 인벤토리 항목 kind 6 | `[u16 a][u16 b][vint n][u32 item a][u32 item b]` | reader 0x44f880, writer 0x44fa30 |

인벤토리 항목 kind 전체 (reader 0x44f880 / 적용 0x44f440):
1 돈 += vint · 2 vint(+8) · 3 슬롯 = 아이템 기록 · 4 슬롯 수량 += vint · 5 n==-1 또는 ≥수량 → 슬롯 비움, 아니면 수량 -= n ·
**6 이동**: n==-1 또는 ≥수량 → 두 슬롯 기록 통째 교환(0x44f360, 착용 목록 갱신), 아니면 n 개를 b 로(같은 아이템이면 합산, 빈 칸이면 복제) 후 a 에서 감소 ·
7 차 있는 슬롯의 기록 갱신(reader = kind 3 과 같은 `[u16 slot][아이템 기록]`, 적용 0x44f815 = 빈 슬롯이면 무시; PrRepair·내구도 감소, durability-repair.md) · 8 u8×3 · 9 u8. kind 6 의 아이템 ref 2개는 적용에 쓰이지 않음 → **응답에 아이템 기록 재직렬화 불필요**.

## 2. 슬롯 번호 [CONFIRMED] (0x4502f0, 0x4503a0)
- 0..199 = 착용 (EquipSlotType, 유효 < 인벤토리 +0xc = 30)
- 200..1399 = 가방 6 개 (200 단위, 유효 = (slot-200)%200 < 가방 크기 24)
- 1400.. = 종류 3 (창고, < +0x14)
PrChaSelect: `[u16 198]` + 198 기록 = 착용 30 + 가방 6×24 + 24 (1400..). 기록 경계는 원본 리더 실행 로그로 분리 (extract_t1_inventory.py).

EquipSlotType (이름 표 0xe7e738, 값 = 인덱스-1): 0 body 1 hair 2 eye 3 skin 4 mouth 5 ear 6 expression 7 cap 8 glove 9 upper
10 lower 11 back 12 foot 13 neck 14 finger1 15 finger2 16 mainHand 17 subHand 18 capOv 19 gloveOv 20 upperOv 21 lowerOv
22 backOv 23 footOv 24 neckOv 25 finger1Ov 26 finger2Ov 27 mainHandOv 28 subHandOv 29 earOv. 캐릭터 착용 13/13 일치.

## 3. ItemClass → 착용 슬롯 [CONFIRMED] (0x521bb0, 점프 표 0x521cd0 / 0x521c8c; 더블클릭 장착 0x8112b4 가 사용)
인자 = 아이템 기록 +0xc4 (ItemClass = b45), +0x44 (isOverlayEquip = b19). 오버레이면 치장 슬롯.
무기 16-34·36-38 → mainHand(16)/27 · subWeapon 35, subArmor 39, book 57 → subHand(17)/28 · upper/onepiece/hood 40-42 → 9/20 ·
lower 43 → 10/21 · foot 44 → 12/23 · cap 45 → 7/18 · glove 48 → 8/19 · back 50 → 11/22 · ear 47 → 5/29 · neck 56 → 13/24 ·
ring 55 → 14/25 (finger1 이 차 있으면 finger2: 0x4f7543) · eye 46 → 2 · mouth 49 → 4 · hair 51 → 1 · body 52 → 0 · skin 53 → 3 · expression 54 → 6. 그 외 → -1 (장착 불가).

## 4. 장착 조건 [CONFIRMED 코드 / 필드 대응은 표기대로] (0x99ad10 → 0x99ad40(item, gender, job, level))
- +0xa8 성별 ≠ 0 이고 캐릭터와 다름 → 0x1e (b41, CONFIRMED 오프셋) — **서버는 미검사**: 캐릭터 성별 인코딩 UNKNOWN
- +0x98 직업 목록 비어있지 않고 직업 없음 → 0x1d (b40 = [n, 직업 id 바이트], LIKELY: 나린 장비 0x1f-0x24, 캐릭터 직업 31)
- +0x90 최소 레벨 > 캐릭터 레벨 → 0x1b (b38, CONFIRMED)
- +0x94 최대 레벨 ≠ 0 이고 < 레벨 → 0x1c (b39, LIKELY)
(오프셋 ↔ bN: tools/item_struct_offsets.py → analysis/catalog/item-struct-offsets.json)

## 5. 송신 전 클라이언트 검사 (0x957d00)
슬롯 유효·잠금(0x94a790) · 출발 슬롯 아이템 존재 · 착용 슬롯에서 꺼낼 때 n == -1 필수 · 슬롯 0/1/6 은 0x657580(6) 추가 상태 검사 ·
가방으로 갈 때 아이템 가방 종류(+0x134)와 목적 가방 종류(0x450220) 불일치 → 맞는 가방 빈 칸(0x450270)으로 목적지 변경, 없으면
'cannotRemoveEquippingBagFull' · 교환되는 상대 아이템 장착 가능 검사(0x99ad10 → 'notAvailableEquipItem') · 무기/보조무기 해제 시
가방 부족 'cannotRemoveWeaponBagFull' / 'cannotRemoveSubWeaponBagFull' · 퀘스트 아이템 창고 금지 · 여러 이동은 목록으로 순차 송신(0x957ae0).

## 6. 서버 구현 (tools/local_server)
inventory.Inventory: 착용 0..29 + 가방 + 창고 슬롯, PrChaSelect 원본 기록(serial·내구도·프리셋·랜덤 스탯 바이트) 보존, move() = kind 6 적용 의미 그대로.
검사: 슬롯 유효, 출발 아이템, 착용 슬롯 = §3 규칙 + 직업 + 최소/최대 레벨, 가방 슬롯 = 가방 종류. 응답 PrInvenMove[0][kind 6 항목].
## 7. UNKNOWN
PrInvenMove 오류 결과 코드(거부 시 응답 안 함) · 장비 변경 후 서버 스탯/외형 패킷(클라가 자체 계산, T1 근거 없음) · 성별 검사 · 0x657580(6) 상태 ·
아이템 기록은 하나의 형식(reader 0xa24f30: `[u8 flags]` 1 item · 2 count · 4 장비 하위객체 · 8 serial …)이고, 장비 하위객체(0x974e90)는 `[u16 sub]` 플래그로
필드가 정해집니다(sub 1 preset u32 · 2 u8 · **4 i16 내구도** · 8/0x10 u8 · 0x20/0x100/0x200/0x400 가변 = UNKNOWN · 0x40 소켓 · 0x80 u32).
[정정] 이전의 "장비는 내구도 u16 2개" 는 틀렸습니다. 첫 u16 은 sub 플래그이고, **최대 내구도는 패킷에 없습니다**(ItemTable b52, +0xfc). 상세 durability-repair.md §2.
새 장비 아이템 생성(kind 3 전체 기록)은 가변 sub 필드 때문에 여전히 미구현입니다.
