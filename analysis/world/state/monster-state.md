# 몬스터 상태 판정표

기준일 2026-10-03. 출처: `[K]` · `[T1]` · `[T2]` · `[Localhost]`.

| 항목 | 전달 / 데이터 | 판정 | 근거 | Localhost |
|---|---|---|---|---|
| 레벨 | PcMonsterAppear `u8`, 스폰 지점 min~max | **CONFIRMED** | [T1] 532/532 | 구현 |
| 최대 HP | CombatStatPresetDb DefaultPreset[레벨].maxHp × 프리셋 hpMultiplier (MonsterTable b7) × GameConstDb hpModRate_등급 | **CONFIRMED** | [T1] 등장 HP 663~664/667 일치 (3건 = 피해 상태, 1건 ANOMALY) | 구현 |
| 현재 HP | PdStatArchive (몬스터) | **CONFIRMED** | [T1] 피격마다 새 HP | 구현 |
| 등급 (일반 · 숙련 · 미니보스 …) | PcMonsterAppear rank 바이트 (+12), 스폰 지점 spawnVeteranPb | **CONFIRMED 2 = 숙련 (Veteran, HP × 2), 4 = 미니보스 (MiniBoss, HP × 9)** | [T1] 10-04 지붕 없는 동굴: 숙련 동굴게·물고기 비늘뱀 L11 HP **280 = 140 × 2** ✔ (사용자 UI '숙련'), 큰 발 물고기 L10 rank 4 HP **1161 = 129 × 9** ✔ (GameConstDb hpModRate_MiniBoss 9). Chief 4 · Boss 12 배수 미관측 | 숙련 구현, 미니보스 미확인 |
| 이동 속도 (걷기/달리기) | MonsterTable 속도 | **CONFIRMED** | [T1] AI 패킷 속도 2016/2016 일치 | 구현 |
| AI 상태 (배회 · 경계 · 추격 · 귀환 · 사망) | PdIntelChangeState, PcIntel* | LIKELY | [T1][T2] (`monster-move-analysis.md`, `monster-spawn-ai-check.md`) | 구현 |
| 선공 여부 | MonsterTable b11 | LIKELY | [T1] | 구현 |
| 탐지 · 이탈(leash) 거리 | ? | SUSPECTED (값) | [T1] 3/3 귀환 관측 | 추정값 |
| 공격 (플레이어에게) | **서버 계산** → PdSkillCast (몬스터 스킬, 예 2061341 도둑 슬라임의 평타) + 플레이어 PdStatArchive (HP + 피해 기록: 피해량 vint/u8, 공격자, 스킬) | **CONFIRMED** | [T1] M-002 14/14 (C2S 없음) · [T2] 7 | **없음** |
| 공격력 · 공격 주기 · 사거리 | 도둑 슬라임: 피해 2~3 (L4~5 수습 뱀파이어 상대), 주기 2~3 s | 관측 (공식 UNKNOWN) | [T1] M-002 | 없음 |
| 방어력 | ? | **UNKNOWN** | | 없음 |
| 소환 몬스터 | 리액터 PiMonsterSpawn → PcMonsterAppear (엔티티 **0x50xxxxxx** 대역) + PdZoSay (소환 대사) + `@smoke` | **CONFIRMED** (1회) | [T1] B-150 화로 → 비늘 피위 | 없음 |
| 깨우기 (리액터) | PiMonsterAwake [몬스터 ID 0 = 아무나][반경 f32 5.0] → 근처 몬스터 PdIntelChangeState 4 → 5 (추격) | **CONFIRMED** (1회) | [T1] B-151 광맥 → 들뜬 복어 | 없음 |
| 사망 → 제거 | PdIntelChangeState(dead) → ~2 s 후 PcZoRemove | **CONFIRMED** | [T1] 1.5~2.8 s (33회) | 구현 |
| 리스폰 시간 | 스폰 지점 regenTime (맵 데이터) | LIKELY | [K] 맵 파일 | 구현 |
| 리스폰 위치 | 실서버: 새 위치 | LIKELY | [T1] | 캡처 위치 재사용 (차이) |
| 처치 EXP | mobs(몬스터L, 캐릭L) × XP_RATE | LIKELY | [T1] | 구현 |
| 드랍 | MonsterTable b31 일반 드랍 (확률 raw / 1048576) + PiQuestFilter 퀘스트 한정 드랍 · 마블 = moneyDropProb 0.7 확률로 round(LevelDb ev[몬스터L] × 0.4) | **CONFIRMED** (확률 표기) | [K]=[T1]=[T2] 같은 raw · [T1 UI] 파란슬라임 맑은 눈물 33.3 % = 349525/1048576 · [T1] 처치 8회: 눈물 3, 마블 7 ×7 (ev 17 × 0.4 = 7 ✔) | 구현 (같은 데이터) |

## 알려진 Localhost 차이
- **순간이동처럼 보이는 현상**: 서버와 클라의 위치 불일치 → 귀환(leash) 시 위치 보정 (memory 2026-10-02, `monster-spawn-ai-check.md`). T1 이동 패킷 시간 간격과 비교 필요.
- 리스폰 위치가 캡처 위치 고정.
- 몬스터 공격 없음.
