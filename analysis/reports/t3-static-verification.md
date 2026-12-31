# T3 패치노트 주장 — K 클라 정적 검증 (2026-10-11)

대상: `GameClient_DP.exe` (K 빌드 1842 언패킹 덤프). **실행 없음, 외부 연결 없음.** T3 설명은 단서로만 쓰고, 판정은 함수 시작점·분기·연산·호출 관계로만 했다.
도구: `tools/disasm.py` (dis / func / xref), 새 도구 `tools/k_field_scan.py` (구조체 오프셋 동시 접근 스캔), `tools/k_template_use.py` (몬스터 템플릿 포인터 `[CzMonster+0x2e8]` 경유 필드 읽기 스캔). Python313 필요 (pefile·capstone).
출처 문서: `analysis/world/t3-patch-notes.md` 2026-10-11 절, `analysis/t3-patchnotes/03_서버 수정.tsv`.

판정 요약

| # | 항목 | T3 주장 | 판정 | 한 줄 결론 |
|---|---|---|---|---|
| 1 | 어그로 감지 범위 `7 + 0.6×레벨차 …` | 몬스터 감지 범위 공식 | **DISPROVEN (클라 근거로서)** / 원 서버 어그로 공식 **UNKNOWN** | 이 식은 클라에서 **은신(isStealth) 몬스터가 내 화면에 보이는 거리**에만 쓰임. detectabilityScale·고도는 클라 코드가 읽지 않음 (데이터 필드만 존재 → 서버 전용) |
| 2 | 능력치 % 보정 float32 절삭 (0x582360) | float32 저장 후 ftol | **CONFIRMED** | 정수 능력치는 `delta = trunc(float32(cur×pct×0.01f + flat))`. 단 우리 서버 HP 오차의 직접 원인은 아님 (서버는 클라 보고값을 우선 사용) |
| 3 | 몬스터 체력바 (0x7005F0) | 상태 5 에서만 표시 | **CONFIRMED** | 5 = 표시, 8 = 그대로, 그 외 = 숨김 (내 소환수 예외, 보스 등급 4·5 는 게이지 없음). 우리 서버 상태 순서는 이미 맞음 → 패킷 변경 불필요 |
| 4 | 음식 15초 후속 버프 (0x72AE30) | 0x72AE30 이 근거 | **주소는 DISPROVEN** / 규칙은 **CONFIRMED (데이터)** | 0x72AE30 = 활성 버프 목록의 모델·이펙트 재부착 루프. 15초 규칙은 BuffTable `nextBuffId`(b18) + `nextBuffAttachAfter`(b19) 데이터 |
| 5 | 후속 버프 레벨별 선택 | 같은 레벨 행 | **LIKELY (데이터)** / 클라 코드 근거 **UNKNOWN** | 클라에서 nextBuffId 를 레벨과 함께 쓰는 코드를 찾지 못함 (서버 처리). 데이터 구조만 같은 결론을 지지 |
| 6 | 도적 버블 (FP) | UnitState 로만, fpGain, 최대 800 | 표시 경로 **CONFIRMED**, 획득량 필드 **LIKELY**, 소모 **LIKELY**, 최대 800 **LIKELY (UI 8칸)** | StatArchive 비트 3 (u16) → 유닛 +0x38 → HUD 버블 = FP/100 |

---

## 1. 어그로 감지 범위

### 1-1. 공식이 실제로 있는 곳: 0x70A2B0 (CzMonster 매 프레임 갱신 계열)

