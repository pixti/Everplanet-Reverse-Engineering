# 구조물 충돌 (Collision) 분석 — 2026-10-02

증상 (사용자, 한국 클라 + localhost): 건물·울타리·장식물 등 맵 구조물은 통과하고, 광물은 통과하지 못함.

도구 (모두 읽기 전용):
- `tools/collision/xdic.py` — XDIC 컨테이너 (.xs / .smy / .trn) 해독기 (이번에 새로 확인한 형식)
- `tools/collision/prop_collision.py <map>` — 맵 프랍의 `$block` 메시 → 월드 AABB (`analysis/collision/<map>.json`)
- `tools/local_server/collision_diag.py` — 서버 진단 로그 (위치 보정 없음)
- selftest part16

상태 표기: CONFIRMED / LIKELY / UNKNOWN.

## 1. 충돌을 어느 계층에서 처리하나

| 질문 | 근거 | 판정 |
|---|---|---|
| 서버가 자기 캐릭터 위치를 보정하나 (B/C) | T1 C→S PuChaPosNotify 1,200 + T2 643 에 대해 자기 캐릭터 위치를 돌려보낸 S→C 패킷 0. S→C `PdChaPosNotify` 809 건은 **모두 다른 플레이어** id (1506, 1445, 1612 …) | 보정 없음 **CONFIRMED** (캡처 범위) |
| 맵 진입 때 서버가 "충돌 켜기" 같은 패킷을 보내나 (서버 영향) | T1 실서버가 진입 8 s 안에 보냈지만 우리 서버는 보내지 않는 S→C 클래스: PdAchvUpdateMission, PdChaSnapshots/PdChaAppear (다른 플레이어), PdItemAppear, PdNpcIdlePathMove, PdSkillCast 등 — 충돌/물리 관련 없음. `PhysicsProperty` 클래스는 캡처에 0건. 우리 진입 PdChaMoveZone 은 T1 재접속 캡처와 바이트 동일 | 근거 없음 → 서버 영향 **UNKNOWN (가능성 낮음)** |
| 클라가 충돌을 처리하나 (A) | 프랍 모델의 충돌 노드를 클라가 해석 (아래 3장, 정적 코드) | **LIKELY** — 실서버 설계는 A |
| 특정 구조물만 서버 데이터가 필요한가 (D) | 서버측 충돌 데이터·패킷 흔적 없음 | **UNKNOWN** (근거 없음) |

## 2. 광물 vs 구조물

| | 광물 (예: 518 구리 광맥 12310008) | 건물 (259 WeaponShop00) | 울타리 (259 T1Fence01) |
|---|---|---|---|
| 생성 경로 | **서버** PdReactorAppear → 클라 엔티티 | 클라가 맵 파일 MoProp 에서 직접 로드 | 같음 (MoProp) |
| 모델 | `Gadget/Reactor/Ore/12310001Grass02.xs` | `Prop/Evergreen/T1/WeaponShop00.xs` | `Prop/Evergreen/T1/T1Fence01.xs` |
| 씬 노드 | `$Desert_Ston_Y09` (보이는 메시, `$` 접두) | 보이는 메시 `$Object..` + **`$block`** (재질 없는 숨은 메시) | 부모 `$Object02` 아래 보이는 메시, `$block` 없음 |
| User 속성 | shadow, footable=1, translucent=ground | shadow, translucent=wall | shadow, footable=1 |

- 광물만의 별도 충돌 데이터 (.nav 등) 없음: `Gadget/*.nav` 176개는 아바타 애니메이션 파일 (클라 문자열 `avatar.nav error`, `face.nav error`) — 충돌과 무관 (**CONFIRMED**).
- 데이터 종류는 같음 (`$` 노드 = 클라가 충돌 메시로 만드는 노드). **차이는 생성 경로**: 서버가 만든 엔티티 (리액터) 는 막히고, 클라가 맵 파일에서 만든 프랍은 안 막힘 (사용자 관찰).
- 맵 terrain 쪽: `.trn` 해독 결과 청크 ALT2 (고도 177×129), FAL2, SMP1, AMP1, CNK1, VIL1, **BMK1** (청크당 8×8 셀 × 2 bit). BMK1 은 구조물 위치와 무관 (모든 인덱싱 변형에서 구조물 3~9 % = 식물과 같은 수준) → 충돌 마스크 아님, 의미 UNKNOWN.
- 맵 파일 `MoPath id="block…"` (전체 629개) = 맵 가장자리를 따라가는 선 (259 block01 = 서쪽 x≈28) — 건물과 무관, 클라 사용 여부 UNKNOWN.

## 3. 데이터 흐름 (확인된 범위)

```
맵 파일 MoProp (pos, orient w x y z, scale, heightOffset, propPath)          CONFIRMED (맵 파일)
 → Prop <propPath>.xs  XDIC 'SCENE001'                                    CONFIRMED (해독)
     [4 'XDIC'][8 종류][u32 n][n×12 표: epcrypt 키 0xf491a012 (클라 0xaf74d0)][청크…]
     청크 첫 바이트 'R' 원본 / 'Z' QuickLZ (0xaf7925 'R' 비교), 0x03 = QuickLZ 헤더 그대로 (MESH, .trn)
     chunk1 <Scene><User …/>  chunk2 <SiNode> 씬그래프  MESH 지오메트리  BML0 재질
 → 노드 이름 검사 (Thai 0xb62be0 / K 0xb617f0): 이름이 '$' 로 시작 → 충돌 플래그, '$block' 별도 표시,
   'Collision' → 켜기, 'CollisionOff' → 끄기 (자식에게 상속)                CONFIRMED (정적)
 → 메시 생성 (Thai 0xb63aa0 / K 0xb626b0): 플래그가 있으면 충돌 메시 객체 생성 (Thai 0xb66200 / K 0xb64e10)
   후 씬에 연결                                                            CONFIRMED (정적)
 → 플레이어 이동 충돌 검사                                                  UNKNOWN (함수 미확인)
```
- 프랍 모델 전체 조사: 구조물 1,401 중 `$` 노드 1,367, `$block` 583; 식물 274 중 `$` 243, `$block` 48; 리액터 모델 2,684 중 `$` 2,435.
  → `$` 는 거의 모든 모델에 있음 (충돌 전용 표시라기보다 "충돌 메시를 만드는 이름" — 풀·꽃도). `$block` = 보이지 않는 차단용 메시 (LIKELY: 벽 차단, 보이는 `$` 메시 = 지면/발판·선택).
