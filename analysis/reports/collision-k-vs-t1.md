# 플레이어 건물 충돌 — 한국 K vs 태국 T1 클라이언트 비교 (2026-10-03)

범위: 플레이어 Physics 의 프랍 (WeaponShop00) 수평 충돌만. 서버 CollisionWorld·몬스터·`--wander-avoid-walls`·게임 로직 무변경, 두 클라이언트 원본 파일 무수정.
배경: `collision-analysis.md` 16~26장. 상태 표기 CONFIRMED / LIKELY / UNKNOWN.

## 0. 현재 상태 (중요)
- **런타임 비교 수치는 아직 없음.** K 상세 프로브 (`k-collision-detail-*.jsonl`) 와 T1 상세 프로브 모두 **아직 실행되지 않았다**.
  `analysis/trace` 에 있는 K 결과는 1차 프로브 `k-collision-probe-20261003-033643.jsonl` (단계 구분 없음) 하나뿐.
- 게임 조작 (벽 밀기) 과 관리자 권한 Frida attach 는 Claude 셸 (비관리자, 입력 장치 없음) 에서 할 수 없어 사용자 실행이 필요하다 (7장 절차).
- 아래 1~3장은 실행 없이 확인한 것 (정적 + 파일 비교), 4장 결과 블록은 `tools/collision/probe_compare.py` 가 채운다.

## 1. 테스트 환경

| | K | T1 |
|---|---|---|
| exe | shim 복사본 `F:\dev\EverPlanet_KShim\GameClient.exe` (원본 K build 1842 와 같은 exe + shim nmcogame.dll; 분석 기준 덤프 `GameClient_DP.exe`) | `F:\dev\EverPlanet\EverPlanet_Free_Server\GameClient.exe` (build 1828, 비패킹) |
| 실행 | `RunKShimClient.bat` (`RunEverPlanet.bat` = 원본 nmcogame.dll 이 Nexon 인증 실패 후 종료 → localhost 로그인 불가) | `RunT1Client.bat` (신규: EP_LAUNCH 환경변수 + `-noshield 1 -login -profile:ep -loginserveraddr:127.0.0.1:3392`, RunKShimClient.bat 과 같은 RunAsInvoker (UAC 승격 없이 → 환경변수 전달), 파일 수정 없음, 다른 GameClient 실행 중이면 중단). 첫 판은 echo 안 괄호로 구문 오류 → 영문·goto 방식으로 수정 (2026-10-03) |
| 서버 | `RunEverPlanetServer.bat --start-map 259` | 같은 명령 (T1 exe 는 country 바이트를 무시 — ep_server `--country` 도움말) |
| 프로브 | `collision_probe_detail.py --attach <PID> --build K` | `… --build T1` |
| 결과 | `analysis/trace/k-collision-detail-<시각>.jsonl` | `analysis/trace/t1-collision-detail-<시각>.jsonl` (기존 파일이 있으면 덮어쓰지 않고 중단) |

프로브의 오접속 방지: attach 직후 대상 exe 경로를 확인해 `--build` 와 다르면 중단 (K = `\EverPlanet\GameClient.exe` 또는 `\EverPlanet_KShim\GameClient.exe`, T1 = `EverPlanet_Free_Server`). `--list` 로 실행 중인 GameClient 의 PID·경로·빌드 판정을 볼 수 있다.

## 2. 실행 없이 확인한 동일성 (CONFIRMED)

### 2.1 코드
충돌 체인 40개 함수를 함수 전체 명령어 단위로 비교 — 차이 0 (주소 상수만 다름). 프로브 훅 대상 시작 바이트도 양쪽 동일 확인:

| 역할 | T1 | K |
|---|---|---|
| sweep | 0x6cfca0 | 0x5bc0a0 |
| 프랍 sweep | 0x6d0460 | 0x5bc860 |
| BvTree 조회 (프랍 sweep 안 호출 복귀 0x6d0861 / 0x5bcc61) | 0xb54240 | 0xb3b6b0 |
| 삼각형 sweep (프랍 sweep 안 복귀 3곳) | 0x6d0f40 | 0x5bd340 |
| groundStep (수평 sweep 복귀 0x889b7f / 0x5c23cf) | 0x889940 | 0x5c2190 |
| slideStep | 0x88a010 | 0x5c2860 |
| walkGround | 0x889390 | 0x5c1be0 |
| MapEntity 필터 | 0x725ab0 | 0x592e10 |

### 2.2 리소스
T1 아카이브 (`EverPlanet_Free_Server/Data`, pk_1950e6d5.chi / pk_1b7f4266.chi) 를 스크래치에 풀어 K (`extracted/official`) 와 SHA-256 비교 — **모두 동일**:
`Prop/Evergreen/T1/WeaponShop00.xs`, `T1Fence01.xs`, `EverHouseBlock01.xs`, `EverHouseCorner01.xs`, `EverHouseStair01.xs`, `Map/Evergreen/T1.bml`, `T1.bml.xml`, `T1.trn`, `T1.smy`.

→ K 와 T1 의 결과가 다르다면 원인은 **코드나 맵·모델 파일이 아니라 런타임 상태** (서버가 준 상태값, 로딩 순서, 캐릭터 상태 등) 로 좁혀진다.

### 2.3 이미 아는 K 1차 프로브 (k-collision-probe-20261003-033643)
sweep 실행 · 노드 수집 (nodes_avg 2~6) · collision-off 0 · hit = 이동 중 정확히 1/3 (바닥 sweep 으로 해석, LIKELY) · MoPath 벽 구간만 1/3 초과. 단계 구분이 없어 WeaponShop00 수집 여부·hit 종류는 UNKNOWN.

## 3. 무엇을 재는가 (요청 15항목 ↔ 프로브 필드)

