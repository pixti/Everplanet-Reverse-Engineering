# 원본 전투(피해) 공식 — 클라 함수 실행으로 확인 (2026-10-07)

출처: T1 GameClient.exe(보호 없음) `0xa02fc0` → 회피 판정 `0xa04030` → 물리 `0xa030f0` / 마법 `0xa039b0`.
K 덤프에도 같은 모듈이 있습니다. `tools/combat_emu.py`가 원본 `0xa030f0`을 Unicorn으로 실행합니다(selftest part37).

## 구조 (CONFIRMED, 정적 + 에뮬레이션)
- 엔티티 +0x2c 레벨, +0x3c부터 CombatStat 블록 (CombatStatPresetDb 순서: maxHp, maxMp, physMeleeDamage, physRangeDamage, mainWeaponDps, mainWeaponVar, mainWeaponSlowness, subWeaponDps, physHit, physCrit, physDodge, physBlockChance, physDefense, …흡수…)
- 기본 피해 = (mainWeaponDps + subWeaponDps + 스킬값) × physMeleeDamage(원거리는 physRangeDamage) × 0.01 × 무기속도(또는 스킬 값) × SrDamage 배율 × (1 ± mainWeaponVar)
- 감소율 r = 0.25 × 방어도 / (27 × 공격자레벨 + 150) + 방어자 흡수(physMeleeAbsorbBonus) + **0.05 × (방어자레벨 − 공격자레벨)**
- r을 [−0.1, 상한]으로 제한 (상한: 플래그에 따라 0.7 / 1.0), 최종 = 버림(기본 × (1 − r))
- 에뮬레이션 결과: 방어도 200 @L10 → ×0.88, 400 → ×0.76, 흡수 0.25 → ×0.75, 방어자 +2/+4/+10/+20레벨 → ×0.89/×0.79/×0.50/×0.0, 공격자 20레벨 위 → ×1.10
- 회피 항: 0.15 × physDodge / (4.8 × 레벨 + 120) 등 레벨 기반 명중·회피·막기·치명 판정 (서버에는 아직 미반영, 기존 회피율 16.7% 유지)

## T1 프리서버와의 비교
T1 피격 400건은 **레벨 차 항을 뺀 같은 공식**과 맞습니다(3010004 L5 vs L9: 예측 5.0 / 관측 5.1). 즉 T1 서버의 단순화로 보입니다.

## Localhost 적용
- `--damage-model original`(기본): 몬스터 → 플레이어에 위 공식 사용. 몬스터 = DefaultPreset[레벨] × 프리셋 damageMultiplier × 등급 damageModRate, 플레이어 흡수 0(LevelInfo에 없음), 방어도 = LevelInfo pdef(미보고 시 210), 상한 0.7(플레이어 방어자 LIKELY)
- `--damage-model t1fit`: 이전 피팅 모델
- 예 (L48 방어도 210): L22 몬스터 31 / L50 130 / L82 184 (이전 79 / 70 / 74)

## 2026-10-07 (3) 판정까지 원본 함수로
- 서버가 매 타격마다 원본 0xa030f0을 Unicorn으로 실행합니다(`world_state.monster_hit_client`, 약 0.25 ms). 회피·막기·치명타(×2)·피해가 모두 클라 코드 결과입니다.
- 입력: 몬스터 = DefaultPreset[레벨] (근접·원거리 피해 × 프리셋 배율 × 등급 배율), 플레이어 = 레벨 + LevelInfo pdef / pdod / pbc / pdcb (미보고 시 pdef 210, pdod 6×레벨+40 — 대략값). 필드 플래그 0 (감소 상한 1.0).
- 예 (L48): L82 → 회피 0 · 치명 32% · 평균 244 / L50 → 회피 11% · 142 / L22 → 회피 73% · 막기 13% · 피해 1.
- 서버 시작 시 에뮬레이터를 미리 로드합니다(첫 타격 지연 방지). 실패하면 t1fit 모델로 자동 전환합니다.
