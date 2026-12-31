# 인스턴스 던전 (T1 2026-10-04)

캡처 `analysis/net/T1-20261004-013539`: i1 '지붕 없는 동굴' 입장 t 8321 → 사망·부활 t 8548~8559 → 보스 처치·클리어 t 8782 → 보상 상자 t 8806 → 출구 t 8875,
i2 '직업 훈련장' 입장 t 9027 / 9150 ([job-change.md](job-change.md)).

## 맵 ID · 인스턴스 번호
| 항목 | 규칙 | 근거 |
|---|---|---|
| 던전 맵 ID | `0x400000 | N << 10 | layer << 3 | variant` (MapDb 그룹 `iN`, `<Map layer variant>`) | i1 0x00400409, i2 0x00400809 (4/4). layer/variant 비트 분할은 LIKELY (L1V1 만 관측) |
| zoneKey | `[u32 2][u32 맵 ID][u32 0][u32 1]` (필드 맵은 `[u32 1][u16 맵]...`) | PdChaMoveZone / PuChaMoveZoneAck 4/4 |
| 엔티티 | `0x7000_0000 | N << 20 | 슬롯` — 슬롯 순서는 필드 맵과 같음 (NPC → 몬스터 → 포탈 → 리액터 → 통) | i1 **38/38 바이트 동일** (NPC 3, 포탈 1, 리액터 26, 통 8; 몬스터 수 31 = 서버 굴림) |

## 흐름
| 단계 | 패킷 | 비고 |
|---|---|---|
| 입구 포탈 접근 | C PqQueryDungeonStatus [N] → S PrQueryDungeonStatus [N][0][0] | 2회차 i2 [2][73,088][120,550] (의미 미확인) |
| 입장 | C PuEnterDungeon [포탈][N][플래그 1/0] → S PdChaMoveZone 73 B, 맵 파일 `#start` 위치 | i1 (135.54, 60.82, −0.15) |
| 맵 진입 후 | 맵 오브젝트 + MapDb `mapBuffId` 버프 (i1 1013067 빠른 발걸음) + PdDunNormalMissionProgressOnEnter [1][0][1] | |
| 미션 몬스터 처치 | PdQuestUpdateMission(퀘스트) → OnEnter [1][0][1] → OnUpdate [idx][count][goal] | DunNormalTable `DunNormalMission type=killMonster` |
| 클리어 | PdDungeonClear [1][1][1][1] · [1][1][1][0] → PdDunNormalResult [15][16][0] → PdDungeonRankUpdate [5] → 리액터 'clear' 신호 9 개 → **출구 PdPortalAppear 43 B** (0x70000E38, 출구 리액터 위치 ×4 버림) → 보스 EXP PdChangeLevel | Result/Rank 값 의미 미확인 (T1 값 그대로) |
| 'clear' 신호 대상 | 'clear' 트리거가 있는 맵 리액터 전부, **단 다른 리액터가 PiReactorCall 로 부르는 리액터 제외** (안내 화살표 5010035 는 보상 상자 15000039 가 열린 뒤) | T1 9/9 + 5/5 (LIKELY) |
| 보상 상자 | PiGiveDungeonReward → 인벤토리 아카이브 1 개: 마블 (moneyMin~Max, T1 16) + 장비 1 + 별의 씨앗 206061001 ×1 | T1 장비 201031003 은 RewardItems 목록에 없음 → 월드 드랍(treasureHighClass) 규칙 미확인 |
| 출구 | PuEnterPortal [0x70000E38] → 던전 MapDb `rebirthMapId` 맵 (i1 → 263) | T1 도착 (37.76, 91.28) / Localhost 입구 포탈 near() (37.18, 92.52) |
| 사망 | PdOpenRebirthDlg [0][EXP 손실 142][0] → PuCharRebirth [5] → 같은 인스턴스 `#start` + 버프 **1023003 기절 후유증 60 s** | EXP 손실 계산식 미확인 (Localhost 0) |

## Localhost (2026-10-05) ✅ selftest part 27
- `world_state`: 던전 맵 ID · zoneKey · 인스턴스 대역, World.new_dungeon (입장마다 새 인스턴스), dungeon_by_group.
- `dungeon.py`: DunNormalTable (71 개) 파서, 패킷 빌더 7 종 (**T1 바이트 동일**), 보상.
- `ep_server`: on_PqQueryDungeonStatus, on_PuEnterDungeon, `_dungeon_zone_ack` (맵 버프 · 미션), `_dungeon_kill` / `_dungeon_clear`, `_dungeon_portal` (출구 · 층 포탈 `iN:L`), 던전 부활 [5].
- 다른 던전: 출구 리액터(IDoutpotal 모델)가 i1 · 1 곳에만 있어 나머지는 **출구 위치 미확인 → 플레이어 옆** (Localhost 선택).
  미션 종류 `triggerReactor` (21 개) 미구현 — killMonster (90 개) 만. 다층 던전 층 이동 variant 선택 규칙 미확인 (무작위).
- 게임 안에서 나갔다 들어오면 (던전 안 저장) → rebirthMapId 마을로 입장 (T1 미관측, Localhost 선택).
- K 실기 미확인.

## 2026-10-06 K 실기 피드백 수정 (selftest part34)
| 문제 | 원인 | 수정 |
|---|---|---|
| 뜨거운 수렁 (i5) 입장 시 클라 종료 (2/2) | PdDunNormalMissionProgressOnEnter 를 `[n][진행][첫 목표]` 로 보냄. 원본 리더는 `[u32 n][(u32 진행, u32 목표) × n]` — 미션 2 개인 i5 에서 24 B 를 읽으려다 16 B 뿐 → 리더 예외 = 클라 종료 (CONFIRMED, 원본 리더 24/16 MISMATCH → 24/24 OK). 미션 1 개 던전은 우연히 맞았음 | 쌍 목록으로 생성 (T1 i1 `[1][0][1]` 동일) |
| 던전 몬스터가 벽·창살 통과 | 서버 충돌이 맵 카탈로그를 숫자 ID 로만 찾아 던전 인스턴스 (0x400000\|…) 는 `StopIteration` → **모든 던전에 서버 충돌 없음** | 키 `i<N>:L<층>V<변형>` 으로 찾음 (i6 벽 8,126) |
| 티라 지하감옥 창살 너머 몬스터가 인식·통과 | 창살 = 리액터 (창살문 15020012 등) 모델 '$' 메시 — 서버 충돌에 리액터가 없었음 | 리액터 현재 상태 모델 (ReactorTable b7: Birth 1502001200 닫힘 / Open 1502001201 문 열림) 의 '$' 메시를 동적 벽으로 (몸통 높이 대역으로 잘라 열린 문 구멍 유지), 상태 변경·제거·재등장 때 교체. **닫힌 리액터 벽 너머로는 선공 인식 안 함** (localhost 규칙, 사용자 지적; 일반 벽 시야 규칙은 UNKNOWN 유지) |
플레이어 통과는 클라 충돌 (리액터 '$' 메시) 이라 서버가 막지 못함 — 클라가 창살을 통과한다면 별도 원인 (K 실기 확인 필요).
