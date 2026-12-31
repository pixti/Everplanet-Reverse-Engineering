# 서버 소유 캐릭터 상태 + 저장 — 캡처 재생에서 상태 직렬화로 (2026-10-02)

기준: T1 `EverPlanet_Free_Server/GameClient.exe`(정적 분석 + 원본 리더 Unicorn 실행), T1/T2 캡처(읽기 전용).
상태 표기: CONFIRMED / LIKELY / SUSPECTED / UNKNOWN.

## 0. 전환 전 조사 — 캐릭터 상태와 캡처 의존성의 위치
| 대상 | 전환 전 | 위치 |
|---|---|---|
| PrChaSelect | T1-1 캡처 3879 B 재생. PqChaSelect 마다 `reset_session()` 으로 서버 상태도 캡처 값으로 되돌림 | profile_t1.replies, ep_server.on_PqChaSelect |
| PrChaList | 캡처 157 B 재생 | on_PqChaList |
| 레벨/EXP/SP/활력/스킬 | 상수 `CHARACTER_START_*` (캡처 값) | ep_server 상단 |
| 인벤토리/장비 | fixtures/T1-inventory.json (PrChaSelect 기록 분할) | inventory.Inventory() |
| 퀘스트 | T1-inventory.json 'quests' | reset_session |
| 돈 | **추적 안 함**(kind 1 항목만 보냄) | — |
| 퀵슬롯 | 요청을 그대로 되돌려줌(echo), 상태 없음 | on_PqChangeQuickSlot |
| 탈것 | 세션 메모리만 | sh.vehicles |
| PdChaMoveZone | 진입 = 캡처(맵 257). 포탈 = 캡처 또는 템플릿 + 스냅샷 zoneKey | profile_t1.build_move_zone |
| 맵 진입 스냅샷 (NPC/포탈/리액터/몬스터 Appear) | 캡처 바이트 | fixtures/T1-*-zones.json |

## 1. PrChaSelect 구조 [원본 리더 실행으로 분할, 왕복 바이트 동일]
`[u32 result][15 B mask][u8]` + StatArchive(리더 0x975ab0) + 꼬리 필드.

| 위치 (읽는 순서) | 필드 | 상태 | 서버 처리 |
|---|---|---|---|
| bit 82 | `[u8 sub][u8]` | UNKNOWN | 템플릿 |
| bit 83 | u8 직업 (31) | LIKELY | 저장 `job` |
| bit 0 | u8 레벨 | CONFIRMED | 상태 |
| bit 1 / 2 | vint 현재 HP / MP (T1-1 275/43, 같은 899 L6: 417/145 → 482/170) | LIKELY (현재값) | 상태 (값 변경 로직 없음) |
| bit 3, 74–78 | u16 ×6 | UNKNOWN | 템플릿 |
| bit 85 | 스킬 목록 `[u32 n] n×[u32 skill][u8 level]` | CONFIRMED | 상태 |
| bit 87 | u32 레벨 내 EXP | CONFIRMED | 상태 |
| bit 88 | `[u32][u32 사용 SP]` | CONFIRMED (PdChangeLevel 같은 비트) | 상태 (첫 u32 는 템플릿) |
| bit 92, 93 | u32 / `[u16][u32×3][wstr][wstr][u32×8]` | UNKNOWN | 템플릿 |
| bit 94 | u32 활력 4000000 | CONFIRMED | 상태 |
| bit 95, 97 | u8, u8 | UNKNOWN | 템플릿 |
| 꼬리 | `[u16][wstr 이름][u32][u8][u32×4]` | 이름 CONFIRMED, 나머지 UNKNOWN | 이름 = 상태 |
| 인벤토리 (0x450fe0) | `[u32 돈][u32][6×(u32,u32)][4×(u32,u32)][u16 198]` + 기록 198개 | 돈 CONFIRMED(정적: +0 = kind 1 이 더하는 필드, T1-1 = 82) | 돈·기록 = 상태 |
| | 2048 B 완료 퀘스트 비트맵 (T1-1: 17, 93) | LIKELY | 상태 |
| | 진행 퀘스트 `[u32 n] n×[u32 quest][5×u32 미션 카운트]` | CONFIRMED (18: [3,0,0,0,0]) | 상태 |
| | `[u32][u32][u8][u8][u32][u32]` | UNKNOWN | 템플릿 |
| | 퀵슬롯 `[u32 18] 18×[u8 종류][u32 id]` (1 스킬, 2 아이템, 7 탈것) | CONFIRMED (PqChangeQuickSlot 과 같은 쌍) | 상태 |
| | 나머지: 업적 7개(AchvTable 0xea4584 ref + 20 B), 친구 목록 12명, … | UNKNOWN | 템플릿 |