- 건물 차단 데이터는 클라 리소스 안에 **존재** (CONFIRMED). 서버가 따로 가진 충돌 데이터 흔적은 없음.

## 4. 실서버 궤적과 `$block` 비교 (T1 캡처, 맵 257~263, 2,009점: 자기 + 다른 플레이어)

| 맵 | 점 | `$block` 2D 안 | 내용 |
|---|---|---|---|
| 257 | 508 | 31 | 모두 다리 (Bridge02/03, footable — 위를 걷는 구조물) |
| 258 | 400 | 0 | |
| 259 | 142 | 4 | WeaponShop00 **가장자리 0.17~0.57** (벽에 붙음) |
| 260 | 228 | 28 | 다리 21, WayPoint00 (translucent=ground 발판) 7 |
| 261 | 111 | 1 | WayPoint00 |
| 262 | 73 | 2 | DockYard02 (footable) 가장자리 |
| 263 | 547 | 4 | Gate02 (아치 문), EVHouse02 가장자리 0.37 |

→ 실서버 플레이어는 건물 `$block` 깊숙이 들어간 적이 없음 (가장자리 0.9 이내만; AABB 는 메시보다 큼). **LIKELY: 실서버에서는 건물 벽이 막혔다.**
(표본이 작고 플레이어가 일부러 벽에 들어가려 한 기록은 아님 → CONFIRMED 아님.)

## 5. 서버 이동 로직 (현재)

`client → PuChaPosNotify → 서버 상태 갱신` (saved_pos, 몬스터 AI 기준 위치). 검증·보정 없음 — T1/T2 실서버와 같은 구조.
따라서 "서버가 좌표를 받아들여서 통과된다" 는 설명은 실서버 동작과 맞지 않음: 실서버도 보정 패킷을 보내지 않았는데 (캡처) 벽은 막혔던 것으로 보임 → 차단은 클라 이동 단계에서 일어나야 함.

## 6. 원인 판정과 조치

- **원인: UNKNOWN.** 데이터 (`$block`) 는 있고, 서버 보정은 원래 없고, 서버가 충돌을 켜는 패킷도 찾지 못함.
  남은 후보 (모두 검증 필요):
  1. 한국 클라가 맵 프랍 충돌 메시를 만들지 않거나 이동 검사에 넣지 않음 (클라 쪽 조건; 리액터 엔티티는 다른 경로)
  2. 실서버에서도 프랍은 통과 가능 (4장 근거로는 가능성 낮음)
  3. 아직 모르는 서버 요인
- **위치 보정을 구현하지 않음**: 실서버가 자기 위치를 보정한 패킷이 캡처에 없어 어떤 패킷으로 보정해야 하는지 UNKNOWN. 임의 박스·거리 체크·좌표 하드코딩은 하지 않음 (요청 사항).
- **진단 구현** (`collision_diag.py`, 기본 켜짐, `--no-collision-log` 로 끔): PuChaPosNotify 를 1 s 간격 `POS map … (x, y, z)` 로 기록하고,
  실제 게임 데이터 (`$block` 월드 AABB) 안에 들어가거나 나올 때 `COLLISION INSIDE $block … <prop> aabb …` / `COLLISION left $block` 를 기록. 응답은 바꾸지 않음.

## 7. 실제 클라이언트 테스트 (판정용)

### 7.1 한국 클라 + localhost (진단 로그)
```
RunEverPlanetServer.bat --start-map 259
```
맵 259 Working Camp (캡처 맵). 좌표는 월드 단위 (로그 POS 와 같음):

| # | 대상 | 위치 | 예상 (실서버 기준 LIKELY) |
|---|---|---|---|
| 1 | 건물 벽: 무기 상점 WeaponShop00 | 중심 (121.9, 55.8), `$block` x 117.7–126.1, y 51.5–60.1 (무기 상인 NPC 4010018 (118.3, 51.8) 옆) | 벽에서 멈춤 |
| 2 | 울타리 T1Fence01 (`$block` 없음, `$` 메시만) | (127.2, 53.9), (126.3, 58.8) | UNKNOWN |
| 3 | 장식물 Drum00 (`$block` 있음) / 빨래 T1Wash01 | (135.9, 48.8) / (89.9, 42.2) | 막힘 (LIKELY) |
| 4 | 광물 (리액터) | 518 Brothers Farm 구리 광맥 (134.7, 27.5) — `RunEverPlanetServer.bat --uncaptured-maps --start-map 518` | 막힘 (사용자 관찰) |
| 5 | 열린 바닥 | (110.0, 62.0) | 통과 |
| 6 | 대각선 | 무기 상점 모서리 (117.7, 51.5) 쪽으로 대각선 이동 | 벽을 따라 미끄러짐 또는 멈춤 |
| 7 | 모서리 | 같은 모서리 | |
| 8 | 반복 통과 시도 | 무기 상점 중심 방향으로 계속 이동 | |
| 9 | 맵 전환 후 | 259 → 258 → 259 후 1 다시 | |

필요한 로그: `tools\local_server\logs\ep-*.log` 의 `COLLISION INSIDE $block` / `POS map` 줄 (어디서 몇 단위 안까지 들어갔는지).

### 7.2 비교 테스트 (원인 판정에 결정적)
- **A. 태국 T1 클라 (EverPlanet_Free_Server) + 같은 localhost 서버**, 같은 무기 상점 벽: 막히면 → 한국 클라 쪽 원인, 통과하면 → 서버 쪽 요인 가능성.
- **B. T2 실서버 관찰 (수정 없음)**: 아무 마을 건물 벽으로 걸어가 보기. 막히면 → 원래 게임은 막는다 (CONFIRMED 로 승격).
- **C. (선택) 한국 클라 Frida 추적** — 맵 259 진입 동안 프랍 충돌 메시가 만들어지는지:
  ```
  python tools/ftrace.py --attach GameClient.exe --func b64e10:4 --func b626b0:5 --backtrace --max 0 --duration 120 --out analysis/trace/k-collision-259.jsonl
  ```
  (K 주소 = GameClient_DP.exe 기준, 태국 0xb66200 / 0xb63aa0 과 바이트 시그니처 일치. 한국 exe 는 패킹되어 있어 Frida 부착이 막힐 수 있음 → 실패하면 생략.)

## 8. 회귀

진단은 로그만 추가 — Portal 진입 위치·NPC·리액터·몬스터 AI/추격·위치 저장·재접속 복원·맵 전환 동작은 바뀌지 않음.
selftest ALL OK (part6 154 동일, part12~15 유지, part16 신규).