```
0070a3fd  mov edx,[ebx+0x2e8]          ; 몬스터 템플릿
0070a406  cmp byte ptr [edx+0x2d],0    ; MonsterTable isStealth (b12, 템플릿 +0x2d)
0070a40a  je  0x70a580                 ; 은신 몬스터가 아니면 이 블록 전체 건너뜀
0070a415  call 0x6d9740                ; 로컬 플레이어 (esi)
0070a429  mov eax,[esi+0x94] / mov eax,[eax+0x2c]   ; 플레이어 레벨
0070a432  mov ecx,[ebx+0x94] / sub eax,[ecx+0x2c]   ; − 몬스터 레벨
0070a43b..0070a465                     ; clamp(Δ, −8, +8)
0070a46b  fild Δ ; fmul [0xd7db28]=0.6 ; fadd [0xd7e368]=7.0  → r
0070a480..0070a4cf                     ; dx,dy = 플레이어(+0x40,+0x44) − 몬스터(+0x40,+0x44); dist = sqrt(dx²+dy²)  (0x5b8420 = sqrtf)
0070a4d4  state = [ebx+0x308]
  state 1 and r ≥ dist   → state 2, 0x591fe0(model param, 0.5), vfunc+0xc0(1)   ; 나타남
  state 2 and dist > 1.2r → state 1, 0x591fe0(model param, 0.0), vfunc+0xc0(0)   ; 사라짐 ([0xd7de38] = 1.2)
```

- 레벨 필드 근거: 0x709EF6 이 `[unit+0x94]+0x2c` 를 `"L[%d] %s"` (머리 위 이름표) 에 넣음 → **+0x94→+0x2c = 레벨 (CONFIRMED)**.
- Δ = **로컬 플레이어 레벨 − 몬스터 레벨** (플레이어가 높을수록 r 이 커짐 = 은신 몬스터가 더 잘 보임).
- 거리: **수평 2D (x, y)만**, 높이 없음. 단위 = 엔티티 위치 float (+0x40/+0x44) = 월드 단위 (ChangeState 0x7006FC 가 같은 좌표에 4.0 을 곱해 패킷 단위로 바꿈 — 기존 `CzIntel::setMoveTo` 분석과 같음). r 범위 2.2 ~ 11.8 월드, 사라짐 = 1.2r.
- 0x591FE0 = 모델 float 파라미터 설정 (투명도 계열, LIKELY), vfunc +0xC0 = 머리 위 HP 게이지 표시/숨김 (3장).
- **판정**: T3 의 `7 + 0.6×레벨차` 식 자체는 K 코드에 있다 (CONFIRMED). 그러나 **몬스터가 플레이어를 감지하는 식이 아니라, 은신 몬스터를 클라가 그릴지 정하는 식**이다 → "어그로 감지 범위"의 클라 근거로는 **DISPROVEN**.

### 1-2. detectabilityScale · isDetectWithNoLevelDelta · isNoAltitudeCheck

| 필드 (MonsterTable) | 템플릿 오프셋 | 데이터 (1,711종) | 클라 코드 사용 |
|---|---|---|---|
| isHostile (b11) | +0x2c | 1 = 1,324 | 이름 색 (0x70A01D), 아래 1-3 |
| isStealth (b12) | +0x2d | — | 1-1 의 은신 표시 |
| isNoAltitudeCheck (b17) | +0x32 | 1 = 159 | **없음** |
| isDetectWithNoLevelDelta (b18) | +0x33 | 1 = 664 | **없음** |
| detectabilityScale (b20, f32) | +0x38 | 1.0 = 1,531 / 1.2 = 45 / 2.0 = 36 / 4.0 = 18 / 1.5 = 17 / 3.0 = 15 / 5.0 = 11 / 10.0 = 7 | **없음** |
| movingTerrain (b23) | +0x44 | — | 0x70A240 (경로 격자 선택), 0x72B90C |
| combatRadius (b9, f32) | +0x24 | — | 0x70A260 clamp |