- 탈것은 PrChaSelect 에 없습니다. T2 는 로그인할 때마다 PdVehicleAcquired 를 보냅니다(5/5) → 서버도 같은 방식으로 보냅니다.

**PrChaList:** `[u32 0][u32 n]` + `[u32 id][u16][wstr 이름][…31 B…]` + 착용 외형 기록 30개.
- 외형 기록 = PrChaSelect 기록을 줄인 것입니다. sub 0x0002 아바타는 `[05][item][0200][u8]`, 그 외는 `[01][item]` (13/13).
- 왕복 바이트 동일.

## 2. 구현
- **`tools/local_server/char_store.py`**
  - walk / build_template / serialize_chaselect / serialize_chalist
  - Store: `saves/character-<id>.json` 을 tmp 파일 + os.replace 로 원자적 저장, 내용이 바뀌었을 때만 씀
- **`extract_char_template.py`** → `fixtures/T1-char-template.json`
  - 세그먼트(raw / field) + 기본 상태
  - 템플릿 상태로 직렬화하면 캡처와 **바이트 동일**한지 검사
- **ep_server.Shared**
  - `load_character()` / `to_save()` / `save()` / `chaselect()`
  - 저장이 없으면 템플릿 캐릭터(캡처 값)로 시작
  - PqChaSelect 는 더 이상 상태를 리셋하지 않습니다. PrChaSelect·PrChaList 는 상태에서 직렬화합니다.
- **저장 시점**
  - 5초마다 자동 저장(바뀐 경우만)
  - 캐릭터 선택, 캐릭터 선택 화면으로 돌아가기(PqChaOut), 게임 연결 종료, 서버 종료(Ctrl+C)
- **돈:** Inventory.money 추가. 모든 kind 1 항목(상점, 줍기, 퀘스트 보상, 수리)이 `money_delta()` 를 거칩니다. 0 미만 / 오버플로 처리는 클라 0x44f479 와 같습니다.
- **새로 생기는 아이템의 기록**
  - 장비(b52 > 0): `[05][item][0004][i16 내구도=최대]` (T2 기록 형식)
  - 기타: `[01][item]` / `[03][item][vint 수량]`
- **퀘스트:** 보고하면 완료 집합에 추가 → 비트맵에 반영됩니다.
- **퀵슬롯:** PqChangeQuickSlot / PqSwapQuickSlot 를 상태에 저장합니다. Swap 은 응답하지 않습니다(PrSwapQuickSlot 캡처 없음).
- **탈것:** 소유 목록을 저장하고, 접속 후 첫 구역 진입 때 PdVehicleAcquired 를 보냅니다(T2 형식).
- **위치**
  - **[CONFIRMED 2/2] 재접속 위치 = 마지막 PuChaPosNotify 의 x, y** (+17/+19, world×100)
    - T1-1 899: 258 (56.73, 61.33) → 재접속 258 (56.73, 61.33)
    - T2: (74.75, 116.67) → 다음 세션 (74.75, 116.67)
  - [LIKELY 1/2] z = (u16 +21 − 0x8000)/100. T2 는 −0.70 vs −0.69 로 맞고, T1 은 +0.18 vs −0.81 로 맞지 않습니다.
  - 서버는 맵과 위치를 저장하고, 진입할 때 템플릿 + zoneKey + mapId + 위치로 PdChaMoveZone 을 만듭니다.
  - 위치가 없으면 그 맵의 캡처 도착점을 씁니다. 스냅샷이 없는 맵이면 기본 맵 257 로 들어갑니다.
- **실제 클라 테스트용 로그**
  - `SAVE load/write …` (레벨, EXP, 돈, 기록 수, 진행/완료 퀘스트, 맵)
  - `CHARSTATE select: …` (레벨, EXP, SP, HP/MP, 돈, 착용 장비, 가방 수, 퀘스트, 퀵슬롯, 탈것)
  - PdChaMoveZone 출처 `built(saved map … at last position …)`
- **CLI:** `--save-dir`, `--no-save`, `--autosave-s` (selftest part3 는 `--no-save`)