## 9. 남은 UNKNOWN (플레이어)
- 플레이어 이동 충돌 검사 함수와 프랍 충돌 메시의 연결 여부 (한국 클라).
- `$` 보이는 메시와 `$block` 의 역할 차이 (지면/선택 vs 차단 — LIKELY), `footable` / `translucent` 의 영향.
- BMK1 / FAL2 / VIL1 / CNK1 terrain 청크 의미, `MoPath block*` 의 사용 여부.
- 자기 위치 보정에 쓸 수 있는 서버 패킷 (캡처 없음).

## 10. 정정된 관찰 (사용자, 2026-10-02) 과 문제 분리

- 플레이어: 울타리·건물·구조물 모두 통과.
- 몬스터: 건물·일반 구조물은 통과, 울타리 같은 일부 오브젝트에서는 막히는 것처럼 보임.
- 몬스터가 플레이어와 멀어지면 다른 위치로 순간이동.

세 가지를 같은 문제로 보지 않는다.

## 11. 몬스터 이동 구조 (현재 서버, 변경 없음)

- 서버가 모든 몬스터 위치를 가짐: 현재 구간 (x0,y0 → x1,y1, 시작 시각, 속도) 의 **직선 보간** (장애물 무시).
- 배회: home + 측정 오프셋 (T1 캡처 1,641개, 최대 80 단위 = 20 월드) 으로 `PdIntelIdlePathMove` (시작 = 서버 현재 위치).
- 추격: 피격 → state 4, 1 s 후 state 5 + `PcIntelMoveApproach` (서버 현재 위치 → 플레이어 위치, run 속도), PuChaPosNotify 마다 최대 1.8 s 간격 재전송.
- leash: 서버가 계산한 몬스터–플레이어 거리 > 80 (패킷 단위) → state 6 + `PcIntelMoveTo` (서버 현재 위치 → 스폰 포인트, walk 속도) — **aggro release + 스폰 복귀** (respawn 아님).
- respawn: 사망 후 regenTime 뒤 `PcMonsterAppear` (스폰 위치, 최대 HP) — 로그 `RESPAWN after death`.
- 모든 이동 패킷의 시작점은 **서버가 계산한 위치**. 클라가 몬스터를 다른 곳에 그리고 있었다면 새 패킷을 받는 순간 그 시작점으로 옮겨 그림 (스냅).

## 12. 순간이동 사례 분석 (logs/ep-20261002-184509.log, 맵 515)

| 시각 | 이벤트 |
|---|---|
| 2423.5 | 515 재진입 → 몬스터 Appear (스폰 위치) |
| 2441.38 | 플레이어가 0x7020302C / 0x7020302D 를 **근접 공격** (Dd, 플레이어 위치 ≈ (164,195)) |
| 2442.40 | 추격 시작: 서버 위치 0x7020302C **(110,241)**, 0x7020302D **(106,244)** → 플레이어 (164,195) — 거리 70~76 |
| 2443.06 | 0x7020302D leash (state 6) + `PcIntelMoveTo` (106,244) → 스폰 (149,199) |

- 근접 공격이 맞았으므로 클라에서는 몬스터가 플레이어 옆에 있었음. 서버는 70 단위 떨어진 곳이라고 계산 → **서버/클라 위치 불일치** (CONFIRMED, 이 사례).
- 순간이동 = leash 의 `PcIntelMoveTo` 가 서버 위치 (106,244) 에서 시작 → 클라가 그 지점으로 스냅 후 스폰으로 걸어감. **respawn 아님** (그 시각 PcMonsterAppear 없음) — CONFIRMED.
- 서버 배회 경로 스폰 (149,199) → (106,244) 는 맵 515 의 **Restaurant01 건물 충돌 메시를 관통** (실제 모델 지오메트리 9개 벽면, 아래 13장).
- 불일치 원인 후보 (구분 UNKNOWN): (a) 클라가 몬스터 이동에 충돌을 적용해 건물/울타리 앞에서 멈춤, (b) 진입 직후 보낸 첫 배회 패킷을 클라가 아직 몬스터를 만들기 전이라 무시, (c) 기타.
  다음 테스트 로그 (`--ai-log`) 로 판정.
- "맵 밖에서 나타남" 도 같은 메커니즘으로 설명 가능 (LIKELY): 서버만 아는 위치 (배회 목표가 건물 너머 / 맵 경계 너머) 에서 시작하는 다음 이동 패킷 → 스냅.

## 13. 충돌 지오메트리 (실제 모델 메시)

- MESH 청크 해독 (`xdic.decode_mesh`): 정점 수 = 바이트 3 u32, 정점 f32×3 이 오프셋 11부터, 마지막 구간 [0x31][u16 인덱스 수][u16 인덱스] — 정점 범위가 모델 boundingBox 와 일치 (CONFIRMED), 무작위 300 모델 메시 95 % 해독.
- `tools/collision/geometry.py`: 클라 규칙 (`$` 이름 / Collision / CollisionOff 상속) 으로 충돌 대상인 메시만, 월드 변환 후 거의 수직 삼각형 (|법선 z| < 0.5, 높이 ≥ 0.3) 을 2D 벽 선분으로.
- 울타리 (T1Fence01): `$block` 없음, 보이는 메시가 `$Object02` 아래 → 충돌 메시 (클라 규칙상). 건물: 보이는 `$` 메시 + `$block`. 광물: 보이는 `$` 메시. → 몬스터가 "울타리는 막히고 건물은 통과" 하는 차이를 **데이터 종류로는 설명할 수 없음** (UNKNOWN).

### 실서버 몬스터 이동 vs 벽 (T1 캡처, 서버 → 클라 이동 패킷)
| 맵 | 배회 (벽 관통) | 추격 (벽 관통) | 복귀 | 관통 대상 상위 |
|---|---|---|---|---|
| 257 | 605 (165, 27 %) | 5 (1) | 2 | StarGrave01, Tree12, StoneWall02 |
| 258 | 567 (227, 40 %) | 7 (2) | 1 | Wall01_03 135, D2Ston01_1 |
| 260 | 360 (57, 16 %) | 6 | | Tree12, Tree11 |
| 261 | 97 (13) | 3 (3) | 2 (2) | B3_Wall01 |
| 262 | 257 (53) | | | Tree09 |
| 263 | 109 (12) | | | Weed01 |

