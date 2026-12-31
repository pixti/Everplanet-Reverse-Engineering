# 부서지는 구조물 (Breakable) — 나무통 · 상자

관측: T1 2026-10-04 · 지붕 없는 동굴 (i1) · 캡처 `analysis/net/T1-20261004-013539` t 8322 ~ 8417 s

## 패킷
| 순서 | 패킷 | 내용 |
|---|---|---|
| 등장 | S2C **PdBreakableAppear (68 B)** `[u32 엔티티 0x701000xx][u32 BreakableTable ID][u32 3]…[u16 x·100][u16 y·100]…[f32 x, y, z][쿼터니언]` | 맵 진입 때 몬스터·리액터와 함께. 엔티티 ID 는 몬스터와 같은 대역 |
| 공격 | C2S **PuCharUseSkill_Dd** (일반 공격 스킬 2150001 계열) 대상 = 통 엔티티, 피해 0x1B8 = 440 | 플레이어 공격 판정과 같은 패킷 (통 HP 는 표시 안 됨, **한 방에 파괴**) |
| 파괴 | S2C **PcZoRemove [엔티티]** (0.2 s 뒤) + 결과에 따라 **PdItemSpawn** | 몬스터처럼 사망 상태 (PdIntelChangeState 8) 없이 바로 제거 |

| 시각 | 통 | 결과 |
|---|---|---|
| 8403.9 | 0x70100043 평범한 나무통 (124.0, 239.0) | **마블 3** (PdItemSpawn 돈) |
| 8416.8 | 0x70100044 평범한 나무통 (236.0, 337.0) | **마블 3** |

## 데이터 — BreakableTable 14000011 '평범한 나무통' (98 종)
`b9` = 결과 표 (확률 raw / 1,048,576, 몬스터 드랍과 같은 단위):
| 확률 | 결과 |
|---|---|
| 524,288 (**50 %**) | 아무것도 없음 |
| 314,572 (**30 %**) | PiZoMoneyDrop — 마블 (관측 3, 3) |
| 199,229 (**19 %**) | **PiMonsterSpawn 3010006 검정 슬라임** (통에서 몬스터가 튀어나옴) |
| 10,485 (**1 %**) | PiItemWorldDrop — 월드 드랍 표 아이템 |
- 모델 `Gadget/Breakable/Drum01`, 타격음 · 파괴 효과 `Fx/Item/BreakableExplode01` · 파괴음

## Localhost (2026-10-05) ✅
- **등장**: K 맵 파일 `MoBreakable` (34 개 맵, 767 개) → `world_state.map_breakables`. 인스턴스 = 맵의 마지막 리액터 다음 슬롯부터 파일 순서.
  PdBreakableAppear 68 B: `[inst][BreakableTable id][03 00..00 04 00..00 (15 B)][0][1][5][1][flag][u16 x*4][u16 y*4][f32 x,y,z][f32 orient x4][f32 scale]`,
  flag = 0x01 regenTime 있음 / 0x10 없음, | 0x02 orient 있음. **T1 이타카 하늘빛 항구(513) 100 / 100 바이트 동일.**
  캡처 스냅샷이 없는 맵에서 리액터 생성과 함께 보냄.
- **파괴**: Dd 대상이 통이면 0.2 초 뒤 PcZoRemove + b9 확률표 결과 (꽝 / PiZoMoneyDrop / PiMonsterSpawn / PiItemDrop). 마블 = int(round(LevelDb ev(1) x 0.4) x 0.5) = 3 (T1 2/2).
  몬스터는 리액터 소환과 같은 0x500B0000 대역. `regenTime` (ms) 뒤 PdBreakableAppear 로 재생성.
- 실기 (K 클라, 513): 한 번 공격에 근처 통 3 개 파괴 → 화면에서 사라짐, 20 초 뒤 재등장, 통에서 3020019 소환 → 처치 → 드랍 확인.
- selftest part 26. 미확인: PiItemWorldDrop (월드 드랍 표), 통 레벨이 1 이 아닌 경우의 마블.

### 2026-10-05 실기 추가
- 샌드백 (hardBreakable + b3, 14000077/78): 맞을 때마다 피해 기록 (HP 999999), 안 부서짐 — **K 실기 OK** (숫자·타격음).
- hardBreakable 바위 (14000037): 공격으로 안 부서짐 (여는 규칙 미확인).
- **보류**: 일반 통·꽃 파괴 효과/소리가 K 클라에서 안 나옴. T1 형식 (PcZoRemove 만) · HP 0 피해 기록 추가 둘 다 안 됨 → T1 형식 유지, 클라 쪽 원인 분석 필요.