## 3. 캡처 의존성 — 남은 것과 생성 가능한 것
| 데이터 | 현재 | 생성 가능? | 근거 / 상태 |
|---|---|---|---|
| PrChaSelect | **상태 직렬화** (UNKNOWN 필드는 템플릿 바이트) | UNKNOWN 필드 의미 확정이 필요 | §1 |
| PrChaList | **상태 직렬화** | 동일 | §1 |
| PdChaMoveZone zoneKey | 스냅샷의 zoneKey | **가능**: 7/7 맵에서 zoneKey = `[u32 1][u16 map_id][0×10]` | CONFIRMED 7/7 (257–263) |
| PdChaMoveZone 나머지 | 캡처 템플릿 + mapId + 캐릭터 + 위치 | 템플릿의 다른 필드(+24 u32, +40…) 의미 UNKNOWN | 템플릿 유지 |
| PdNpcAppear (45 B) | 캡처 | **가능성 높음**: `[u32 inst][u32 NpcTable id][u16 x][u16 y]` + 상수로 보이는 꼬리, 인스턴스 = map-catalog `predicted_t1_instance` | LIKELY — 7개 스냅샷 재구성 비교가 필요 |
| PdPortalAppear (55 B) | 캡처 | 가능성 있음: inst + 위치 float ×3 + 1.0 … | LIKELY (재구성 비교 필요) |
| PdReactorAppear (70 B) | 캡처 | 가능성 있음: inst + ReactorTable id + −1 + 위치/회전 float | LIKELY |
| PcMonsterAppear (93 B) | 캡처 | 일부: inst + MonsterTable id + 레벨 + 위치는 앎. HP·상태 필드 일부 UNKNOWN | SUSPECTED |
| 몬스터 HP | T1-monster-hp.json (캡처) | 일부 MonsterTable / CombatStatPreset 으로 확인됨 (monster-catalog) | 부분 |

- **결론 (이번에는 적용 안 함):** zoneKey 규칙만으로는 캡처 없는 맵에 들어갈 수 있어도 Appear 가 없으면 **출구 없는 빈 맵**이 됩니다(포탈 0).
- 다음 단계는 Appear 4종을 map-catalog + 테이블로 생성하고, 7개 캡처 스냅샷을 바이트 단위로 재구성해서 비교하는 것입니다. 일치하는 범위까지만 캡처 재생을 제거합니다.

## 4. HP/MP 조사 (구현 없음, 상태 필드만 저장)
| 질문 | 캡처로 확인된 것 | 추정 / UNKNOWN |
|---|---|---|
| 최대 HP/MP 결정 | T2 L9: 로그인 PrChaSelect 383/678 → 직후 PdStatArchive 384/679, 이후 상한 384. T1-2 L2: 196/80 | 최대값 공식 UNKNOWN (클라 계산으로 추정, CombatStatPresetDb / ItemStatCalcDb 관련 SUSPECTED) |
| 현재 HP/MP 패킷 | PdStatArchive mask0 0x02 = HP 만(피격, 47 B, 공격자 inst + 스킬 포함), 0x06 = HP+MP(33 B, 회복/동기화), 0x04 = MP 만(스킬 사용, T1-2) | CONFIRMED (형식) |
| 회복 | T2: 전투 중 약 1.5초마다 HP +13 (284→297→310→323→336). T1-2: 약 30초마다 MP +2 | 서버별 규칙 차이, 공식 UNKNOWN |
| 스킬 MP | T1-2 스킬 1회당 MP −1(9회 연속), T2 스킬마다 −4~5 | 스킬별 비용 = SkillTable 필드 SUSPECTED |
| 몬스터 공격 | T2: 피격마다 PdStatArchive mask0 0x02 (HP 25, 31, 19 … 감소) | 데미지 공식 UNKNOWN |
| 레벨업 | PdChangeLevel 에는 HP/MP 비트가 없음 | 레벨업 후 HP/MP 처리 UNKNOWN |
| 장비 변경 | 캡처 없음 | UNKNOWN |
| 포션 | T2 PuCharUseSkill_Heal 1건 | 회복량 패킷 확인 필요 (캡처 항목 4) |

## 5. 버프 조사
- StatArchive bit 89 (mask[11] & 0x02), 리더 0x6ff110: `[u32 n]` n × 원소(0x437840)
- 원소: `[u32 a][u32 버프 id — BuffTable(0xea4560) ref][u8 k] k×[u8 flags + 플래그별 u32/u8 (0x671600)][u32 +8][u32 +0xc][u8 +0x10][u32 +0x14][vint +0x18][u8 +0x1c][u32 +0x38]` — 구조 CONFIRMED (정적)
- 캡처 대조:
  - T1 76건: 버프 1200013, a = 0x3356, +0x14 = 0x6060c101 …
  - T2 13건: 탈것 버프 1011001, a = 버프 id
  - 원소 바이트 수가 리더 구조와 정확히 맞음
- **의미가 확정된 것은 버프 id 뿐입니다.** a, +8, +0xc, +0x14(큰 값: 시각/만료로 보이지만 epoch 불일치), vint, 플래그 원소(능력치 변화로 추정 SUSPECTED)는 UNKNOWN.
- 지속시간·능력치·이동/공격속도·이펙트 id 는 BuffTable 필드와의 대응 분석이 필요합니다(다음 단계).

