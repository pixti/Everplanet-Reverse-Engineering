# 필드 사망 → 필드 부활

관측: T1 2026-10-04 · 늘 푸른 강가 (260) · 캡처 `analysis/net/T1-20261004-013539`
M-K (t 6488.9 사망 → 6530.6 '있던 자리') · M-K2 (t 6645.9 사망 → 6668.1 '가까운 마을') · 실험 기록 [experiments/M-K.md](../experiments/M-K.md)
Localhost 구현: 2026-10-04 (`tools/local_server/ep_server.py` `_player_damage` / `_player_death` / `on_PuCharRebirth`) · selftest part18
던전 사망 (B-158, PuCharRebirth [5], EXP 페널티) 은 **별도 기능** — 여기서 다루지 않음.

## 1. 흐름 (T1 2/2 같은 순서)
| 단계 | 방향 | 패킷 | 바이트 / 값 | 판정 |
|---|---|---|---|---|
| 피격 | S→C | PdStatArchive HP + 피해 기록 | 몬스터 피해 = 서버 계산 (공식 UNKNOWN) | CONFIRMED (형식) |
| 사망 1 | S→C | **PdStatArchive 내구도 이벤트** | `[mask byte10 0x02, byte12 0x10][00][u32 player][u16 3][i16 −20]` = `…0300ecff` | CONFIRMED 2/2 |
| 사망 2 | S→C | PdStatArchive HP 0 | 마지막 피격 기록에 HP 0 | CONFIRMED 2/2 |
| 사망 3 | S→C | **PdOpenRebirthDlg** | 12 B `[u32 0][u32 EXP 손실][u32 0]` — 필드 0 (2/2), 던전 142 (1/1) | CONFIRMED (필드) |
| 사망 +0.5 s | S→C | PdIntelChangeState 6 + PcIntelMoveTo (홈) | 싸우던 몬스터 전부 (10/10) | CONFIRMED 1/1 |
| 사망 중 | C→S | PuLeaveLog_Position 만 | 이동·공격·아이템 요청 없음 (42 s, 22 s) | LIKELY (클라가 막음) |
| 선택 | C→S | **PuCharRebirth [u32 종류]** | **1 = 가까운 마을, 2 = 있던 자리**, 5 = 던전 시작 지점 | CONFIRMED 1/1 각각 |
| 부활 1 | S→C | PdStatArchive HP·MP | mask byte0 0x06 `[vint HP][vint MP]` = 527 / 200 (`4f10 4806`) | CONFIRMED 2/2 |
| 부활 2 | S→C | PdChaMoveZone 73 B (포탈 형식) | 같은 맵이어도 재진입 (NPC·포탈·리액터 다시 받음) | CONFIRMED 2/2 |
| 부활 3 | S→C | PdStatArchive HP·MP (부활 1과 같은 바이트) | | CONFIRMED 2/2 |
| 이후 | C↔S | PuChaMoveZoneAck → 일반 맵 진입 | | |

## 2. 상태 변화 규칙
| 항목 | 규칙 | 근거 | 판정 |
|---|---|---|---|
| 사망 조건 | 서버가 계산한 HP 가 0 | T1 2/2 | CONFIRMED |
| HP / MP (부활) | **최대치 100 %** — 클라 LevelInfo `mhp` / `mmp` 와 같은 값 | 527 / 200 = t 6928 LevelInfo | CONFIRMED |
| 최대치 하락 | 사망 시 버프 (별의 축복 +5) 해제 → 최대 567 → 527 | B-145 | LIKELY |
| 디버프 | 사망 시 해제 (흘기기 뱀의 독) | M-K | CONFIRMED 1/1 |
| EXP | 필드 사망은 변화 없음 (패킷 없음, 창 값 0) | 2/2 | LIKELY |
| **내구도** | **착용 30 칸 전부: 손실 = min(현재, clamp(trunc(최대 × 20 / 100), 1, 최대))**, 현재 0 · 최대 0 이면 건너뜀 | 아래 3장 정적 분석 + 망치 23→17, 외투 26→20 | **CONFIRMED** (클라 코드) / 실측 2건 일치 |
| 내구도 적용 주체 | **클라가 [3][−20] 이벤트를 받아 직접 깎음**. 서버는 kind 7 을 보내지 않음 | 2/2 kind 7 없음 + 클라 0x56fc50 | CONFIRMED |
| 마을 부활 위치 | MapDb `rebirthMapId` 맵의 맵 파일 `<MoDummy id="#start">` | 260 → n1:3 = 259 `#start` (87, 60, 0.2421875) = T1 도착값 그대로 | CONFIRMED 1/1 |
| 있던 자리 부활 위치 | 사망 x, y 그대로, **z = 0.0** | (115.19, 56.66, 0.0) | CONFIRMED 1/1 |