| # | 항목 | 프로브 필드 |
|---|---|---|
| 1·2·3 | 수평 sweep 호출 / hit / 종류 | `sweep['ground.horizontal']` calls, hit, types (+0x74: 1 지형 2·3 MoPath 4 액체 5 프랍) |
| 4·5 | 프랍 sweep 호출 / hit | `prop` calls, hits |
| 6·7 | BvTree 조회 / 삼각형 | `bvtree` calls (= bbox 통과 노드), tris, zero |
| 8·9 | 삼각형 sweep / hit | `tri` calls, hits |
| 10·11·12 | WeaponShop00 수집, world matrix, AABB | `entities` (MapEntity bbox +0x98, 노드 +0x6c, off +0x7c) 중 상점 bbox 와 맞는 것 → 그 노드 포인터가 수평 sweep 샘플 `node_ptr` 에 있는지, 샘플 `node_tf` (노드 +0x8c 12 float) |
| 13·14 | 실제 위치, hit 시 최종 Physics 위치 | `pos`, 샘플 `phys_before` / `phys_after`, `out` (+0x58), `t` (+0x70) |
| 15 | slide / stop | `step` blocked, `slide` calls/ok, `walk` stopped |
| 추가 | collision node 이름 | **수집 안 함 (UNKNOWN)**: 런타임 노드의 이름 문자열 위치 미확인. 데이터상 `Prop/Evergreen/T1/WeaponShop00` (맵 259) 의 SiMesh 7개 중 충돌 플래그 6개: `$WeaponShop00` (보이는 본체), `$Object01` 아래 이름 없는 메시, `$ch`, `$ch01`, `$block`, `$Box01` (재질 없음 = 숨은 차단). `Object01` (이름에 '$' 없음) 만 비충돌 (CONFIRMED 데이터, 0xb62be0 규칙, 양쪽 파일 동일). 즉 런타임 노드 수가 6 이면 전부 수집된 것 |

## 4. 결과 (probe_compare.py 가 채움)
<!-- RESULTS (tools/collision/probe_compare.py) -->

### 실행 파일
- K : `analysis\trace\k-collision-detail-20261003-064247.jsonl` (exe F:\dev\EverPlanet_KShim\GameClient.exe, 간격 45, 걷기 30)
- T1: `analysis\trace\t1-collision-detail-20261003-064753.jsonl` (exe F:\dev\EverPlanet\EverPlanet_Free_Server\GameClient.exe, 간격 35, 걷기 25)

### 단계별 수치 (걷기 구간 합계)
| 단계 | K | T1 |
|---|---|---|
| walking intervals (2 s) used | 30 | 25 |
| 1 horizontal sweep calls | 12937 | 7516 |
| 2 horizontal sweep hits (all types) | 1113 | 977 |
| 3 horizontal hit types | {1: 2, 2: 842, 5: 269} | {1: 11, 5: 966} |
|    down sweep calls / hits | 12002 / 12002 | 6782 / 6781 |
| 4 MapEntity gathered (filter calls) / collision-off | 292583 / 0 | 268857 / 0 |
| 5 WeaponShop00 entity seen (bbox match) | 0 (nodes -, off -) | 0 (nodes -, off -) |
| 6 WeaponShop00 nodes in horizontal-sweep samples | 0 of 108 samples | 0 of 96 samples |
| 6b gathered node world matrix (+0x8c): identity / placed | 351 / 28 | 0 / 351 |
| 7 prop sweep calls / hits | 34608 / 1621 | 27168 / 8612 |
| 8 BvTree calls (= nodes past the bbox test) / with 0 tris | 5029 / 108 | 78357 / 16396 |
| 9 BvTree triangles | 173993 | 1365513 |
| 10 triangle sweeps / hits | 5029 / 1621 | 78357 / 9021 |
| 11 horizontal result type 5 (prop) | 269 | 966 |
| 12 groundStep calls / blocked (AL 0) | 12937 / 1041 | 7516 / 1339 |
| 13 slideStep calls / ok | 2629 / 56 | 3252 / 109 |
| 14 walkGround stopped | 14163 | 8232 |
| 15 Physics positions inside the shop AABB | 3 of 30 | 2 of 25 |

### 처음 0 이 되는 단계
- K : WeaponShop00 gathered
- T1: WeaponShop00 gathered

### WeaponShop00 MapEntity
**K**
- WeaponShop00 MapEntity: 기록 없음

**T1**
- WeaponShop00 MapEntity: 기록 없음

### 수평 sweep 샘플 (입력 → 노드 → BvTree → 삼각형 → 결과 → groundStep → Physics 위치)
**K**
- start [84.171, 69.645, 1.949] move [0.02, 0, 0] r 0.30 h 1.00 flag 1 | nodes 1 (shop False) | prop 1 bvt-tris 0 tri 0/0 | hit False type 1764500 t 1.000 out [84.191, 69.645, 1.949] | groundStep True Physics [84.171, 69.645, 1.699] -> [84.191, 69.645, 1.699]
  - node world matrix (+0x8c) [1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0]
- start [84.191, 69.645, 1.949] move [0.016, 0, 0] r 0.30 h 1.00 flag 1 | nodes 1 (shop False) | prop 1 bvt-tris 0 tri 0/0 | hit False type 1764500 t 1.000 out [84.208, 69.645, 1.949] | groundStep True Physics [84.191, 69.645, 1.699] -> [84.208, 69.645, 1.699]
  - node world matrix (+0x8c) [1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0]

