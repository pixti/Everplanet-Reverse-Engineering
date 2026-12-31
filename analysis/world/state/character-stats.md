# 캐릭터 상태 · 능력치 판정표

항목이 실제로 존재한다고 가정하지 않습니다. 근거 출처: `[K]` 원본 한국 클라 · `[T1]` · `[T2]` · `[Localhost]`. 기준일 2026-10-03. 스냅샷 기록: [sessions/2026-10-03 T1.md](../sessions/2026-10-03%20T1.md) (S-0 = 히나냥 L1 생성 직후).

| 항목 | 존재 / 전달 방식 | 판정 | 근거 | 값을 정하는 규칙 | 규칙 판정 | Localhost |
|---|---|---|---|---|---|---|
| 레벨 | PdChangeLevel `[u8 level]` (mask[0] 0x01), PrChaSelect | **CONFIRMED** | [T1] 캡처 36 B 형식 전부, 레벨업 블록 3건 | 필요 EXP = 레벨 표 × mobs(L,L) (`progression.need_xp`) | LIKELY | 구현 |
| EXP (레벨 내) | PdChangeLevel / PrQuestReport `[u32 exp]` | **CONFIRMED** | [T1] 처치·퀘스트 보고 | 지급 = 2 × base (활력 > 0, 12/12), base = 처치 mobs(몬스터L, 캐릭L) / 퀘스트 b34 × mobs(L,L) (17: 2×100, 93: 1×100). L1 → L2 필요 500 (B-013 일치) | LIKELY | 구현 (2배 고정) |
| 스킬 포인트 | PdChangeLevel 레벨업 블록 `[u32 0][u32 SP]` | **CONFIRMED** | [T1] L3 2, L4 1, L6 2 | 레벨당 지급량 | UNKNOWN | 부분 (사용량 저장) |
| **기력** (UI 이름, 패킷 필드명 vitality · 이전 보고서의 '활력') | PdChangeLevel / PrQuestReport `[u32]` (mask[11] 0x40), StatArchive bit 94 | **CONFIRMED** | [T1] 시작 4,000,000 (S-0) · [K] GameConstDb baseVitality 4,000,000, baseMaxVitality 4,000,000, refilledVitality 2,000,000, zeroVitalityXpRatio 0.33 | UI = 패킷 ÷ 1000 (3997/4000 ↔ 3,997,000) · **소모 = ceil(1000 × 보너스EXP / mobs(캐릭L, 캐릭L))** (처치·퀘스트 공통, 12/12 사건) · **기력 > 0 이면 EXP 2 × base** (UI 문구 + 12/12) · **24시간 뒤 충전** (UI 문구) | 2배 조건 **CONFIRMED** · 24h 충전 CONFIRMED (문구) · 충전량 2,000,000 SUSPECTED · **소모식 CONFIRMED** · 0 일 때 UNKNOWN | XP_RATE 2 고정 (활력 미반영) |
| 현재 HP | PdStatArchive mask0 0x02 | **CONFIRMED** | [T1][T2] 피격·회복 형식 | 피격 감소량 | UNKNOWN | 값 저장만 (감소 없음) |
| 현재 MP | PdStatArchive mask0 0x04 | **CONFIRMED** | [T1-2] 스킬 사용 시 | 스킬 소모량 | UNKNOWN | 값 저장만 |
| 최대 HP / MP | 서버·클라 각자 계산 (패킷에 최대치 없음) · **레벨업 시 최대치로 채운 HP/MP 를 PdStatArchive 로 보냄** · **MP = 15×L + 5×지능** (CONFIRMED: T1 13 레벨 + K L48 865) · **HP = round(maxHpFactor × (0.10237L² + 2.04887L + 10.1664 + 강인함))** (LIKELY: 뱀파이어 11 레벨 + K L48 3283 모두 정확, 궁수 L1 ✔; 처음 식 (5L²+97L+492)/48 은 L48 3306 으로 과대 → 클라 3306/3283 표시) · 지능·강인함 = JobClassDb AttrTable[직업][L] (장비·버프 미반영) | CONFIRMED (값 관측) / 공식 2026-10-04 | [T2] L9 383/678 → 384/679, [T1-2] L2 196/80 · 히나냥 수습 뱀파이어 L1 275/60, L2 301/80, L3 322/95, L4 352/115 | 공식 | **UNKNOWN** (클라 계산 SUSPECTED, CombatStatPresetDb / ItemStatCalcDb 관련 SUSPECTED) | 없음 |
| 마블 (돈) | 인벤토리 kind 1 `vint delta` | **CONFIRMED** | [T1] 줍기 +7, 구매 −200, 판매 +50 | 클라 규칙: 0 미만 → 0, 상한 0x7fffffff | CONFIRMED [K] 0x44f479 | 구현 |
| 직업 | PrChaSelect 직업 코드 | **CONFIRMED** | [T1] 17 = 수습 뱀파이어 (S-0) | 직업별 능력치 | UNKNOWN | 값 유지만 |
| 기본 능력치: 힘 `str` · 정확함 `dex` · 지능 `itl` · 민첩성 `agi` · 강인함 `sta` · 의지 | 서버 미전송 (PrChaSelect 에 없음) · **클라가 [K] `JobClassDb.AttrTable_<직업>[레벨]` 사용** | **CONFIRMED** | S-0 L1 52/28/9/21/22, S-1 L2 54/29/10/22/23 = AttrTable_vampire 1·2 행 (10/10) | 직업 × 레벨 표 (9 직업 × 200 레벨). 장비·버프 보정 여부 UNKNOWN. 의지 = 표에 없음 (0) | **CONFIRMED** (기본값) | 불필요 (클라 계산) |
| 무기 공격력 · 근접 공격력 · 마법 데미지 · 마법 추가 피해 · 물리/마법 방어력 | 스탯창 | **CONFIRMED (존재, T1 UI)** | S-0: 41~62 / 35 / 10 / 0 / 158 / 60 | 계산식 | UNKNOWN | 없음 |
| 명중 · 회피 · 치명타 · 마법 명중 · 마법 치명 · 방어(%) · 근접 흡수 · 원거리 감소 · 마법 실패 | 스탯창 (수치 + %) | **CONFIRMED (존재, T1 UI)** | S-0: 명중 58 (6.63 %), 회피 61 (7.33 %), 치명 61 (7.33 %), 마법 명중 32 (5.65 %), 마법 치명 59 (3.16 %), 방어 1.33 %, 원거리 감소 0 %, 마법 실패 0 % | 수치 → % 환산식 (회피·치명 같은 수치 → 같은 % SUSPECTED) | UNKNOWN | 없음 |
| 이동속도 | 스탯창 % · 능력치 ID 36 (% 효과) | **CONFIRMED (존재, T1 UI)** | S-0: 100 %. 단합의 징표 +5 % (ID 36, 종류 25) | 기본 실제 속도 값·전달 패킷 | UNKNOWN (버프로 % 가산은 CONFIRMED) | 없음 |
| 공격속도 | ? | **UNKNOWN** | | | | 없음 |
| 스킬 레벨 | PrSchoolSkillLearn | **CONFIRMED** | [T1] 배우기 응답 | 최대 레벨·요구 레벨 = SkillTable b17 | LIKELY | 구현 |
| 장비 능력치 | ItemTable / ItemStatPresetTable 존재 | SUSPECTED (영향) | [K] 테이블만 | 장착 시 능력치 변화 | UNKNOWN | 장착·해제만 (능력치 없음) |
| 장비 내구도 | 인벤토리 레코드 `[i16 durability]` | **CONFIRMED** | [T1][T2] 캡처 차분 | 감소 시점·양 | 부분 LIKELY (`durability-repair.md`) | 구현 |
| 버프 / 디버프 | StatArchive bit 89 (mask[11] 0x02) 원소 목록 `[개수][u32 일련][u32 버프 ID]…` | CONFIRMED (형식) | [T1] 리더 0x6ff110 · B-026 '힘이 솟았다!' 1200013 | 효과 = [K] BuffTable b20 `[종류 17, 능력치 ID, float]` (1200013: 능력치 74~78 각 +5), 지속 = b12 ms (300,000) | 효과·지속 데이터 LIKELY (1건), 능력치 ID ↔ 이름 UNKNOWN | 캡처 재생 |
| 탈것 탑승 | 버프 아카이브 (탈것 id) + PdSkillCast | **CONFIRMED** | [T2] | 탑승 시 속도 등 | UNKNOWN | 구현 |
| 사망 · 부활 | PdOpenRebirthDlg → PuCharRebirth [1 마을 / 2 있던 자리 / 5 던전] | **CONFIRMED** | [T1] M-K, M-K2 (2026-10-04) | 마을 = rebirthMapId 맵 `#start`, 있던 자리 = 사망 x, y (z 0), HP/MP 100 % | CONFIRMED (1/1 각각) | **구현** ([field-death](../features/field-death.md)) |
| 데스 페널티 | 필드: PdStatArchive 내구도 이벤트 [3][−20] → 클라가 착용 전부 20 % 깎음 · 던전: EXP | **CONFIRMED** (필드) | [T1] 2/2 + T1 exe 0x56fc50 | 필드 내구도 = trunc(최대 × 20 %) (최소 1), EXP 없음 · 던전 EXP 규칙 UNKNOWN | 필드 CONFIRMED | 필드 구현 |