## 3. 클라 정적 분석 (T1 exe, 내구도 이벤트)
- PdStatArchive 리더가 mask byte12 0x10 필드를 캐릭터 +0xd8 (u16 종류) / +0xda (i16 양) 에 저장 → 0x8c04b6 `GeSelfDurabilityChanged` 이벤트, 0x56f7bc → **0x56fc50(종류, 양)**.
- 0x56fc50 분기표 0x56fe58:

| 종류 | 대상 칸 | 양 | 비고 |
|---|---|---|---|
| 1 | 방어구 7, 8, 9, 10, 11, 12, 17 (아이템 분류 필터) | 패킷 양 | T1 전투 중 [1][1] = 외투 −1 |
| 2 | 무기 16, 17 (0x598e10 필터) | 패킷 양 | |
| **3** | **착용 0 ~ 29 전부** | **−GameConstDb +0x1b4 = durabilityLossDeathPenalty (20) %** — 패킷의 −20 은 쓰지 않음 | **사망** |
| 4 ~ 7 | 단일 칸 / 목록 (0x56fbc0) | | UNKNOWN |
| 8 | 착용 0 ~ 29 | −durabilityLossDeathPenaltyProtected (+0x1b8, 14) % | 보호 상태 사망 SUSPECTED |
- 칸별 0x56fa50: 양 < 0 이면 % (`최대 × 양 / −100` 버림, 최소 1, 최대 이하), 양 ≥ 0 이면 고정값. 손실은 현재값 이하 → 음수가 되지 않음.
- 로더 0x62a27d: `+0x1b4 = durabilityLossDeathPenalty` (기본 0x14), 0x62a29x: `+0x1b8 = ...Protected` (기본 0xe).
- K 클라의 같은 함수는 정적 비교하지 않음 → **K 실기 확인 필요** (5장).

## 4. Localhost 구현
| 부분 | 위치 | 내용 |
|---|---|---|
| 상태 | `Shared` `hp` `mp` (기존) + **`max_hp` `max_mp`** (클라 LevelInfo 보고값, 저장됨) + **`death`** (`{map, pos, cause, t}`, 저장됨) | 별도 상태 시스템 없음 |
| HP 감소 | `Conn._player_damage(양, 원인, archive)` — 유일한 HP 감소 지점. 사망 중이면 무시 | **몬스터 공격** ([monster-attack.md](monster-attack.md), 피해 기록 형식) + 테스트 명령 `!피해` `!사망` |
| 사망 | `Conn._player_death` | `Inventory.death_penalty(20)` (클라와 같은 산술로 서버 레코드 갱신) → 내구도 이벤트 [3][−20] → HP 0 → PdOpenRebirthDlg [0] → 0.5 s 뒤 싸우던 몬스터 `_ai_leash` → 저장 |
| 부활 | `Conn.on_PuCharRebirth` | 1 = `World.town_rebirth` (rebirthMapId → `#start`), 2 = 사망 위치 (z 0) · HP/MP = `max_hp`/`max_mp` → PdStatArchive → PdChaMoveZone → PdStatArchive → 저장. 5 · 기타 = 응답 안 함 (로그) |
| 사망 중 | `on_PuCharUseSkill_Dd` 응답 안 함, `!이동` 거부, 추가 피해 무시 | |
| 재접속 (사망 상태) | 저장된 `death` 유지 → 맵 진입 후 PdOpenRebirthDlg 다시 전송 | **T1 미관측 — localhost 선택** |
| 로그 | `[DEATH]` map / position / hp_before·after / exp_before·after / durability_changes (칸별), `[REVIVE]` type / map_before·after / position_before·after / hp / max_hp / mp / max_mp, `[STATE]` LevelInfo 최대치 변경 | |
| 빌더 | `messages.pd_stat_archive_hp_mp`, `pd_stat_archive_durability_event`, `pd_open_rebirth_dlg`, `parse_pu_char_rebirth` | T1 바이트와 동일 (selftest) |