**T1**
- start [57.05, 30.326, -1.255] move [0, 0.016, 0] r 0.30 h 1.00 flag 1 | nodes 2 (shop False) | prop 1 bvt-tris 72 tri 2/0 | hit False type 1394163128 t 1.000 out [57.05, 30.342, -1.255] | groundStep True Physics [57.05, 30.326, -1.505] -> [57.05, 30.342, -1.504]
  - node world matrix (+0x8c) [-0.52, 0.79, -0.08, 57.87, -0.78, -0.53, -0.12, 36.75, -0.14, 0, 0.94, -2.54]
  - node world matrix (+0x8c) [-0.67, 0.67, -0.06, 56.12, -0.67, -0.67, -0.06, 34.23, -0.09, 0, 0.95, -2.99]
- start [57.05, 30.342, -1.254] move [0, 0.02, 0] r 0.30 h 1.00 flag 1 | nodes 2 (shop False) | prop 1 bvt-tris 64 tri 2/0 | hit False type 1394163128 t 1.000 out [57.05, 30.363, -1.254] | groundStep True Physics [57.05, 30.342, -1.504] -> [57.05, 30.363, -1.502]
  - node world matrix (+0x8c) [-0.52, 0.79, -0.08, 57.87, -0.78, -0.53, -0.12, 36.75, -0.14, 0, 0.94, -2.54]
  - node world matrix (+0x8c) [-0.67, 0.67, -0.06, 56.12, -0.67, -0.67, -0.06, 34.23, -0.09, 0, 0.95, -2.99]

### 판정 (수치 기준)
- C: both get horizontal prop hits -> compare what the step does with them (blocked / slide / stop)

<!-- /RESULTS -->

## 5. 판정 기준 (요청 A~E ↔ 수치)
| 판정 | 조건 (걷기 구간 합계) | 다음 조사 |
|---|---|---|
| A | 둘 다 상점 엔티티 수집, 둘 다 수평 type 5 = 0 | 충돌 메시 / 우리 해석 (CmMesh 생성 0xb66200, BvTree 0xb54240) |
| B / D | T1 type 5 > 0, K = 0 → K 에서 처음 0 이 되는 단계 | 그 단계 함수 (아래 6장) 의 K 런타임 입력 |
| C | 둘 다 type 5 > 0 | groundStep blocked / slide / stop 수치 비교 |
| E | 둘 다 hit, K 만 상점 AABB 안 위치 | 결과 구조체 (+0x58, +0x70) 와 0x887ba0 → 0x412870 위치 기록 |

## 6. 단계 ↔ 함수 (다음 조사 대상)
수집 0x6ce910 → 0x61c450 → 0x725ab0 (K 0x5bad10 / 0x5ad290 / 0x592e10) → bbox 0xaed420 (K 0xaf1920) → BvTree 0xb54240 (K 0xb3b6b0) → 삼각형 0x6d0f40 (K 0x5bd340) → 결과 선택 0x6cfca0 (0x6d0356 이후) → groundStep 0x889940 → slideStep 0x88a010 → 정지 (walkGround +0x30 = 0) → Physics 위치 0x887ba0 (K 0x5c03f0) → 캐릭터 위치 0x412870 (K 0x70fc90).

## 7. 실행 절차 (사용자, 관리자 터미널)
같은 조건: 맵 259, 무기상점 **서쪽 벽 (x ≈ 117.7)** 에 서쪽에서 **동쪽으로 정면 진입, 벽을 계속 밀기**, 프로브 90 s. 한 번에 클라 하나만.

**K**
1. `RunEverPlanetServer.bat --start-map 259`
2. `RunKShimClient.bat` → 캐릭터 선택 → 맵 259 진입
3. `python tools\collision\collision_probe_detail.py --list` → K PID 확인
4. `python tools\collision\collision_probe_detail.py --attach <PID> --build K --duration 90` 실행 후 바로 상점 서쪽 (x ≈ 112, y ≈ 56) 에서 동쪽으로 걸어 벽에 붙어 계속 밀기
5. 클라 종료, 서버 종료 (Ctrl+C)

**T1**
1. `RunEverPlanetServer.bat --start-map 259` (새로 시작)
2. `RunT1Client.bat` → 맵 259 진입
3. `--list` 로 T1 PID 확인 → `python tools\collision\collision_probe_detail.py --attach <PID> --build T1 --duration 90` + 같은 동작
4. 종료

**비교**
`python tools\collision\probe_compare.py --k "analysis\trace\k-collision-detail-*.jsonl" --t1 "analysis\trace\t1-collision-detail-*.jsonl"` → 4장 갱신.
같은 시각의 서버 로그 (`COLLISION PLAYER passed through`, `COLLISION INSIDE $block`) 도 함께 보관.

## 8. 판정 (현재)
| 항목 | 판정 |
|---|---|
| K·T1 충돌 코드 동일 (40개 함수) | CONFIRMED |
| 맵 259·WeaponShop00·주변 프랍 파일 동일 | CONFIRMED |
| 차이가 있다면 런타임 상태 원인 | CONFIRMED (위 두 항목의 귀결) |
| T1 에서 상점 벽이 막히는지 | UNKNOWN (실행 전) |
| K/T1 에서 처음 갈라지는 단계 | UNKNOWN (실행 전) |
| 런타임 노드 이름 | UNKNOWN (프로브 미수집) |

## 9. 실측 결과 분석 (2026-10-03, k-collision-detail-20261003-064247 / t1-collision-detail-20261003-064753)
사용자 관찰: **K 는 무기상점 벽을 통과, T1 은 막힘** (같은 서버·맵·위치·동작).

위 4장의 자동 판정 "C" 는 전체 합계라 오해의 소지가 있음 — 구간별로 보면:

| 단계 | K (무기상점 접근 구간 2~11, 20~24) | T1 (전 구간) |
|---|---|---|
| 수평 sweep | 호출 정상 (구간당 ~480) | 정상 |
| MapEntity 수집 / collision-off | 수집됨 / off 0 | 수집됨 / off 0 |
| 프랍 sweep 호출 | 구간당 ~1,440 | 구간당 ~1,500 |
| **수집된 노드의 월드 행렬 (PhysicsProperty+0x8c)** | **단위행렬 (위치 0,0,0) 351 / 실제 위치 28** | **단위행렬 0 / 실제 위치 351** |
| bbox → BvTree 호출 | **0** | 구간당 수천 |
| BvTree 삼각형 | 0 | 구간당 수만 |
| 삼각형 sweep hit → 수평 결과 type 5 | 0 → 없음 | 있음 (구간당 수십~백) |
| groundStep 막힘 → slide/정지 | 없음 (type 2 MoPath 벽에서만 막힘) | 있음 |
| 결과 | 상점 안으로 진입 | 막힘 |

- K 에서 노드 행렬이 실제 위치였던 구간 (26·27·33, x ≈ 75 / 101~106) 에서는 BvTree 호출·type 5 hit 가 생겼고 그때는 K 도 막힘 → **충돌 경로 자체는 K 에서도 정상, 노드 행렬이 원점이라 bbox 검사에서 빠지는 것이 원인** (CONFIRMED 실측).
- **처음 갈라지는 단계 = "수집된 충돌 노드 (PhysicsProperty) 의 월드 행렬이 갱신되지 않음 (단위행렬)"** → 노드 bbox 가 원점 → 0xaed420 bbox 검사 실패 → BvTree 미호출 (CONFIRMED 실측).

## 10. 행렬이 갱신되는 경로 (CONFIRMED 정적, 태국·한국 동일)
| 함수 | T1 | K | 역할 |
|---|---|---|---|
| PhysicsProperty 생성자 | 0xb509f0 | 0xb3b060 | 행렬 4개 (+0x24 현재, +0x54, +0x8c, +0xbc) = 단위행렬 (0xe7f254) |
| Animatable::rewind | 0xb50bb0 | 0xb3b210 | 소유 SiNode 월드 행렬 (+0x94, 지연 계산 0xb3fde0, dirty +0xc4) → +0x24 / +0x54 |
| Animatable::animate(time) | 0xb50c70 | 0xb3b2d0 | 같은 복사 (+0x54 ← +0x24, +0x24 ← SiNode 월드) |
| 접촉 컨텍스트 소멸 | 0x6ce850 | 0x5bac50 | 수집된 PhysicsProperty 마다 +0x24 → **+0x8c** (프랍 sweep 0x6d04bd 가 dirty 검사 없이 읽는 값) |
| SiNode / RenderItem::animate | 0xb40600 [9], 0xb40730 [10] | 0xb31fe0, 0xb32110 | 노드 +0xd8 (Animatable property 있음, 0xb405b0) 이면 property 마다 dynamic_cast<Animatable> → animate |
- PhysicsProperty 는 `Property → Animatable` (RTTI, +0xc 하위 객체). 즉 **프랍 충돌 메시는 그 프랍 노드가 "animate" 될 때만 월드 위치로 옮겨진다**. 프랍 모델 헤더에 `aniLength="3.333333" aniLoop="1"` 이 있는 것과 일치.
- 8개 함수 모두 K/T1 명령어 동일. 리소스도 동일 (2장). → K 에서 프랍 노드 animate 가 돌지 않는 (또는 rewind 가 안 불리는) **런타임 조건**이 원인 (LIKELY). 그래픽 옵션 저장소 (`HKCU\Software\MvPro\GameClient`) 는 비어 있음, AppData `t01fa.dat` 는 튜토리얼 플래그 (4개 차이, 그래픽 무관).

## 11. 다음 시험 — 애니메이션 단계 프로브 (`tools/collision/collision_probe_anim.py`)
```
python tools\collision\collision_probe_anim.py --attach <PID> --build K  --duration 60
python tools\collision\collision_probe_anim.py --attach <PID> --build T1 --duration 60
```
(무기상점 근처에서 서 있거나 걸어다니기.) 구간마다: PhysicsProperty rewind / animate 호출 수, +0x24 가 실제 위치인 PhysicsProperty 수 vs 단위행렬 수, SiNode animate [9]/[10] 호출 수와 +0xd8 플래그, 기록된 위치 샘플.
판독: K animate 0·T1 > 0 → K 에서 프랍 노드 animate 호출 자체가 없음 (다음: RenderItem::animate 를 부르는 쪽) / node animate 는 있는데 flag 0 → +0xd8 미설정 / 둘 다 있는데 K 위치 0 → SiNode 월드 행렬 (+0x94) 자체가 원점.

## 12. 판정 (갱신)
| 항목 | 판정 |
|---|---|
| K·T1 충돌 코드·리소스 동일 | CONFIRMED |
| K 수평 sweep·수집·프랍 sweep 실행 | CONFIRMED (실측) |
| **K 에서 수집된 충돌 노드의 월드 행렬이 단위행렬 (93%) → bbox 검사 실패 → BvTree 0 → hit 없음 → 통과** | **CONFIRMED (실측)** |
| 행렬이 실제 위치인 노드에서는 K 도 hit·차단 | CONFIRMED (실측, 구간 26·27·33) |
| 행렬 갱신 = 프랍 노드 animate → Animatable(PhysicsProperty) | CONFIRMED (정적) |
| K 에서 animate 되는 PhysicsProperty 가 ~20개뿐 (T1 ~440) — 맵 프랍 노드가 animate 순회에 안 들어감 | CONFIRMED (실측, 13장) |
| 그 이유 = 엔티티 animate 루프 (T1 0x610060 / K 0x5a0ea0, 명령어 동일) 의 시간 조건 `now - model+0x50 < 0` 에서 맵 프랍 model 이 매 tick 제외됨 | CONFIRMED (실측, 14장) |
| 서버가 Appear 로 내려준 NPC (우체통·길드 검색대·초보자 길드 접수대 등) 는 정상 시각 → animate → 충돌 | CONFIRMED (실측, 14장) |
| 맵 프랍 Relement +0x48/+0x50 의 미래 시각 출처 = world+0x502c4 = PdChaMoveZone field2 + 시계 오프셋 (PrSyncTick 해석) | **CONFIRMED (15장)** |
| 런타임 노드 이름 | UNKNOWN (미수집) |