## 2026-10-03 발견: 클라가 계산한 능력치를 서버에 보고 (`PuLeaveLog_LevelInfo`)
레벨업·퀘스트 보고·재접속 시 C2S UTF-16 `<LNFO l mhp mmp pmd prd phit pcri pdod pbc pdef sdmg shit scri sdef str itl dex agi sta jc eq …/>` — 스탯창 전체. `tools/state_timeline.py` 가 자동 추출 (kind `levelinfo`). 레벨별 표: [sessions/2026-10-03 T1.md](../sessions/2026-10-03%20T1.md).
- 최대 HP = **8 (vampire maxHpFactor) × 강인함** + 레벨 항 (버프 +5 → +40 ✔), 최대 MP = 5 × 지능 + 레벨 항 SUSPECTED.
- 버프 능력치 ID 74~78 = 기본 5종 (CONFIRMED, 버프 중 보고값 +5). **ID 1 = 현재 HP (디버프 '흘기기 뱀의 독' 1040005: [17, 1, −3.0] 2 s 틱 10 s), ID 4 = 최대 HP, 5 = 최대 MP, 36 = 이동속도 %, 40 = 추가 경험치 비율, 2 = MP 지속 회복** (초보자 단합의 징표 1018007 검산: HP 452 + 500 + 8×30 = 1,192 ✔, MP 165 + 500 + 5×30 = 815 ✔). 효과 종류 17 = 고정값, 25 = %.
- **최대 MP = 5 × 지능 + 레벨 항 CONFIRMED** (버프 2건).