→ **실서버도 몬스터를 충돌 메시를 관통하는 직선으로 보냄** — 장애물을 피하는 서버 경로 계산 (B) 의 근거 없음 (UNKNOWN 에서 "근거 없음" 으로). 우리 배회 목표의 관통 비율 (257 29 %, 258 45 %, 515 20 %, 518 35 %) 도 실서버와 비슷.
→ 실서버 클라도 같은 상황이었다면 스냅이 있었을 것 — 확인할 캡처 없음.

### 판정 (몬스터)
| 가설 | 판정 |
|---|---|
| A. 클라가 몬스터 이동에 충돌 적용 | UNKNOWN (사용자 관찰 "울타리에서 막힘" 은 부합, 건물은 통과한다는 관찰과는 데이터로 구분 불가) |
| B. 서버가 이동 좌표를 충돌에 맞게 보정 | 실서버 캡처에 근거 없음 (관통 경로를 그대로 보냄) |
| C. 울타리 모델 충돌 때문에 클라가 막음 | UNKNOWN (A 의 부분; 울타리도 건물도 충돌 메시 있음) |
| D. 우리 이동 패킷의 좌표/보간 때문에 그렇게 보임 | 순간이동은 **D 확인** (서버 위치 기준 시작점 → 스냅). "막힘" 은 UNKNOWN |

## 14. 추가한 진단 / 실험 옵션 (기본 동작 변경 없음)

| 옵션 | 기본 | 내용 |
|---|---|---|
| (항상) | 켜짐 | `AI LEASH 0x… (aggro release, NOT respawn): server pos … player … dist … > leash 80 -> return to spawn …`, respawn 은 `RESPAWN after death` |
| (항상) | 켜짐 | `AI DIVERGENCE 0x… hit by the player at … but server pos … dist …` — 플레이어 공격 위치와 서버 몬스터 위치가 24 단위 (6 월드) 이상 다르면 |
| `--ai-log` | 꺼짐 | 모든 배회 (`AI idle … CROSSES collision walls of […]`) / 추격 (`AI chase … server pos … player … dist …`) 기록, 맵 벽 지오메트리 로드 |
| `--wander-avoid-walls` | 꺼짐 | 실험: 배회 목표를 측정 오프셋 중 벽을 관통하지 않는 것으로 고름 (실서버와 다른 동작일 수 있음) |
| `--ai-resync-on-hit` | 꺼짐 | 실험: DIVERGENCE 시 서버 위치를 공격자 옆으로 옮김 (클라의 정확한 위치는 UNKNOWN) |

## 15. 다음 테스트 (몬스터)
```
RunEverPlanetServer.bat --uncaptured-maps --start-map 515 --ai-log
```
1. 515 에서 몬스터 근처를 몇 분 관찰 (울타리/건물 근처) → 로그 `AI idle … CROSSES` 이동이 클라에서 실제로 막히는지 (그 몬스터가 벽 앞에서 멈추는지) 확인.
2. 몬스터를 때리고 멀리 달아나기 → `AI DIVERGENCE` / `AI LEASH` 줄과 화면의 순간이동이 일치하는지.
3. 같은 절차를 `--wander-avoid-walls --ai-resync-on-hit` 추가로 반복 → 순간이동이 줄어드는지 (실험 비교).
필요한 것: 로그 파일 + 순간이동/막힘을 본 대략의 시각.

플레이어 충돌 (1~9장) 은 별도 문제로 유지 — 7.1/7.2 테스트 그대로.

---

# 2026-10-03 — 원본 클라 충돌 처리 역추적 + CollisionWorld 프로토타입

상태 표기: **CONFIRMED (정적)** = 디스어셈블로 확인, **CONFIRMED (데이터/캡처)**, **LIKELY**, **UNKNOWN**.
주소: Thai `EverPlanet_Free_Server/GameClient.exe` / K `GameClient_DP.exe` (K 는 바이트 시그니처로 1:1 대응, 아래 19개 함수 모두 일치 n=1).
3장의 "플레이어 이동 충돌 검사 UNKNOWN (함수 미확인)" 과 1장의 "클라 처리 LIKELY" 를 이번에 정적으로 확정했다.

## 16. 원본 클라이언트의 이동 충돌 흐름 (CONFIRMED 정적)

| 단계 | Thai | K | 내용 |
|---|---|---|---|
| 캐릭터 물리 객체 | 0x8874f0 | 0x5bfd40 | `Physics` (RTTI). **CzCharacterBase 생성자 0x8b3e20 에서만** 생성: `Physics(MapHolder, 0.3, 1.0)` (0.3 = 반경 LIKELY) |
| 매 프레임 | 0x872af0 (CzCharacter) → 0x888d10 → 0x889070 | 0x5c1560 / 0x5c18c0 | Physics 상태 +0x34: 0 지상 (0x889390 → 0x889940 / 0x88a010), 1 공중 (0x88a830 / 0x88ad80), 2 (0x88bd20) — **모든 상태가 충돌 질의를 호출** |
| 접촉 컨텍스트 | 0x889070 안 | | vtable 0xd538f8: MapHolder, 프랍 노드 리스트 (+0x28), 삼각형 리스트 4개 (MapHolder+0x50638…0x50668) |
| 주변 프랍 수집 | 0x6ce910 → MapHolder 0x61c450 → 0x725ab0 | 0x5bad10 / 0x5ad290 / 0x592e10 | MapHolder 쿼드트리 (+0x501fc) 의 **MapEntity** 중 충돌 노드 리스트 (+0x6c) 가 있고 **+0x7c (충돌 끔) == 0** 이고 박스가 겹치는 것 → 노드를 컨텍스트 +0x28 에 추가 |
| sweep | **0x6cfca0** | 0x5bc0a0 | 구 (xy 스케일 타원) sweep, 서브스텝. 대상 삼각형 (36 B) 은 아래 |
| ├ 지형 | 0x61b4a0 | 0x5ac2e0 | 높이맵 셀 (1 월드 단위) |
| ├ **MoPath block 벽** | 0x61b9e0 | 0x5ac820 | 맵 파일 `MoPath id="block*"` 폴리라인 → **z −30..+30 수직 사각형 2개씩**. id[5]=='1' → 리스트 +0x60, 그 외 +0x5c (구분 의미 UNKNOWN) |
| ├ 맵 경계 | 0x61b9e0 끝 | | 바깥 청크 가장자리 벽 (MapHolder+0x50214 == 3 이면 생략, 조건 UNKNOWN) |
| ├ 액체 평면 | 0x61c230 | 0x5ad070 | 청크별 물 높이 |
| └ **프랍 메시** | 0x6d0460 | 0x5bc860 | 노드의 PhysicsProperty → CmMesh / MeshBvTree (0xb54240) 삼각형 (hit type 5) |
| MoPath 로딩 | 0x607330 (0x609b1a) | 0x59a96f | id 앞 5글자 == "block" → 경로 (Vertex 의 베지어 제어점, 0x4735c0 이 점열로 변환) 를 청크 리스트 (+0x34) 에 |
| 프랍 등록 | 0x60d360 | 0x59e180 | MapEntity (vtable 0xd5f9c8) 를 쿼드트리·리스트에 등록 |
| **끼임 방지** | 0x725a50 → 0x725e40 | 0x592db0 | 등록 시 MapHolder+0x50290 (= **자기 캐릭터 위치**, 0x818beb / 0x80e155 에서 설정) 가 그 엔티티 충돌 메시와 겹치면 **그 엔티티 충돌을 끔** (+0x7c = 1) |