## 6. 충돌 / 지형 조사 (구현 없음)
- **클라:** 충돌 = 프랍 모델(.xs) 의 `Collision` / `CollisionOff` 노드(0xb62d20 / 0xb62d62 가 노드 이름 비교). 서버는 관여하지 않습니다.
- **.trn:** XDICTERN0001 암호화. 복호화는 아직 시도하지 않았습니다(UNKNOWN).
- **서버 위치 교정:** T1/T2 캡처에서 PuChaPosNotify 에 대한 S2C 교정 패킷은 0건입니다.
- **PuLeaveLog_Position** (8초 주기, 응답 없음): `[u32 레벨][u32 EXP][u32 1][u32 맵(0x101 = 257)][…][u16 x][u16 y][u32]`. 좌표는 패킷 단위(×4)입니다. 예: 사용자 로그 `03 00 00 00 45 06 00 00 01 00 00 00 01 01 …` = L3, EXP 1605, 맵 257 [LIKELY].
- 실서버와 로컬을 같은 위치에서 비교한 적은 아직 없습니다 → 캡처 항목 6.

## 7. 실서버 캡처가 필요한 항목
| # | 실서버에서 할 행동 | 캡처할 패킷 | 알아낼 것 |
|---|---|---|---|
| 1 | 선공 몬스터(토토 방랑자 3010009)에게 맞기: 레벨·방어구를 바꿔 각 10회 이상 | PdSkillCast(몬스터), PdStatArchive(플레이어 mask0 0x02), PcIntel* | 데미지 공식(레벨 차·방어 영향), 공격 주기, 피격 시 내구도 감소 시점 |
| 2 | 위 상태에서 사망하고 부활 | PdStatArchive(bit 102 상태/사망), 부활 Pq/Pr, PdChaMoveZone, kind 7 | 사망 패킷, DeathPenalty(내구도 −20?), 부활 위치, EXP 감소 |
| 3 | 망치 던지기(2160003)로 몬스터 여러 마리를 여러 번 맞히기, 빗맞히기 포함 | PuCharUseSkill_AreaEvent, PdAreaEvent*, PdStatArchive(몬스터) | 판정 범위, 데미지, 다중 적중 |
| 4 | HP/MP 가 줄어든 상태에서 빨간/파란 포션, 치유 물약, 신속 물약 사용 | PuCharUseSkill_Buff/Heal, PdSkillCast, PdStatArchive(bit 1/2/89) | 회복량, 버프 원소 필드, 지속시간 |
| 5 | 그레이시아스와 대화 → 마이플래닛 생성·입장 | PuNpcInteract*, 그 이후 전부 | 마이플래닛 서비스 흐름 |
| 6 | 다리·울타리 등 장애물로 걸어 들어가기 (맵·좌표를 기록) | PuChaPosNotify, S2C 전부 | 실서버에서도 통과하는지 / 교정 패킷이 있는지 |
| 7 | 던전 입장, 한 판 플레이, 퇴장 | 전부 | 던전 흐름 |
| 8 | (필요 시) 같은 장비로 오래 사냥 → 내구도 감소 → 수리 type 5 / 6 | kind 7, PqRepair/PrRepair | 감소 규칙, 전체 수리 응답 형식 |
| 9 | 로그아웃 → 같은 캐릭터로 재접속, 그리고 서버 재시작 후 접속 | PrChaSelect, PdChaMoveZone | 위치 z 규칙, 저장 범위 확인 |

## 8. 검증
- `python tools/local_server/ep_selftest.py`: 수정 전 ALL OK → 수정 후 **ALL OK** (part6 재구성 154 동일, part10, part11 신규).
- part11 검증 내용:
  - 템플릿 상태 → PrChaSelect·PrChaList 캡처와 바이트 동일
  - 바꾼 상태(레벨, EXP, HP/MP, SP, 스킬, 돈, 새 장비, 장비 해제, 퀘스트 진행/완료, 퀵슬롯, 탈것, 맵) → 원본 리더 디코드 OK, 직렬화 바이트를 다시 읽어 같은 값
  - 임시 폴더에 저장 → 새 Shared 로 로드 → PrChaSelect 동일
  - 재접속 핸들러 → 저장된 맵 258·위치 (56.73, 61.33, −0.81) 로 PdChaMoveZone, 원본 리더 디코드 OK
- part3 재진입: 이전에는 맵 257 을 기대했습니다. 이제는 캡처 T1-1 c5 와 같은 **258** 로 들어갑니다(서버 상태 기반).
- **실제 한국 클라이언트 테스트는 아직 하지 않았습니다.**