- 검사 방법: (a) `k_field_scan.py 0x32,0x33,0x38` → 세 필드를 함께 만지는 곳은 템플릿 복사/역직렬화 (0x46DCD7, 0x481EF0, 0x48366E, 0xAB6183, 0xAB6B67) 뿐. (b) `k_template_use.py` → `[몬스터+0x2e8]` 경유로 읽히는 필드는 +0x2c, +0x44 뿐.
- **판정**: 세 필드는 클라가 **읽어 들이기만 하고 쓰지 않는다** (CONFIRMED, 탐색 범위 내) → 원 서버가 어그로 판정에 쓴 데이터일 가능성이 높음 (LIKELY). 기존 aggro/README.md 의 "클라 GameDb 에 aggro/detect 류 상수 없음" 은 **정정**: 필드는 있다, 공식이 없다.
- 원 서버 공식이 1-1 과 같은 꼴 (`(7 + 0.6×clamp(Δ)) × detectabilityScale`, isDetectWithNoLevelDelta → Δ=0, isNoAltitudeCheck 아니면 높이 검사) 이라는 것은 **가설 (UNKNOWN)**. 부호도 미정: 은신 표시식의 Δ(플레이어−몬스터) 를 그대로 쓰면 고레벨 플레이어일수록 감지 범위가 커져 직관과 반대. T3 문서의 `detectBonus` 는 K 문자열에서 찾지 못함.

### 1-3. 덤으로 확정된 것
- **이름 색 (0x709EC0, CONFIRMED)**: 기본 빨강 0xFFFF0000 (`[0xe656dc]`). 상태(+0x1d8) 0 또는 2 이고 isHostile=0 이면 주황 0xFFFF8000, 상태 6 이면 회색 0xFFC0C0C0 (`[0xe656b4]`). 다른 상태 (3 등) 는 비선공도 빨강 → T3 #240 서술과 일치.
- **combatRadius clamp (0x70A260, CONFIRMED)**: `clamp(combatRadius, 0.5 [0xd067e4], 4.0 [0xd7d910 → 0xd067e8])`.
- **movingTerrain (0x70A240, CONFIRMED)**: `world+0x38 → [+0x24 + movingTerrain×4]` 격자 선택 (기존 README 의 "격자 선택 = 템플릿 +0x44" 를 필드 이름으로 확정).

### 1-4. 기존 서버와 비교 · 결정
- 현재: `AGGRO_RANGE = 20` 패킷 (월드 5, 사용자 A/B 선택 2026-10-07), 1 s 주기 검사, 레벨·높이·시야 조건 없음, `isHostile` (b11) 만 선공 판정.
- **변경하지 않음.** 근거가 생긴 것은 "원 서버가 레벨차·높이·몬스터별 배율을 썼다" 는 데이터 정황뿐이고 식·부호·높이 임계값은 UNKNOWN. 사용자 지시 (근거 없는 조건 추가 금지, 기존 이동·추적·벽·높이 회귀 금지) 에 따라 AI 에 반영하지 않는다.
- 다음 단계 (권장): `tools/aggro_cases.py` 에 가설 식 (부호 두 가지 × detectabilityScale) 을 넣어 T1/T2 반응 거리와 비교만 (프리서버라 정답 아님, 기각용). 근거가 모이면 `--aggro-model` 옵션으로 A/B.
- 이동·순간이동 문제와의 관계: 이번 정적 결과는 순간이동 규칙 (setMoveTo 거리² > 64) 을 바꾸지 않는다. 은신 몬스터는 클라가 1.2r 밖에서 숨기므로, **은신 몬스터가 '갑자기 나타남/사라짐'으로 보이는 것은 원본 동작**이다 (서버 문제 아님).

수정 시 영향 파일 (나중에 반영할 경우): `tools/local_server/ep_server.py` (`_ai_alert` 호출부, AGGRO_RANGE), `world_state.py` (MonsterTable b17/b18/b20 읽기). 회귀 위험: 선공 거리 변화 → 사용자 체감 (2026-10-07 A/B 결정) 을 덮어씀.

---

## 2. 능력치 % 보정 — ApplyStatModifierList 0x582360