- 충돌 메시 생성 (0xb62be0 → 0xb63aa0 → 0xb66200): `CmMesh` (+ `MeshBvTree`) 를 `PhysicsProperty` 에 붙임.
- PhysicsProperty+0x18 플래그: bit0 = 모델 User `footable="1"` (0xb622e0), bit1 = 메시 이름 `$block` (0xb62cd7). **비트 검사는 바닥 질의 (0x61d950, 0x61ce30) 에만** 있음 — 수평 sweep (0x6d0460, 0x6ceed0, 0x725ab0, 0x725b80) 은 플래그를 보지 않음 → **'$' 메시는 footable 여부와 관계없이 (풀·울타리·드럼 포함) 수평 이동을 막는다**.
- 서버: 자기 위치 보정 S→C 패킷 0 (1장, T1 1,200 / T2 643). `PdChaMoveServer` = 게임 서버 주소 + 토큰 (위치 아님), `PdChaPosNotify` 809 = 다른 플레이어.
  → **플레이어 충돌 = 클라 처리 CONFIRMED (정적 + 캡처)**. 기존 결론 "client-side 가능성 높음" 을 검증 대상으로 삼은 결과 확정. 서버 보정이 원본이라는 근거 없음.

### 몬스터 (CONFIRMED 정적)
- 클래스 계층 `CzMonster → CzIntel → CzUnit → CzObject` (RTTI). `Physics` 는 CzCharacterBase 전용 → **클라는 몬스터 수평 충돌을 하지 않는다**.
- 몬스터 (CzObject::[9] 0x4128d0) 는 0x61b290 수직 레이 (지형 + 프랍, footable 노드) 로 **바닥 높이만** 맞춘다.
- T1/T2 (프리서버) 는 벽 관통 직선 경로를 보냈다 (13장). 원본 넥슨 서버의 몬스터 경로 규칙은 **UNKNOWN**.
- → 몬스터가 구조물을 통과하지 않게 하려면 **서버가** 경로를 정해야 한다 (클라는 받은 경로를 그대로 그림 → 서버 위치 = 클라 위치, 스냅 없음).
- 10장 사용자 관찰 "몬스터가 울타리에서 막히는 것처럼 보임" 은 클라 충돌로는 설명되지 않음 (UNKNOWN, 바닥 스냅 착시 가능성).

## 17. 정정 — '$' 충돌 플래그 규칙 (CONFIRMED 정적, 0xb62c4f)
- 이전 (geometry.py / prop_collision.py): '$' 노드 아래 자식은 모두 충돌로 상속.
- 실제: **이름이 있는 노드는 `이름[0] == '$'` 로 다시 계산**, 이름이 없는 노드만 부모 값을 상속. `Collision` / `CollisionOff` 는 이름이 아니라 다른 노드 문자열 (0xb3fd10) 과 비교 — 데이터에서 0건 (용도 UNKNOWN).
- 공통 함수 `prop_collision.collision_flag()` 로 통일. `$block` 풋프린트 (part16) 출력은 동일.
- 예: T1Fence01 = 이름 없는 SiMesh 가 `$Object02` 아래 → 충돌. EverHouseGate01_1 = '$' 이름 없음 → 충돌 메시 없음 (259 에서 모델은 있으나 충돌 노드가 없는 모델은 2종뿐).

## 18. 좌표계·단위 (CONFIRMED)
- MoProp pos / Path Vertex / 모델 정점 = 월드 단위. 모델 → 월드: node translate·rotate (w x y z)·scale → MoProp pos (+heightOffset)·orient·scale (`prop_collision.Tf`).
- 맵 크기 = `chunkCountX × 8`, `chunkCountY × 8` (259: 176 × 128 = .trn ALT2 177 × 129 와 일치; 청크 8 단위 = 0x60d140 의 × 0.125). 지형 셀 = 1 단위 (0x61b4a0).
- PuChaPosNotify x, y = u16 / 100, z = (u16 − 0x8000) / 100 = 월드 단위. 몬스터 패킷 = 패킷 단위 = 월드 × 4.

## 19. 실서버 궤적 검증 (`tools/collision/track_check.py`, `analysis/collision/track-check.json`)
T1/T2 캡처 자기 캐릭터 PuChaPosNotify 연속 구간 (같은 맵, < 3 s, 0.5~12 단위) 1,252개를 CollisionWorld 와 대조, 대조군 = 같은 구간을 ±4 단위 무작위 평행 이동:

| 벽 종류 | 실제 궤적이 가로지른 구간 | 평행이동 대조군 |
|---|---|---|
| 프랍 메시 (식물 제외) | 71 | 110 |
| `$block` | 8 | 15 |
| MoPath block | 4 | 17 |
| 식물 메시 | 4 | 13 |

- 실제 궤적은 모든 종류에서 대조군보다 적게 가로지름 (0.3~0.65배) → 원본에서 막혔다는 것과 부합 (**LIKELY**, 결정적이지 않음). 0 이 아닌 이유 후보: 2D 근사 (다리 난간·문 아치·계단을 위/아래로 지남), z 대역 근사, 점프·포탈 — 개별 확인 안 함.
- 맵별 상위: 257 Bridge02/03 (다리 위), 261 B3_Wall01 41 (문 있는 벽으로 추정 — UNKNOWN), 259 EverHouseGate01 (문).

## 20. 구현 — CollisionWorld 프로토타입