## 13. 애니메이션 프로브 실측 (2026-10-03, k-collision-anim-20261003-131906 / t1-collision-anim-20261003-132017)
같은 localhost 서버 (`--start-map 259`), 둘 다 비관리자 셸에서 attach 성공 (frida 는 Python 3.13 에만 설치됨). 2초 구간 20개 평균:

| 항목 (2초당) | K (KShim) | T1 |
|---|---|---|
| PhysicsProperty animate | 7,212 | 192,730 (×27) |
| PhysicsProperty rewind | 0 | 0 |
| RenderItem::animate [10] 호출 | 49,940 | 484,235 (×10) |
| 그중 +0xd8 플래그 있음 | 7,212 | 192,730 |
| SiNode::animate [9] | 0~4 | 0~4 |
| +0x24 가 실제 위치인 서로 다른 PhysicsProperty | 평균 19 / 최대 21 | 평균 440 / 최대 484 |
| animate 후에도 단위행렬 | 0 | 0 |
| 무기상점 부근 (x 115~130, y 50~62) 위치 샘플 | 0 | 51 |

- 해석: 경우 A/B/C 중 **A 의 변형**이다. K 에서도 animate tick 자체는 돌고, 불린 property 는 모두 제대로 월드 위치를 받는다 (identity 0). 그러나 **animate 되는 property 가 ~20개뿐**이고 (상세 프로브의 "실제 위치 28/379" 와 일치), T1 은 ~440개다. 플래그 비율 차이(K 14% / T1 40%)와 [10] 호출 수 차이(×10)를 보면, 맵 프랍 노드가 **K 의 animate 순회에 아예 들어가지 않는다** (LIKELY). 플래그는 순회에 들어간 노드에서는 정상.
- 주의: 시작 위치가 달랐다 (K 저장 위치 (53,14)에서 마을 쪽 (118,70)까지 걸어감, T1 은 (121,41)). 다만 K 는 마을 중앙을 지나는 동안에도 placed 최대 21 이라 위치 차이로는 설명되지 않음.
- 다음 시험: RenderItem::animate [10] 의 **호출자(리턴 주소) 분포**와 호출 깊이를 K/T1 에서 비교 → T1 에만 있는 호출 경로 (맵 프랍 루트 노드를 순회하는 쪽) 를 찾고, 그 경로의 진입 조건을 정적으로 대조.

## 14. 원인 위치 — 엔티티 animate 루프의 시간 조건 (2026-10-03)
프로브: `collision_probe_caller.py` (RenderItem::animate caller 분포), `collision_probe_walk.py` (루프 항목별 판정), `collision_probe_clock.py` (프레임 시계 / play 시각), `collision_probe_model.py` (항목별 시각·위치). 모두 읽기 전용, 비관리자 attach.

### 14.1 caller → 상위 루프
| | T1 | K |
|---|---|---|
| RenderItem::animate 주 caller (자식 순회) | 0xb34c5b (노드 633) / 0xb4375c (노드 422, 플래그 87%) | 0xb3e56b / 0xb4cc1c (정상 구간 노드 49~55 / 20~23) |
| 그 위 (루트 노드 animate 호출) | **0x610060 +0x376** (0x6103d4 `call [vtbl+0x28]`) | **0x5a0ea0 +0x376** (0x5a1214) |
| 그 위 | 0x80d220 … | 0x7c1e00 / 0x785b2c … |
K 는 맵 진입 직후 몇 초만 T1 규모 (노드 1069/431) 였다가 줄어듦 (`k-collision-caller-20261003-132732`).

### 14.2 루프 (T1 0x610384~0x6103d6 = K 0x5a11c4~0x5a1216, 명령어 동일)
리스트 `[world+?] .. [world+0x50594]` 의 항목 e 마다:
1. `e+0x34 != 0` → 제외
2. `model = e+0x2c`, `model+0x54 == 0` → 제외
3. `d = now - model+0x50`, **d < 0 → 제외** (`js`)
4. `model+0x50 = now`, `model+0x4c = 1`, `model+0x58 += d*k`, `model+0x8` (루트 노드)->vtable[10] animate → PhysicsProperty animate → 충돌 메시 월드 위치
`now` = 인자 (timeGetTime 기반 프레임 시계, 전역 K 0xe66084 / import 0xe8751c = timeGetTime).

### 14.3 실측 (map 259, `k-collision-walk-20261003-132932`, `t1-collision-walk-20261003-133043`, `k-collision-model-20261003-133711`)
| | T1 | K |
|---|---|---|
| 항목 판정 (5초) | pass 317, 제외 0 | **시간 조건 제외 ~300**, pass ~25 |
| WeaponShop00 (122.36, 56.4) model | +0x48 605,925,742 / +0x50 = now / +0x58 누적 있음 | **+0x48 = +0x50 = 2,037,086,263**, now 605,890,303, +0x58 = 0 (한 번도 animate 안 됨) |
| 상점 주변 프랍 +0x48 분포 | 로드 시각 − 0~76 s (랜덤 위상) | 2,037,64x,xxx ~ 2,037,69x,xxx (57 s 폭) = **timeGetTime + 약 1.4312e9** |
- 값은 실행마다 실제 경과 시간만큼 커짐 → 쓰레기값이 아니라 **다른 시계 기준**. timeGetTime / GetTickCount(64) / QPC(ms, µs, /1000) / FILETIME ms / unix ms 하위 32bit 어느 것과도 일치하지 않음.
- 전역 프레임 시계 [0xe66084] 는 점프 없음. model play (K 0xb3ada0, time → +0x48/+0x50) 와 복제 복사 (K 0xb3afda) 로는 이 값이 들어오지 않음 (`k-collision-clock-20261003-133431`) → 맵 프랍 로드 경로의 다른 쓰기 (UNKNOWN).