```
00582379  fld qword [0xd7d920]          ; K = 0.009999999776 (float 0.01 을 double 로)
005823c2  esi = &stat[ [0xe8aad0 + i*28] ]       ; 능력치 설명표 (항목당 28 B)
          flag +4 = 정수, flag +5 = 원소류(별도 경로), flag +6 = 덮어쓰기(max)
정수·flag5=0 (0x582430):
  fld  pct (mod+4) ; fimul cur ; fmul K ; fadd flat (mod+0)
  fstp dword [ebp-0xc] ; fld dword [ebp-0xc]     ; ← float32 로 저장했다 다시 읽음 (반올림 지점)
  call 0xc4de20 (_ftol2: cvttsd2si = 0 방향 절삭)
  cur = cur + 결과 ; cur = min(cur, cap [0xe8aae0+i*28])
정수·flag5=1 (0x5824F9): 같은 식이지만 fstp/fld 없이 80bit 값을 바로 _ftol2
덮어쓰기 flag6: cur = max(cur, trunc(flat))
실수 능력치 (0x582488): cur = cur + cur*pct*K + flat (float32), cap = min
```

- **판정 CONFIRMED**: T3 #192 (float32 저장 후 절삭) · #217 (원소류는 직접 절삭) 모두 코드와 일치. 절삭은 0 방향 (음수 보정은 0 쪽으로).
- 차이가 나는 조건: `cur×pct×0.01 + flat` 의 정확한 값이 정수 경계 바로 아래 (예: 99.9999) 인데 float32 반올림으로 경계 이상이 되거나 그 반대일 때 1 차이. 반올림(round) 과는 소수부 ≥ 0.5 인 모든 경우에 1 차이.
- **기존 서버와 비교**: `progression.player_max_hp_mp` 는 장비·버프 % 보정을 계산하지 않는 기본식 (피팅, round). 그리고 `ep_server` 는 클라가 보고한 LevelInfo 최대치가 있으면 그것을 우선 사용 (ep_server.py `max_hp_mp` 경로) → **현재 HP 불일치의 직접 원인 아님**. 피팅식의 round 는 이 함수와 무관한 다른 단계 (기본 HP 공식, 원본 미확인) 이므로 그대로 둔다.
- 구현: 원본 연산을 재현하는 `progression.apply_stat_mod_int()` 를 추가 (서버가 % 보정을 직접 계산하게 될 때 사용). 기존 값 변경 없음.
- 영향 파일: `tools/local_server/progression.py` (함수 추가만). 회귀 위험: 없음 (호출부 없음).

---

## 3. 몬스터 체력바 — CzIntel::ChangeState 0x7005F0

```
00700616  cmp [ebx+0x1d8], edi ; 같은 상태면 +0x1e0 만 갱신하고 끝
00700662  prev(+0x1dc) = state ; state(+0x1d8) = new ...
00700aad  __RTDynamicCast(this, CzIntel → CzMinion)
          소환수이고 vfunc+0x84 참이고 [+0x2f0]≠0 → vfunc+0xc0(1)
00700ae7  state == 5 → vfunc+0xc0(1)      ; 표시
          state == 8 → 호출 안 함          ; 그대로 (사망 연출)
          그 외      → vfunc+0xc0(0)      ; 숨김
```
- vfunc +0xC0: CzIntel 0x72D5B0 = 게이지 객체 생성 (+0x1b0) 후 비율 = `stat+0x30 / stat+0x3c` (HP / 최대 HP) → **머리 위 HP 게이지 (CONFIRMED)**. CzMonster 재정의 0x70AA80: `[+0x94]+0x1ac` (등급) 이 4·5 면 아무것도 안 함 (보스는 머리 위 게이지 없음), 2·3 은 추가 표시 처리.
- vtable (RTTI 로 확인): CzIntel 0xD40B5C (+0xF4 = ChangeState), CzMinion 0xD40E6C, CzMonster 0xD4101C.
- **판정 CONFIRMED**. 단위: 상태 번호 = PdIntelChangeState 의 상태값.
- **기존 서버와 비교**: `ep_server._ai_alert` = 상태 4 (경계) → 1.0 s 뒤 `_ai_aggro(first)` = 상태 5 (T1 5/5 타이밍), 귀환 6, 복귀 2. 클라 규칙과 맞음 — 경계 1 s 동안 게이지가 숨는 것은 원본 동작. **패킷·상태 변경 불필요.** T3 의 버그 (상태 4 에 머무름) 는 우리에게 없음.
- 은신 몬스터 (1장) 는 같은 vfunc 로 거리에 따라 게이지를 켜고 끔.

