# 열기구 (뮤렌 습지대 · 미미) — 경로 이동 연출

관측: T1 2026-10-04 t 7069 ~ 7104 s (`analysis/net/T1-20261004-013539`), 퀘스트 71 '고대의 유물' (미션 '낡은 열기구로 습지대 돌아보기').

| 순서 | 패킷 | 내용 |
|---|---|---|
| 1 | C2S PuNpcInteractHello [미미 0x70105001] → PdNpcInteractResponse (대사) | |
| 2 | C2S **PuNpcInteractSelect [0x70105001][u32 0]** (첫 선택지) | 열기구 타기 |
| 3 | S2C PdNpcInteractResponse 52 B (… `01 'First'` 문자열) | 선택 결과 |
| 4 | S2C **PdQuestUpdateMission (71, 0, 1, 0 → 1)** | **탑승 순간 미션 완료** (도착 전) |
| 5 | S2C **PdChaMoveScene** `[u32 2303][u8 0][u32 43][UTF-16 'Prop/Common/Transport/Evergreen_B3_Baloon01'][u32 5]['trans'][f32 1.0]` | 경로 이동 시작 — 경로 = 모델 파일의 애니메이션 트랙 'trans' |
| 6 | C2S **PuChaMoveSceneProgress** `[f32 x][f32 y][f32 z][f32 진행률 0→1]` 1 s 마다 33 회 | 클라가 경로를 따라가며 보고 (x 59.8 → 141 → 53, z 최대 ~9) |
| 7 | C2S 마지막 진행률 **1.0** → S2C **PdChaMoveSceneEnd [u32 2303][f32 53.44, 54.94, 3.16]** | 도착 (같은 맵 261, 맵 이동 없음) |
- 소요 **약 33 s**, 요금 없음 (마블 변화 패킷 없음)
- 탑승 중에도 다른 유저 채집 패킷 등 정상 수신

## Localhost
❌ 미구현. 구현 재료: NPC 선택 → PdChaMoveScene (경로 파일 이름) → 클라 Progress 수신 → 진행률 1.0 에 PdChaMoveSceneEnd. 경로 파일 이름은 NPC 데이터에서 찾을 것 (미확인).

---

# 마을 간 열기구 (유료) — 같은 행성의 마을 ↔ 마을

관측: T1 2026-10-04 t 8113 ~ 8176 s · 에버그린 항구 (263) ↔ 붙박이 야영지 (259) · 요금 **82 마블** (사용자 UI = 패킷 ✔)

| 순서 | 패킷 | 내용 |
|---|---|---|
| 1 | C2S PuNpcInteractHello [열기구 NPC 0x7010700A (항구)] → C2S **PuNpcInteractService [npc][서비스 9]** → S2C **PdInvokeGameService [9][npc]** | 서비스 9 = 열기구 노선 창 |
| 2 | C2S **PqChaTransport [u32 출발 3][u32 도착 2]** | 마을 번호: **2 = 붙박이 야영지, 3 = 에버그린 항구** (행성 내 정거장 번호 SUSPECTED) |
| 3 | S2C **PrChaTransport [u32 0 성공]…** + **PdChangeLevel 인벤토리 [1 개][kind 1 마블][vint −82]** + **PdChaMoveScene 짧은 형식 `[u32 2303][u8 3][u8 2][u8 2]`** (경로 파일 없이 출발·도착 번호) | 요금 차감 = 마블 −82 |
| 4 | C2S PuChaMoveSceneProgress 1 s 마다 (출발 맵 위 비행, 높이 ~12) | |
| 5 | **~9.5 s 뒤** S2C PdChaMoveSceneEnd [2303][**도착 마을 착지 위치**] + **PdChaMoveZone [도착 맵 259 (131.05, 26.35, 3.45)]** → 클라 PuChaMoveZoneAck | 맵 이동은 비행 중간에 |
| 6 | 도착 맵에서 다시 Progress ~9.5 s (내려오는 연출) → **PdChaMoveSceneEnd [2303][같은 착지 위치]** | 총 ~19 s |