### 14.4 K 에서 충돌이 되는 것 = 시간 조건을 통과하는 항목
통과 항목 (+0x48 = Appear 수신 시각 606,374,274 와 같은 값) 의 위치를 서버 월드 상태와 대조:

| 위치 | 대응 (거리) |
|---|---|
| (106.75, 56.25) | NPC 4010043 **우체통** (0.06) |
| (96, 57.25) | NPC 4081104 **길드 검색대** (0.10) |
| (79.25, 59.25) | NPC 4000021 **초보자 길드 접수대** (0.11) |
| (118.25, 51.75) | NPC 4010018 스미스 (0.03) |
| (99.5, 56.75) / (97.25, 67.5) / (106, 68.25) / (119, 66.25) / (72.5, 73.75) / (104.25, 56.25) / (75.5, 54.75) | NPC 프란시스코 / 블레니 / 보로 / 프리베트 / 제프 / 그레이시아스 / 내가젖소 |
| (139.03, 44.38) | 포탈 1 (0.00) |
- 즉 **서버가 PdNpcAppear / PdPortalAppear / PdReactorAppear 로 만든 엔티티는 Appear 처리 시 클라 자신의 시계로 시각이 찍혀 animate 되고 충돌 메시가 제자리로 옮겨짐** → 충돌. 맵 파일에서 클라가 스스로 로드한 정적 프랍 (상점·집·울타리 등) 은 잘못된 시각 → 영원히 제외 → 충돌 메시가 원점 → 통과.
- 점프 버섯 / 천 점프대: 맵 259 에는 없음 (리액터 1개뿐). 같은 원리라면 리액터·NPC 형태로 Appear 되는 오브젝트이기 때문 (LIKELY, 해당 맵에서 미측정).
- 맵 남서쪽 (x 33~72, y 58~96) 의 맵 파일 프랍 ~190개는 정상 시각 (로드 시각 − 랜덤 위상) 으로 통과함 → 같은 맵 파일 프랍이라도 로드 시점/경로에 따라 갈림 (UNKNOWN).

### 14.5 다음
맵 파일 프랍 model 의 +0x48 을 쓰는 코드 1곳 찾기 (정상 통과 그룹과 실패 그룹의 생성 경로 비교) → 그 기준 시계가 K 에서 어디서 오는지. 서버 수정 불필요 (서버 값이 원인이라는 증거 없음; T1 은 같은 서버에서 정상).

## 15. 근본 원인 — 맵 시각 (world+0x502c4) 과 시계 동기화 (2026-10-03)

### 15.1 Confirmed Facts
- 루프 항목 = `MapEntity` (RTTI, K vtable 0xd26ce0 / T1 0xd5f9c8, 생성자 K 0x591510 / T1 0x7241b0), `MapEntity+0x2c` = `the::Relement` (K 0xd739b8 / T1 0xd8ef84) = 애니메이션 인스턴스.
- `Relement`: +0x8 루트 SiNode, +0x44 재생중, **+0x48 시작 시각**, +0x4c, **+0x50 마지막 animate 시각**, +0x54 활성, +0x58 누적 시간 (double).
- 맵 로드 시 정적 프랍 Relement 시각 (K **0x599e92**, T1 0x609xxx 대응 = 0x60905d 읽기):
  `start = [world+0x502c4] - (CRC32 테이블(0xcfe958) 해시(오브젝트 카운터) & 0xffff)` (0~65.5 s 랜덤 위상) → `+0x48 = +0x50 = start`
- `world+0x502c4` 쓰기 3곳: 월드 생성자 K 0x595b9e / T1 0x604c0e (= timeGetTime), **존 진입 K 0x790a3f / T1 0x818f8f**.
- 존 진입 (K 0x790940, 호출 0x790474 ← 0x7903d0 ← 0x7a09b3 메시지 핸들러):
  `world+0x502c4 = [ebp+0x1c] + [[0xe89a28]+0xf8]`, `world+0x502c8 = [ebp+0x1c]`; `[ebp+0xc]` = 프레임 시계 [0xe66084].
- **T1 은 이 자리를 패치함**: 0x818f84 `jmp 0xd0ed40` (.text 끝 빈 공간) → 같은 합을 계산한 뒤 `if (frameClock - sum < 0) sum = frameClock` (미래 시각 clamp) → 0x818f89 복귀. K 원본에는 이 clamp 가 없음.
- 실측 (`analysis/trace/k-worldtime-*.jsonl`, K, map 259): `[ebp+0x1c]` = **1,734,071,109** (= 이 서버가 보낸 PdChaMoveZone field2, T1 캡처값), `[[0xe89a28]+0xf8]` = 306,846,344, 합 **2,040,917,453**, 프레임 시계 609,586,568 → 1.4313e9 ms 미래.
- `[g+0xf8]` = 시계 오프셋 (T1 doSyncTick 0x657d40 → 샘플 0x6581a0): `rtt/2 = (now - PrSyncTick.+0xc)/2`, `off = now - PrSyncTick.+0x10 - rtt/2`, 최소 RTT 샘플의 off → +0xf8 (0x658458). PrSyncTick u64 = **[u32 하위 = PqSyncTick 의 클라 tick echo][u32 상위 = 서버 tick (ms)]** (캡처 T1-20260928-204328: Pq `aaa0ec0b` → Pr `aaa0ec0b e45c0162`).
- 따라서 원래 의미: `world 시각 = field2 + (로컬 - 서버tick)` = **"존이 생성된 서버 시각"을 로컬 시계로 환산한 값** (항상 과거).
- 실제 서버 캡처: field2 − 서버 tick = T1 −0.8 ~ −15.7 h (6세션 모두 음수), T2 field2 = 0 (모두 과거) → 실서버에서는 맵 프랍이 정상 animate.
- 이 localhost 서버: PrSyncTick = `u64(unix ms)` (하위 dword 가 echo 로, 상위 dword 417 이 서버 tick 으로 해석됨 → off ≈ now − (now − unix하위)/2 ≈ 3.07e8), field2 = T1 캡처의 1.73e9 (서버 tick 417 과 무관) → world 시각 = 1.73e9 + 3.07e8 = 미래.