| 파일 | 내용 |
|---|---|
| `tools/collision/world.py` (신규) | `Wall`, `build_walls(map)`, `CollisionWorld` (격자 색인, `move()` = 원 (반경 0.3) collide-and-slide, `crossing()`, `overlapping()`, `stuck_entities()`), `mopath_blocks()` |
| `tools/local_server/collision_move.py` (신규) | `ServerCollision`: 맵별 world 캐시, `monster_legs()` (패킷 단위 ↔ 월드, slide 경로를 연결된 구간으로), `player_step()` (검사·로그 전용) |
| `tools/collision/prop_collision.py`, `geometry.py` | '$' 규칙 정정 (17장) |
| `tools/collision/track_check.py` (신규) | 19장 검증 |
| `tools/collision/collision_probe.py` (신규) | 21장 런타임 프로브 (Frida, 읽기 전용) |
| `tools/local_server/ep_server.py` | 맵 진입 시 world 로드, 몬스터 배회/추격/복귀 경로에 충돌, 플레이어 이동 검사 로그, 옵션 |

벽 종류 (`Wall.kind`): `mesh` ('$' 메시의 거의 수직 삼각형 |nz| < 0.5, 높이 ≥ 0.3 → 2D 선분), `block` (`$block` 메시), `mopath` (MoPath block, 베지어 8분할 — 분할 수 UNKNOWN), `border` (맵 경계).
높이 판정: 벽 z 범위가 몸통 [발 + 0.35, 발 + 1.8] 과 겹칠 때만 막음 (0.35 / 1.8 = UNKNOWN 근사). 몬스터는 서버에 z 가 없어 **그 프랍의 바닥 z (MoProp pos z)** 를 발 높이로 사용. MoPath / 경계는 항상 막음.
끼임 방지: 이동 시작 원과 이미 겹친 프랍 엔티티는 그 이동에서 무시 (클라 0x725a50 대응; MoPath / 경계는 제외).
미구현 (UNKNOWN / 범위 밖): 지형 경사, 액체, 캡슐 높이·step 정확값.

### 서버 동작
| 대상 | 기본 | 동작 | 옵션 |
|---|---|---|---|
| 몬스터 배회 | 켜짐 | 측정 오프셋 목표 → collide-and-slide 경로 → 구간마다 PdIntelIdlePathMove (구간은 끝점-시작점이 연결됨). 시작부터 막힌 이동은 생략 | `--no-monster-collision` = 이전 직선 |
| 몬스터 추격 | 켜짐 | PcIntelMoveApproach 목표 = 첫 구간 끝 (1.8 s 마다 재전송 → 벽을 따라 미끄러지며 접근) | 같음 |
| 몬스터 복귀 (leash) | 켜짐 | PcIntelMoveTo 를 구간마다, 끝나면 `_ai_home`. 완전히 막히면 직선 (state 6 고착 방지) | 같음 |
| 플레이어 | log | 연속 PuChaPosNotify 를 검사, 벽 통과 시 `COLLISION PLAYER passed through …` (서버라면 멈췄을 위치 포함). **위치 보정 안 함** (보정 패킷 UNKNOWN, 원본은 클라가 막음) | `--player-collision off` |
| 실험 | 꺼짐 | `--wander-avoid-walls` (목표 재선택) 유지 — 최종 구현 아님, 같은 CollisionWorld 의 `crossing()` 사용 | |

- 측정 배회 오프셋 기준 충돌로 바뀌는 이동: 257 35 %, 258 47 %, 260 26 %, 261 24 %, 262 27 %, 263 56 %, 515 24 %, 518 39 %; 완전히 막힘 0 %.
- 스폰 포인트 끼임 (8방향 모두 막힘): 448~458 마리 위치 중 0 (515·518 은 스폰 롤에 따라 수가 달라짐). 맵 world 로드 0.35~0.5 s (맵 진입 시 1회, 캐시).

### 테스트 (selftest part17, 전체 ALL OK)
| # | 내용 | 결과 |
|---|---|---|
| A | 259 열린 땅 (110,62)→(112,62.5): 끝점 동일, hit 0 | OK |
| B | 무기상점 WeaponShop00 에 4방향 (135/180/225/270°) 접근 → WeaponShop00 에서 정지, 중심에서 3.3~5.7, 경로가 벽을 넘지 않음 | OK |
| C | T1Fence01 벽을 수직으로 가로지름 → 같은 쪽에서 정지 | OK |
| D | 합성 벽 x=0 에 대각 (1,0)→(−1,1) → (0.32, 1.00) slide; 정면 → (0.32, 0) 정지; 무기상점 서쪽 → 벽 따라 y 56.4 → 58.2 | OK |
| E | EverHouseGate01_1 (충돌 노드 없음) 관통 → hit 없음, 그 모델의 벽 0 | OK |
| F | 열린 땅 몬스터 이동 = 입력과 같은 단일 직선 (패킷 불변), `--no-monster-collision` = 직선, 상점 방향 = 연결 구간·관통 0; 플레이어 검사 (관통 True / 열린 땅·순간이동·첫 위치·off False) | OK |
| F2 | 실제 서버 AI 스레드 (`Conn._ai_wander`) 515 사례 (149,199)→(106,244): 켜짐 3구간 관통 0 / 꺼짐 직선이 Restaurant01·MoPath 관통 | OK |
| G | 258/259 world 캐시·독립, 8개 맵 몬스터 위치 448~458 끼임 0 (리스폰 위치) | OK |
| (추가) | MoPath block: 259 block01 257점, 서쪽으로 걸으면 x 29.03 에서 정지 | OK |
| H | 전체 selftest — part 1~16 출력이 수정 전과 동일 (스레드 순서·포트 차이만), part17 OK | **ALL OK** |

NPC / Portal / Reactor Appear (part 12~15) 무변경.

## 21. 남은 핵심 질문 — 한국 클라가 localhost 에서 왜 통과하나 (UNKNOWN → 런타임 시험)
한국 클라에도 위 충돌 코드가 모두 있다 (CONFIRMED 정적). 서버는 플레이어 이동을 막을 수 없으므로 (보정 패킷 없음) 클라 런타임에서 원인을 구분해야 한다. 후보:
1. 자기 캐릭터 Physics sweep 이 호출되지 않음
2. sweep 은 되지만 프랍 노드 0 (MapEntity 미등록 / 노드 리스트 비어 있음 — 예: 모델 로드 시점)
3. 끼임 방지가 엔티티 충돌을 꺼 버림 (+0x7c)
4. 데이터는 다 있는데 응답 (slide) 단계 문제