---

## 4. 음식 후속 버프 — 0x72AE30

```
0072ae30  esi = list.begin, ebx = list.end    ; 원소 0x3C B
          [esi+4] ≠ 0 이면 0x72c090(this, ([esi+0x10] ≠ 0) ? 0 : 2, esi)
```
- 0x72AE30 은 유닛 vtable 8개 (CzUnit 계열) 에 들어 있는 가상함수. 0x72C090 은 버프 정의의 이펙트 목록 (+0x13C, 원소 0x110 B) 을 돌며 모델·이펙트를 붙이는 함수 → **활성 버프들의 이펙트 재부착** (맵 진입·외형 재구성 때). 15초·음식과 무관 → T3 #242 의 주소 근거는 **DISPROVEN**.
- 규칙은 데이터에 있음 (**CONFIRMED, 데이터**): 잘 구운 닭다리 203012067 → 스킬 2112067 (`SrBuff` 1112072) → 버프 **1112072** '음식 먹기' (b12 지속 30,000 ms, b13 간격 3,000 ms, HP 회복 틱, b16 [1, 8], 이펙트 Fx/Buff/food, 동작 "eat") 의 **b18 nextBuffId = 1114072, b19 nextBuffAttachAfter = 15,000 ms**. 1114072 '음식 효과' = b12 1,800,000 ms (30분), 근접 공격력 +30 / 최대 MP −20%. 스킬 설명 "음식을 15초 이상 먹으면 30분 동안 …" 과 일치.
- 클라 코드: 템플릿 오프셋 nextBuffId +0x54, nextBuffAttachAfter +0x58 (BuffTable 로더 0x43298B). 이 두 필드를 함께 쓰는 클라 로직은 찾지 못함 (스캔 결과는 다른 구조체의 +0x54/+0x58) → 부착 시점 판단은 서버 몫 (LIKELY).
- 패킷: 후속 버프 부착은 기존 버프 ON 형식 (PdStatArchive 버프 원소 / T1 형식) 재사용. 새 형식 없음 (LIKELY).
- 조건 (LIKELY): 선행 버프가 b19 ms 동안 유지되면 후속 부착. 그 전에 끝나면 (일어남·이동 등으로 해제) 부착 안 함. b19 = 0 이면 선행 버프 자연 만료 때 부착. 선행 버프는 그대로 남음 (닭다리: 30 s 회복 계속).

---

## 5. 후속 버프 레벨 선택

- 데이터 (10-10 판정, CONFIRMED 데이터): b18 을 쓰는 버프 그룹은 모든 레벨 행이 **다음 그룹의 1레벨 행**을 가리키고, 다음 그룹도 같은 b8 레벨 사다리를 가짐 (절대 보호 1060280~1060307 → 1060308 그룹, 28레벨).
- 클라 코드: nextBuffId (+0x54) 를 level (+0x20) 과 함께 쓰는 BuffTable 로직을 찾지 못함 (0x425F3F 등 후보는 캐릭터 능력치 구조체였음).
- **판정 LIKELY (데이터 구조)**, 코드 근거 UNKNOWN. 구현 규칙: `b18 그룹 (b1 이 b18 과 같은 행들) 중 b8 = 현재 버프 b8 인 행`, 없으면 b18 행 그대로.

---

## 6. 도적 버블 (FP)