### 15.2 Animation Pipeline (주소 K / T1)
MapEntity 생성 0x591510 / 0x7241b0 → Relement 시작 시각 0x599e92 (`world+0x502c4 − 위상`) → 매 프레임 엔티티 루프 0x5a0ea0 / 0x610060 (`now − Relement+0x50 < 0` 이면 건너뜀) → 루트 SiNode vtable[10] (RenderItem::animate 0xb32110 / 0xb40730) → 자식 순회 0xb3e550 / 0xb34c40, 0xb4cc00 / 0xb43740 → `+0xd8` 플래그 노드의 Animatable = PhysicsProperty::animate 0xb3b2d0 / 0xb50c70 (SiNode 월드행렬 +0x94 → PP+0x24) → 접촉 컨텍스트 소멸 0x5bac50 / 0x6ce850 (PP+0x24 → +0x8c) → prop sweep (PP+0x8c 로 bbox / BvTree).

### 15.3 model+0x50 Write Path
- 맵 프랍: K 0x599e99 `mov [esi+0x50], edi` (edi = [world+0x502c4] − 위상, 0x599e7d) ← world+0x502c4 ← 0x790a3f ← PdChaMoveZone field2 + [g+0xf8].
- 이후 매 프레임: 루프 0x5a11eb `mov [eax+0x50], ecx` (통과한 항목만).
- 서버 Appear 엔티티: Relement::play K 0xb3ada0 (time = 프레임 시계 [0xe66084], 실측 bad 0건) → 항상 현재.

### 15.4 K vs T1 Timestamp Difference
| | K | T1 |
|---|---|---|
| 계산 코드 | 원본 `field2 + off` | 같은 계산 + **clamp 패치 (0xd0ed40)** |
| 이 서버에서 world 시각 | 2.04e9 (미래) | clamp → 프레임 시계 |
| 결과 | 맵 프랍 영구 skip | 정상 |
함수 본문·리소스 차이가 아니라 **프리서버용 클라 패치 1곳 + 서버가 보내는 시계값**의 차이.

### 15.5 Normal vs Broken Static Object (K)
- broken: 0x599e92 경로 (world 시각 기반) — 상점·집 등 ~300개.
- normal: 남서쪽 ~190개, +0x48 ≈ 프레임 시계 − 위상. 다른 쓰기 경로 0x59a623 (`[ebp+0xc]` 시각) 로 만들어지는 것으로 보임 — LIKELY (어느 오브젝트 종류가 어느 경로인지 미분류).

### 15.6 Campfire
개별 식별 안 함 (UNKNOWN). 모닥불이 맵 파일 Relement 애니메이션/이펙트라면 위 skip 으로 animate 가 한 번도 호출되지 않아 꺼진 것으로 설명됨 (LIKELY). 서버 시계 수정 후 켜지는지가 직접 확인 방법.

### 15.7 Server Appear Objects
NPC·포탈·리액터는 Appear 처리에서 Relement::play(프레임 시계) → +0x50 = 현재 → 통과 (실측 +0x48 = Appear 수신 시각, 14.4). 리액터 Appear 의 clock (+56) 은 이 서버가 `unix ms >> 32` (=417) 로 보내는데 클라가 보는 서버 tick 도 417 이라 우연히 일관됨.

### 15.8 Root Cause (CONFIRMED)
**localhost 서버의 시계 프로토콜 값이 원본 의미와 다름**: (1) PrSyncTick 이 `[echo][서버 tick]` 이 아니라 unix ms u64, (2) PdChaMoveZone field2 가 이 서버의 tick 과 무관한 T1 캡처값. → 한국 원본 클라의 존 시각이 미래 → 정적 맵 프랍 Relement 가 영구히 animate 안 됨 → PhysicsProperty 월드행렬 단위행렬 → 충돌 통과. T1 클라는 프리서버 측 clamp 패치 덕분에 같은 서버에서 정상.

### 15.9 Collision Relationship (CONFIRMED)
animate 루프 skip → RenderItem::animate 미호출 → PhysicsProperty::animate 미호출 → PP+0x24/+0x8c 단위행렬 → prop sweep bbox 실패 → hit 없음 (9·13·14장 실측 + 15.2 정적 경로). animate 되는 항목 (NPC 등) 은 K 에서도 충돌.

### 15.10 Restoration Point
클라 수정 불필요. 서버 2곳 (원본 의미 복원):
1. PrSyncTick: `u32 하위 = 받은 PqSyncTick 의 클라 tick 그대로 echo`, `u32 상위 = 서버 tick (ms, 서버 기동 후 경과 등 단조 증가)`.
2. PdChaMoveZone field2 = 그 존 (맵 인스턴스) 이 생성된 서버 tick (≤ 현재 서버 tick; T2 처럼 0 도 원본 서버 관측값).
3. 같은 서버 tick 을 PdReactorAppear clock (+56) 등 서버 시각 필드에 일관되게 사용 (현재 `unix ms >> 32`).
(T1 식 clamp 패치를 K 클라에 넣는 것은 workaround — 원본 서버라면 필요 없음.)