판정 시험 (관리자 터미널, 한국 클라로 맵 259 진입 후 무기상점 벽으로 걸어가기):
```
RunEverPlanetServer.bat --start-map 259
python tools/collision/collision_probe.py --attach GameClient.exe --build K --duration 120
```
(태국 T1 클라 비교: `--build T1`.) 결과 `analysis/trace/k-collision-probe-*.jsonl`:
`sweep` 0 → 1번 / `nodes_avg` 0·`gather_no_nodes` 큼 → 2번 / `gather_off`·`register_off` > 0 → 3번 / `sweep_hit` > 0 인데 통과 → 4번.
서버 로그 `COLLISION PLAYER passed through …` 는 어느 벽을 통과했는지 기록한다.

## 22. 확인 / 추정 / 미확인 요약
| 항목 | 판정 |
|---|---|
| 플레이어 충돌 = 클라 처리, 서버 보정 없음 | CONFIRMED (정적 + 캡처) |
| 충돌 대상 = 지형 + MoPath block + 맵 경계 + 액체 + '$' 프랍 메시 | CONFIRMED (정적) |
| footable / $block 비트는 수평 충돌과 무관 (바닥 질의 전용) | CONFIRMED (정적) |
| 몬스터 수평 충돌 = 클라에 없음 (바닥 높이만) | CONFIRMED (정적) |
| 끼임 방지 (자기 위치가 메시 안이면 그 엔티티 충돌 끔) | CONFIRMED (정적) |
| 캐릭터 반경 0.3 | LIKELY (Physics 생성자 인자) |
| 실서버에서 벽이 막혔음 | LIKELY (궤적 대조 0.3~0.65배) |
| MoPath id[5]=='1' 구분 의미, 베지어 분할 수, 맵 타입 3 (경계 생략) 조건 | UNKNOWN |
| 지형 경사·액체 충돌 (서버 미구현) | UNKNOWN / 범위 밖 |
| 원본 서버 몬스터 경로 규칙 | UNKNOWN (프리서버 T1/T2 는 관통) |
| 한국 클라가 localhost 에서 통과하는 원인 | UNKNOWN → 21장 프로브 |
| 서버가 자기 위치를 보정할 수 있는 패킷 | UNKNOWN (캡처 0) |

---

# 2026-10-03 (2) — sweep hit → 최종 위치 적용 경로 추적 (사용자 프로브 결과 반영)

입력: `analysis/trace/k-collision-probe-20261003-033643.jsonl` (한국 클라, 맵 259, 무기상점 벽 진입), 서버 로그 (WeaponShop00 `$block` 안까지 진입, `COLLISION PLAYER passed through …`).
서버 CollisionWorld / `--wander-avoid-walls` 는 이번에 변경하지 않음.

## 23. 정확한 call chain (CONFIRMED 정적, 태국·한국 동일)

```
CzCharacter::update            T 0x872af0  K 0x6decf0
 └ Physics::update             T 0x888d10  K 0x5c1560
    └ Physics::step            T 0x889070  K 0x5c18c0   25 ms 조각 반복, 접촉 컨텍스트 생성, 0x6ce910 프랍 노드 수집
       └ (상태 +0x34 == 0 지상) walkGround   T 0x889390  K 0x5c1be0
          ├ groundStep         T 0x889940  K 0x5c2190   sweep 3회:
          │   ① step-up   (복귀 T 0x889a79 / K 0x5c22c9)  위로 들어올림
          │   ② 수평      (복귀 T 0x889b7f / K 0x5c23cf)  이동 벡터 = 방향 × 거리
          │   ③ down      (복귀 T 0x889d0e / K 0x5c255e)  바닥 붙이기
          │   └ sweep  T 0x6cfca0 K 0x5bc0a0
          │        ├ 삼각형 sweep T 0x6d0f40 K 0x5bd340 × 리스트 4개 (종류 1~4)
          │        └ 프랍 sweep T 0x6d0460 K 0x5bc860 → 노드별 bbox (0xaed420) → BvTree (T 0xb54240 / K 0xb3b6b0)
          │                                         → 삼각형 sweep 0x6d0f40 (종류 5)
          │   위치 기록: Physics 위치 ← ③ 결과 (T 0x887ba0 / K 0x5c03f0, 0x889dd7)
          ├ 실패 (0 반환) 시 slideStep  T 0x88a010  K 0x5c2860   (벽 접선 방향 재시도)
          └ 그것도 실패 → 남은 시간 Physics+0x30 = 0 (정지)
 └ 0x8733b4: Physics 위치 (+0x10 → +4/+8/+0xc) 읽기 → CzObject 위치 설정 T 0x412870 / K 0x70fc90
   (이전 위치는 +0x2a0 에 보관) → 이 위치가 PuChaPosNotify 로 전송됨
```
- 0x6cfca0 의 caller (T): 0x889940 (3회), 0x88a010 (2회), 0x88a830 (1), 0x88ad80 (2), 0x88bd20 (2), 0x88c490 (1) — 전부 Physics 상태별 이동 함수.
- **한국·태국 40개 함수 (위 체인 + 수집·메시 생성) 를 함수 전체 명령어 단위로 비교: 차이 0** (주소 상수만 다름). → 한국판 고유 코드 차이는 원인이 아님 (CONFIRMED).

## 24. sweep 결과 구조체와 hit 소비 (CONFIRMED 정적)

이동 구조체 (sweep 2번째 인자, 0x6ce6e0 이 파생값 계산):

| 오프셋 | 내용 |
|---|---|
| +0x00 | 시작 위치 (x, y, z) |
| +0x0c | 이동 벡터 |
| +0x18 | 목표 위치 (hit 없으면 결과 = 이것) |
| +0x24 / +0x28 | 반경 (Physics+0x20 = 0.3) / 높이 (Physics+0x24 = 1.0) |
| +0x2c | 바이트 플래그 — 삼각형 sweep 0x6d0f40 로 그대로 전달, groundStep 은 항상 1 |
| +0x30~+0x3c | min/max, 타원 스케일 (+0x3c 로 삼각형 z 스케일) |
| +0x40~+0x54 | 이동 범위 박스 |
| **+0x58** | **결과 위치** (hit 시 접촉 직전 위치) |
| +0x64 | 접촉 법선 |
| +0x70 | 비율 t |
| **+0x74** | **hit 종류: 1 지형, 2 MoPath block (id[5]≠'1'), 3 MoPath block (id[5]=='1'), 4 액체, 5 프랍 메시** (0x6d0192 / 0x6d01fe / 0x6d026a / 0x6d02d6 / 0x6d0395) |
| +0x78 | 종류 5 일 때 프랍 노드 |
| 반환 AL | hit 여부 (= 위 결과가 채워졌는지) |