### T1 대비 차이 (Localhost)
- 사망 원인: T1 = 몬스터 공격 (서버 피해 계산), Localhost = 테스트 명령 (몬스터 공격 미구현).
- 사망 시 버프 해제: 서버에 버프 모델이 없어 보내지 않음 (탑승 중 사망 UNKNOWN).
- 최대 HP/MP: 서버에 공식이 없음 → **클라가 보고한 LevelInfo 값**. 접속 후 LevelInfo 가 아직 없으면 접속 시 HP/MP 를 씀 (UNKNOWN 표시 로그).
- 피격 HP 아카이브: T1 은 피해 기록이 붙은 형식, Localhost 테스트 명령은 HP 만 (mask 0x02).
- HP 자연 회복 없음 (모델 없음).

## 5. 검증
- selftest part18 (ALL OK): T1 내구도 이벤트 2 · 부활 창 2 · 부활 HP/MP 4 · 부활 PdChaMoveZone 2 (있던 자리 / 마을) **바이트 동일 재구성**, 마을 부활 260 → 259 `#start` = T1 도착값, 내구도 산술 (23→17, 3→0, 0→0, 30→24), 스텁 연결 순서 13 패킷 원본 리더 디코드 OK, 거부 경로 (생존 중 부활, 종류 5, 사망 중 피해), 저장 dict.
- K 클라 실기 테스트: 아래 절차 — **결과 대기**.

### K 클라 테스트 절차 (채팅)
1. `!상태` — HP/최대/MP/내구도 확인 (최대는 LevelInfo 보고 후 표시; `!경험치 1` 등으로 보고 유도 가능)
2. `!피해 100` — HP 감소 표시 확인
3. `!사망` — 사망 연출 · 부활 창 (선택지 2개) · 장비 내구도 화면값 (−20 % 클라 적용 여부)
4. '있던 자리에서 시작' → 같은 위치 · HP/MP 가득
5. 다시 `!사망` → '가까운 마을에서 시작' → 259 붙박이 야영지 (87, 60)
6. `!상태` 서버 내구도 = 화면 내구도 비교 → 캐릭터 선택으로 나갔다 재접속 → 내구도 유지 확인

## 5.5 사망 디버프 (2026-10-04 확인)
- BuffTable **1023001 / 1023002 / 1023003 '기절 후유증'** — '{duration}분간 최대 체력과 마나가 50 % 감소' (3 / 2 / 1 분).
- T1 캡처 전체 검색: **필드 부활 2/2 에는 없음**. **던전 부활 (PuCharRebirth [5], t 8559.1) 에만 1023003** 이 걸리고 60.3 s 뒤 (t 8619.4) 해제 (b12 60000 ✔).
- → 필드 사망에는 디버프를 걸지 않음 (T1 2/2). 던전 부활 구현 때 같이 구현 (1 / 2 / 3 분 선택 규칙 UNKNOWN).

## 6. UNKNOWN
- K 클라가 [3] 이벤트로 내구도를 깎는지 (T1 exe 정적 + T1 실측만) — K 실기 확인 대기
- 내구도 종류 4 ~ 7, 8 (보호 상태) 의 발생 조건
- 사망 중 재접속 / 게임 종료 시 T1 서버 동작
- 탑승 · 버프 중 사망 시 서버가 보내는 해제 패킷 목록 (T1 은 디버프 1건만)
- `rebirthMapId` 맵 파일에 `#start` 가 없는 2행 (n255:1, 키 없음 1)
- 사망 직후 PdCombatCondition 1 → 5 s 뒤 0 (T1) — Localhost 는 기존 전투 감시 규칙 그대로