| 단계 | 근거 | 판정 |
|---|---|---|
| 패킷 필드 | StatArchive → 유닛 반영 함수 0x5741F0 (앞이 int3 패딩) 중 `0x574267: test al,8 ; mov edx,[archive+0x34] ; mov [unit+0x38],edx` — 마스크 첫 바이트 0x08 = **비트 3 (u16, 리더 기존 표 "UNKNOWN u16")** → 유닛 +0x38. 같은 블록에서 비트 0 → +0x2c (레벨), 1 → +0x30 (HP), 2 → +0x34 (MP) | **CONFIRMED** |
| 표시 | HUD 0x91845D: `fp = [player+0x94]+0x38` ; 버블 수 = fp / 100 (`imul 0x51eb851f ; sar 5`), 나머지 fp % 100 × 0.01 → `fpGauge` (부분 게이지). 0x919BE0: 직업 계열 표 `[0xe645a4 + job*8] == 4` 일 때만 패널 표시 | **CONFIRMED** |
| 표시 상한 | `Stage/Game/MainBar/MainBar.bml.xml` fpPanel = 버블 이미지 `bb1`~`bb8` 8개 | **LIKELY (최대 800)** — 서버 상한값 자체는 클라 코드·GameConstDb 에 없음 |
| 클라가 스스로 FP 를 바꾸는가 | +0x38 쓰기는 StatArchive 반영 경로뿐 (탐색 범위 내), 클라 측 증가 코드 못 찾음 | **LIKELY: 서버만 바꿈** |
| 획득량 | SkillTable `SrDamage` 마스크는 3 바이트 (필드 0~23). **필드 14** 가 있는 스킬 30개 중 27개가 툴팁 '버블획득: 주무기 {dmgFpGain}% / 보조 무기 {dmgFpGainSub}%' 를 갖고, 그 툴팁을 가진 스킬은 모두 필드 14 보유 (나머지 4,459 스킬은 둘 다 없음). 값 = u64 (하위 32 = 주무기, 상위 32 = 보조무기): 2040001 (10, 5), 2040002 (18, 9), 2040011 (35, 0) … SrDamage XML 로더 0x55B1DC 의 'fpGain' 속성 존재 | **LIKELY** (필드 순번 ↔ 이름 대응은 툴팁·통계 근거, 리더 직접 해독 아님) |
| 획득 단위 | 툴팁 '%' + HUD 100 = 버블 1개 → 10% = FP 10 | **LIKELY** |
| 획득 시점 (스킬 1회당 / 대상당) | 클라에 근거 없음 | **UNKNOWN** → 서버는 "맞힌 스킬 1회당 1번" 으로 구현하고 옵션으로 분리 |
| 소모 | SkillTable `Skill` 비용 쌍 `[종류][양]` 의 종류 16 = 18행, 전부 도적 스킬 (2040003 코브라의 일격, 2040007, 2040105, 2040107, 2040115, 2040121 …), 양 100. 클라 퀵슬롯 0x919D9E: 스킬 템플릿 +0x64 ≥ 100 이면 'Bubble' 표시, 부족 문구 `skillUseNotEnoughBubble` | **LIKELY** (종류 16 = FP) |

- **기존 서버와 비교**: FP 처리 없음 (StatArchive 비트 3 미전송). 우리 `_sr_fields` 는 SrDamage 마스크 첫 바이트만 읽음 → 필드 14 를 못 봄.
- 영향 파일: `world_state.py` (SrDamage 3바이트 마스크, 획득량·소모량 조회), `messages.py` (StatArchive 비트 3 생성), `ep_server.py` (스킬 사용 시 누적·차감·전송, 세션 FP 상태). 회귀 위험: `_sr_fields` 를 3바이트로 넓힐 때 기존 필드 0~7 의 순번이 바뀌지 않아야 함 (값 목록에서 필드 0~7 이 먼저 나오므로 그대로) → selftest 피해 계수 회귀로 확인.
- 바이트 일치 여부: 비트 3 를 실은 StatArchive 는 **캡처 없음** (T1/T2 도적 아님) → 원본 리더 (Unicorn, 기존 selftest 방식) 통과로만 검증 가능, K 실기 확인 필요.

---