groundStep (0x889940) 의 소비:
1. ② 수평 sweep 후, Physics+0x18 콜백이 있으면 `콜백(hit && 종류 == 2)` 호출 (MoPath block 접촉 알림).
2. **hit 이고 t × 거리 < 0.1 (0xd992a0)** → 0 반환 = 이번 조각 이동 없음 → walkGround 가 slideStep 시도 → 실패 시 정지.
3. 그 외 (hit 이면 접촉점까지, 아니면 전체) → ③ down sweep → 경사 검사 (Physics+0x2c, 0x88c180) → 0x887ba0 로 위치 기록.
- 별도의 "충돌 사용" 플래그·레이어·마스크 검사는 이 경로에 **없음**. 프랍 쪽 필터는 MapEntity+0x7c (끼임 방지) 하나뿐이고 프로브에서 0. 플레이어 전용 채널 없음 (수평 sweep 은 PhysicsProperty+0x18 비트도 보지 않음, 16장).
- sweep 이 돌려주는 hit 와 이동 차단에 쓰이는 hit 는 **같은 구조체** (같은 +0x58/+0x70/+0x74).
→ 사용자 가설 "검출 결과가 이동 제한에 연결되지 않는다" 는 **코드상 성립하지 않음** (연결은 무조건적). 대신 아래 25장.

## 25. 프로브 재해석과 판정

- 프로브의 `sweep_hit` 은 모든 호출 지점 (①②③) 을 합친 값. 이동 중 2 s 마다 sweep 1,440~1,446 / hit **정확히 1/3** (480/1,440, 481/1,443, 482/1,446 …) 이 수십 초 동안 유지됨 → 조각마다 ③ down (바닥) 만 hit, **② 수평 sweep 은 hit 없음** 으로 보는 것이 가장 단순한 설명 (LIKELY — 종류·호출 지점은 기록하지 않았음).
- 1/3 을 넘은 구간 (1,707 중 883, 1,578 중 708) 은 MoPath 벽 삼각형 리스트 (tri[1]) 가 잡힌 구간뿐. 같은 시각 서버 로그 195~198 s 에 MoPath `block02` (무기상점 동쪽, x 128~131) 근처에서 캐릭터가 작은 왕복만 함 → **MoPath block 벽은 실제로 막았다** (LIKELY).
- 즉 "hit 했는데 통과" 가 아니라 **"프랍 메시가 수평 sweep 에서 hit 로 나오지 않음"** 이 남은 설명. 노드는 수집되므로 (nodes_avg 2~6) 단계 후보:
  (a) 무기상점 노드가 수집 박스에 들어오지 않음 (수집된 노드는 풀 등 다른 프랍),
  (b) 노드 bbox 검사 (0xaed420) 실패, (c) BvTree 삼각형 0, (d) 삼각형 sweep 미스, (e) 월드 결과와 t 비교에서 밀림.
- 판정:

| 항목 | 판정 |
|---|---|
| Physics sweep 실행, 노드 수집, 끼임 방지 꺼짐 아님 | CONFIRMED (프로브) |
| hit → 정지 / slide / 위치 기록 연결 | CONFIRMED (정적, 무조건적) |
| 최종 위치 = Physics 결과 (0x887ba0 → 0x412870) | CONFIRMED (정적) |
| 한국·태국 충돌 코드 동일 | CONFIRMED (40개 함수 전체 비교) |
| 별도 enable 플래그 / 레이어 / 플레이어 전용 필터 | 없음 (CONFIRMED 정적, 이 경로) |
| 프로브 hit = 대부분 ③ 바닥 접촉 | LIKELY (1/3 고정 비율) |
| MoPath block 벽은 막힘 | LIKELY (tri[1] 구간 + 서버 로그 진동) |
| 프랍 메시가 수평 hit 로 안 나오는 단계 (a~e) | **UNKNOWN → 상세 프로브** |
| 실서버 (T1) 클라에서 프랍이 막혔는지 | LIKELY (19장 궤적 대조) — 태국 클라 + localhost 비교는 아직 안 함 |

## 26. 다음 시험 — 상세 프로브 (`tools/collision/collision_probe_detail.py`, 읽기 전용)
관리자 터미널, 맵 259 에서 무기상점 **서쪽 벽 (x ≈ 117.7) 을 향해 동쪽으로 계속 밀기** 10~20 s:
```
python tools/collision/collision_probe_detail.py --attach GameClient.exe --build K --duration 90
```
기록: 호출 지점별 (`ground.stepup / ground.horizontal / ground.down / …`) 호출·hit·종류 분포, 프랍 sweep 호출·노드 수·hit, BvTree 호출·삼각형 수·0개 횟수, 프랍 삼각형 sweep 호출·hit, 그리고 수평 sweep 샘플 (시작·이동·반경·높이·플래그, 수집 박스, 수집된 노드의 월드 행렬 → 어느 프랍인지).
판독: `ground.horizontal` 에 종류 5 가 0 이고 — 샘플 노드 위치에 (122.4, 56.4) 근처가 없으면 (a), `bvtree.calls` 0 이면 (b), `bvtree.tris` 0 이면 (c), `tri.calls` > 0·`tri.hits` 0 이면 (d), `tri.hits` > 0 인데 종류 5 가 없으면 (e).
같은 절차를 태국 T1 클라 (`--build T1`) 로 반복하면 빌드 차이 / 데이터·환경 차이를 구분할 수 있음.

## 27. K vs T1 비교 준비 (2026-10-03) — `analysis/reports/collision-k-vs-t1.md`
- 코드 40개 함수 + 맵 259·WeaponShop00·주변 프랍 파일 (T1 아카이브를 스크래치에 풀어 SHA-256) 모두 동일 CONFIRMED → K/T1 결과 차이가 나오면 런타임 상태 원인.
- 상세 프로브 확장 (groundStep / slideStep / walkGround / MapEntity bbox·노드·off, exe 경로 검사, `--list`), `RunT1Client.bat`, `tools/collision/probe_compare.py` (단계별 표 + A~E 판정).
- K·T1 상세 프로브 모두 아직 미실행 (사용자 실행 필요, 보고서 7장).