### 15.11 Remaining Unknowns
- K 쪽 doSyncTick / 오프셋 계산 함수 주소 (값은 T1 공식과 실측 일치).
- 정상 그룹 (0x59a623 경로) 의 오브젝트 종류 분류, 모닥불 개별 확인.
- 서버 수정 후 실제 클라 확인 (미실행).

## 16. 서버 시계 수정과 한국 클라 검증 (2026-10-03)

### 16.1 수정한 코드 (localhost 서버만; 클라 무수정)
| 항목 | 파일 / 함수 | 변경 |
|---|---|---|
| 서버 tick | `tools/local_server/wire.py` `server_tick_ms()` (신규) | 서버 프로세스 기동 후 경과 ms (monotonic, u32). 기존 서버에는 단조 서버 tick 이 없었음 (PrSyncTick·리액터 clock 모두 unix ms 파생) → 프로토콜의 유일한 서버 시계로 추가 |
| PrSyncTick | `messages.py` `pr_sync_tick(client_tick, server_tick)`, `pq_sync_client_tick(body)`; 호출부 `ep_server.py` dispatch, `world_server.py`, `login_server.py` | u64(unix ms) → `[u32 PqSyncTick 클라 tick echo][u32 server_tick_ms]` |
| PdChaMoveZone field2 | `world_state.py` `World.zone_tick(map)` (존 최초 생성 시 서버 tick, 서버 실행 중 고정), `set_move_zone_field2`; `profile_t1.py` `build_move_zone` (캡처 field2 표 `mz_field2` 제거); `ep_server.py` `_zone_field2` (진입·포탈 이동 등 보내는 모든 PdChaMoveZone, 캡처 바이트 포함) | T1 캡처 고정값 → 그 존의 생성 서버 tick |
| 리액터 clock | `world_state.py` `server_clock_hi()` | unix ms >> 32 → server_tick_ms (PrSyncTick 상위 dword 와 같은 값; T1 캡처 관계 유지) |
| selftest | `ep_selftest.py` part 2 / 13 / 14 | field2 = 존 tick ≤ 서버 tick, 반응기 clock = PrSyncTick 상위, 신규 clock 검사 (echo, 단조, field2 ≤ tick, 클라 공식 world 시각 ≤ 프레임 시계) → **ALL OK** |

### 16.2 시간 검증 (K 0x790a3f 실측, `k-worldtime-20261003-143057` / `k-worldtime-fixed-*`)
| | 수정 전 | 수정 후 |
|---|---|---|
| PrSyncTick 하위 / 상위 | unix ms 하위 (~4.1e6) / 417 | 클라 tick echo / 서버 tick (~3.6e4) |
| field2 | 1,734,071,109 (T1 캡처) | 36,653 (존 259 생성 tick) |
| [g+0xf8] 오프셋 | 306,846,344 | 617,314,630 |
| world 시각 (world+0x502c4) | 2,040,917,453 | 617,351,283 |
| 프레임 시계 / timeGetTime | 609,586,568 | 617,350,997 / 617,351,283 |
| world − 현재 | **+1.43e9 ms (16.6일 미래)** | ≈ 0 (= timeGetTime; 프레임 시계보다 286 ms = 로딩 프레임 지연) |

### 16.3 런타임 결과 (K = GameClient.exe SHA256 82bbcf10…, KShim 폴더 — exe·Data 동일, nmcogame shim 만 다름)
| 확인 | 수정 전 | 수정 후 |
|---|---|---|
| 엔티티 루프 (map 259) 시간 조건 제외 / 통과 | ~300 / ~25 | **0 / 302~326** (T1: 0 / 317) |
| WeaponShop00 Relement now − +0x50 | −1,431,195,960 | **+3 ms** |
| PhysicsProperty 실제 위치 / 단위행렬 (anim probe) | ~20 / – | **372~376 / 0** (T1 ~440) |
| 충돌 노드 +0x8c identity / placed (detail probe) | 351 / 28 | **0 / 68** |
| prop sweep hit 비율 / BvTree 통과 (2초당) | 4.7% / 168 | **23% / 725** (T1 32% / 3,134) |
| 처음 0 이 되는 단계 | 노드 bbox | **없음** |
| 포탈 이동 후 (260, 261, 262) | – | map 262: 0 / 181 (전부 통과) |

### 16.4 판정
- zone time → static prop animation (루프 통과) → PhysicsProperty transform → prop sweep/BvTree/triangle: **수치로 복구 확인 (CONFIRMED)**.
- 육안 항목 (구조물 애니메이션, 모닥불, 무기상점 벽에 실제로 막히는지, 259 재진입): 사용자 직접 확인 대기. 서버 로그 경로 (1초 샘플) 는 계단 (EverHouseStair01) 으로 올라 상점 동쪽 모서리를 도는 형태로 관통 판정 불가.
- 서버 2D 충돌 모듈은 Python 3.14 에 numpy 가 없어 꺼진 상태로 실행됨 (몬스터 이동용, 플레이어 클라 충돌과 무관).

### 16.5 사용자 육안 확인 (2026-10-03, 수정 후 K 클라)
- 모든 벽·다리 구조물 충돌 판정됨 → **PASS**
- 모닥불·샘물 이펙트 켜짐, 구조물 이펙트 모두 표시 → **PASS** (모닥불이 꺼져 있던 원인도 같은 서버 시계 문제 = 정적 맵 오브젝트 Relement 가 animate 루프에서 영구 제외되던 것; 별도 원인 없음)
- 결론: localhost 서버의 시계 프로토콜 값 (PrSyncTick, PdChaMoveZone field2) 복원만으로 한국 원본 클라의 정적 맵 오브젝트 애니메이션·이펙트·충돌이 모두 원래대로 동작. **CONFIRMED (런타임 + 육안)**.