| 노선 | 출발 → 도착 | 요금 | 착지 위치 |
|---|---|---|---|
| 항구 → 야영지 | PqChaTransport [3][2] | 82 | 259 (131.05, 26.35, 3.45) |
| 야영지 → 항구 | PqChaTransport [2][3] | 82 | 263 (57.55, 132.57, 2.25) |
- 첫 번째 서비스 창 열기 (t 8058, 8114) 는 선택 없이 닫음 → 요청 없음, 요금 없음
- 사이에 다른 유저 (195) 의 PdChaMoveScene / End 도 수신 (같은 맵 다른 사람의 열기구 비행)

## Localhost
❌. 구현 재료: 서비스 9 → PqChaTransport [출발][도착] → 마블 차감 + 짧은 PdChaMoveScene → 9.5 s 뒤 MoveZone + SceneEnd. **요금표·정거장 번호 → 맵 대응 데이터 위치 미확인** (다른 노선 요금 관측 필요).

---

# 행성 간 우주선 (유료) — 에버그린 → 이타카

관측: T1 2026-10-04 t 9504 ~ 9570 s · 에버그린 항구 (263) 우주선 NPC 0x70107007 → 이타카 하늘빛 항구 (0x0201) · 요금 **540 마블** (사용자 = 패킷 ✔)

| 순서 | 패킷 | 내용 |
|---|---|---|
| 1 | PuNpcInteractService [0x70107007][**9**] → PdInvokeGameService [9] | 열기구와 **같은 서비스 9** (노선 창) — 창만 열고 닫은 2회는 요청 없음 |
| 2 | C2S **PqChaTransport [u32 8][u32 9]** | 정거장 **8 = 에버그린 항구 우주선, 9 = 이타카 하늘빛 항구** (행성 간도 같은 번호 체계) |
| 3 | S2C PrChaTransport [0] + **PdChangeLevel 마블 [vint −540]** + **PdChaMoveScene `[2303][8][9][0]`** | 마지막 바이트: 우주선 0 / 마을 열기구 2 (탈것 종류 SUSPECTED) |
| 4 | C2S Progress 1 s 마다 0.09 → 0.89 (에버그린 위 선회, 높이 ~16) | ~10 s |
| 5 | **진행률 0.89 → 1.0 사이 43 s 공백** (t 9516 → 9559) | 우주 이동 연출 · 행성 로딩 SUSPECTED |
| 6 | S2C PdChaMoveSceneEnd [2303][(117.30, 129.84, 1.48) = 출발 착륙장] + **PdChaMoveZone 맵 0x0201 (62 B — 짧은 형식) (75.81, 134.41, 0.38)** → PuChaMoveZoneAck · PuMapOpen [0x0201] | |
| 7 | 도착 맵 Progress 0.11 → 1.0 (~9.5 s, 하강) → PdChaMoveSceneEnd [(75.81, 134.41, 0.38)] | 총 ~65 s |
- 같은 시간대 다른 유저 (1401) 의 PdChaMoveScene `[9][8][3]` (이타카 → 에버그린?) · 길드 알림 PdGuildNotifyToAround 도 수신

## Localhost 구현 (2026-10-05, `tools/local_server/transport.py`, selftest part23)
- 노선·요금·착지 = K GameDb **AtlasDb** (Stop: stopId·mapId·posDummy, Line: stopId0·stopId1·cost). T1 대조: 2–3 요금 82, 8–9 요금 540, 착지 = 맵 파일 MoDummy stop0/stop1 (4 곳 모두 T1 좌표와 일치).
- 연출 방향 바이트 = 항로 정방향 0 / 역방향 2, 도착 PdChaMoveZone 62 B 꼬리 [출발][도착][방향+1][0][0][0].
- T1 두 비행 (3→2, 8→9) 의 서버 응답 12 개 **바이트 동일 재구성**. 퀘스트 열기구 (경로 파일형 PdChaMoveScene) 는 미구현. K 실기 미확인.