## 2026-10-03 발견: 능력치는 서버가 보내지 않음
S-0 (히나냥 L1) 스탯창 수치 16종을 PrChaSelect 3,790 B 의 512 필드와 대조 → HP·MP 외 **하나도 없음**. 서버가 보내는 것은 레벨·직업·HP·MP·스킬·장비·인벤토리뿐.
→ 힘·방어력·명중 등은 **클라가 직업 · 레벨 · 장비 데이터로 계산** (LIKELY). 공식은 K 클라 코드와 게임 데이터 (CombatStatPresetDb, ItemStatPresetTable 등) 에서 찾을 수 있음.
→ Localhost 는 이 값들을 보낼 필요가 없음 (LIKELY). 다만 장비·레벨이 바뀌면 클라가 다시 계산하는지 실험으로 확인 (레벨업 전후, 장비 교체 전후 스탯창).

## 다음에 확인할 것 (실험 연결)
- 기본 능력치가 **존재하는지부터**: 캐릭터 창 수치를 레벨 전/후로 기록 (M-D) → StatArchive 필드와 대조
- 최대 HP/MP 공식: 레벨업 전후, 장비 교체 전후 값 (M-C, M-D)
- 피격 HP 감소: M-I, M-J
- 이동속도: 버프·탈것 전후 (S-###)

출처 보고서: `analysis/reports/server-character-state.md`, `durability-repair.md`, `equipment-move.md`, `tools/local_server/messages.py` (PdChangeLevel 주석).

## MP 소모 · 자연 회복 (2026-10-05, Localhost 구현)
- **스킬 MP 소모**: SkillTable b17 레벨 항목 `Skill [flags 0x100: 종류 4, 양]` (종류 4 = MP, 4,792 항목). 사용(대상 없는 헛스윙 포함) 직후 PdStatArchive [MP] 26 B.
  T1 일치: 난타 2150004 L1 1 (370/396), 박쥐 날리기 2150003 L1~3 1/2/3, 박쥐 몰아치기 2150007 L4/L5 9/11, 2150006 3, 2160002·2160003·2030004 1.
- **자연 회복**: 30 초마다 (T1 40 틱 30.0~30.2 s), 비전투일 때 PdStatArchive [HP][MP] — HP + round(최대 × 0.035), MP + round(최대 × 0.025) (CombatStatPresetDb hpRecoverRate / mpRecoverRate), 최대치에서 멈춤. T1: 최대 697 → +24, 652 → +23.
- selftest part 28.
