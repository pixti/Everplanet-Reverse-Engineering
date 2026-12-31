# 데미지 공식

기준일 2026-10-03.

## 지금까지 확인된 것

| 방향 | 사실 | 판정 | 근거 |
|---|---|---|---|
| 플레이어 → 몬스터 | **클라가 데미지를 계산해서** `PuCharUseSkill_Dd` 에 대상별 HP 변화량을 담아 보냄. 서버는 `새 HP = max(0, HP + 변화량)` 을 PdStatArchive 로 돌려줌 | **CONFIRMED** | [T1] 실서버 응답 = 클라 변화량 적용 (`ep_server.on_PuCharUseSkill_Dd` 주석, 캡처 대조) |
| 플레이어 → 몬스터 | 따라서 공식은 **K 클라 코드 안**에 있음 → 정적 분석으로 찾을 수 있음 | LIKELY | 위 사실에서 도출 |
| 플레이어 → 몬스터 | 아카이브 필드 [10] 을 서버가 바꾼 경우 12/32 | 의미 UNKNOWN | [T1] |
| 몬스터 → 플레이어 | PdSkillCast(몬스터) + 플레이어 PdStatArchive HP | CONFIRMED (형식) | [T2] 피격 샘플 7 (HP 25, 31, 19 … 감소) |
| 몬스터 → 플레이어 | 계산 주체 = **서버** (클라 요청 없이 PdSkillCast + PdStatArchive 피해 기록) | **CONFIRMED** | [T1] M-002 14/14 |
| 몬스터 → 플레이어 | 공식, 랜덤 폭, 방어력 영향 | **UNKNOWN** | |
| 몬스터 → 플레이어 | 공격력 = CombatStatPresetDb physMeleeDamage[L] × 프리셋 damageMultiplier × 등급 damageModRate, 스킬 계수 = SrDamage. **피팅 모델** 흡수 X = 5.34·L + 28 (T1 460 건, 2026-10-04) | LIKELY / MODEL | [features/monster-attack.md](../features/monster-attack.md) |

## 공식 후보
아직 없음. 그럴듯한 공식을 미리 정하지 않습니다.

## 접근 계획
1. **플레이어 → 몬스터**: K 클라의 `PuCharUseSkill_Dd` 를 만드는 코드에서 HP 변화량 계산을 역추적 → 사용하는 입력값(스킬 계수, 무기, 레벨, 몬스터 방어 …) 목록화 → T1 실험 M-A~M-H 로 검증
2. **몬스터 → 플레이어**: T1 에서 M-I (같은 조건 반복), M-J (방어구만 교체) 로 데이터 수집 → 서버 계산인지 판정 (클라가 HP 변화를 먼저 보내는지)
3. 각 실험은 [experiments/README.md](../experiments/README.md) 의 계획표 순서로

## 실험 결과 요약
| 실험 | 조건 | 관측 데미지 | 결론 |
|---|---|---|---|
| M-005 (세션 B-127) | 흘기기 뱀 Lv4 → 히나냥 L8 (물방 242, 장갑·신발) | 독니 8 ×5 + 독 3/틱, 평타 3~5, **회피 0 ×4** | 피해 기록에 '원래 피해' 와 '실제 피해' 가 따로 있음 → 회피/감소 판정은 서버 |
| [M-002](../experiments/M-002.md) | 도둑 슬라임 Lv2~3 → 히나냥 L4~5 (물방 ~162) | 평타 3 ×9, 2 ×3 | 서버 계산, 공식 UNKNOWN |
| [M-001](../experiments/M-001.md) | 히나냥 L2 수습 뱀파이어, 수습 망치 (무기공 42~63), 파란슬라임 Lv1 HP 36 | 난타 13~15 다수, 22 ×2, 2 대상 시 둘째 7·9·12 · 체력 흡수 21, 23 · 박쥐 9~15 · 지속 −2 ×15 | 랜덤 폭 있음, 치명타 (~1.5 배) SUSPECTED, 다중 대상 감소 SUSPECTED, 공식 UNKNOWN |