## 7. 구현 순서 (이 보고서 기준)
1. 도적 버블 — 패킷 필드 CONFIRMED, 데이터 LIKELY → 구현 (획득 시점은 옵션).
2. 능력치 % 보정 — 함수 추가만 (현재 호출부 없음).
3. 체력바 — 변경 없음 (이미 일치), 테스트로 고정.
4·5. 후속 버프 (b18/b19 + 같은 레벨) — 데이터 근거로 구현, 기존 버프 ON 패킷 재사용.
6. 어그로 — 반영 안 함 (UNKNOWN). 가설 검증 도구만 다음 단계.

---

## 8. 구현 결과 (2026-10-11, 정적 검증 뒤)

| 항목 | 변경 | 파일 | 패킷 바이트 근거 | 기본값 / 끄기 |
|---|---|---|---|---|
| 도적 버블 | 획득 (Dd 적중 1회당, 장판은 첫 틱에 대상이 있을 때 1회) = SrDamage 필드 14 주무기 + 착용 슬롯 17 이 무기 (b45 16~38, 57) 면 보조값, 상한 800. 소모 = 비용 종류 16 (스킬 사용 요청마다, `_skill_mp`). 존 ACK 뒤 FP > 0 이면 재전송 | world_state.py (`skill_fp_gain`, `skill_fp_cost`, `_sr_fields_wide`, `FP_MAX`), messages.py (`pd_stat_archive_hp_mp(fp=)`), ep_server.py (`_fp_gain`, `_skill_mp`, `on_PuCharUseSkill_Dd`, `_area_pass`, 존 ACK) | **캡처 없음** → 원본 리더 (Unicorn) 가 끝까지 읽는 것만 확인 (26/26 B, 30/30 B). **K 클라 호환성 영향 있음** (새 비트 전송) → K 실기 확인 필요 | `--fp on` (기본) / `off` = 이전 동작 |
| 후속 버프 | `_buff_on` 이 b18/b19 를 예약: b19 > 0 이면 그 시간 뒤 선행 버프가 살아 있을 때 부착, b19 = 0 이면 자연 만료 때 부착 (`_buff_off` 로 중간 해제 시 안 붙음). 같은 레벨 행 (`W.next_buff`) | world_state.py (`next_buff`), ep_server.py (`_buff_on`, `_buff_next`, `_buff_expire`) | 기존 버프 ON 패킷 (T1 형식) 재사용 — 형식 변화 없음, 보내는 시점·버프만 추가 | `--next-buff on` / `off` |
| 능력치 % 보정 | 원본 연산 재현 함수 추가 (호출부 없음) | progression.py (`apply_stat_mod_int`) | 패킷 영향 없음 | — |
| 체력바 | 변경 없음 (서버 상태 4 → 1 s → 5 가 이미 클라 조건과 맞음). selftest 로 고정 | — | — | — |
| 어그로 | 변경 없음 (공식 UNKNOWN). 기존 로컬 규칙 `--aggro-level-gap` (레벨 10 이상 낮은 몬스터는 1.0 월드) · `AGGRO_RANGE` 20 패킷 유지 | — | — | — |

테스트: `ep_selftest.py` part40 (FP 패킷 원본 리더 2건, 획득·보조무기·상한·소모·끄기, 후속 버프 3경로, 능력치 보정 6사례, 체력바 상태 순서). 결과는 WORK.md.

남은 UNKNOWN / 확인 필요
- 버블: 획득이 스킬 1회당인지 대상당인지, 재접속 시 FP 유지 여부 (현재 0 부터), 서버 상한값 (UI 8칸 → 800 가정). K 실기에서 버블 표시·부족 문구·코브라의 일격 사용 확인 필요.
- 후속 버프: 음식 먹기 중 일어나거나 이동하면 선행 버프가 끝나는지 (BuffTable b16 `[1, 8]` 의미 UNKNOWN). 지금 서버는 1112072 를 30 s 유지하므로 15 s 뒤 1114072 가 항상 붙는다. 재접속으로 복원된 버프에는 후속 예약이 없다.
- 어그로: 원 서버 공식 (부호·detectabilityScale 적용 방식·고도 임계) — 가설 검증 도구 단계.
