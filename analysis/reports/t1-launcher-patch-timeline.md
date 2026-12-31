# T1 런처 패치 — 파일 변경 시점과 분석 기준 exe 정리 (2026-09-30)

읽기만 함. baseline·카탈로그·fixture 무변경. T1 원본 폴더 무수정 (현재 GameDb 는 scratchpad 에 따로 추출해 비교).

## 1. 변경 기록
`EverPlanet_Free_Server/patch.applied.json` (T1 런처 PlayEverPlanet.exe 가 관리): launcher-2026-08-03a/b, launcher-2026-09-21-restore-locale, client-2026-09-08-data-layer-0191be78, client-2026-09-12-planet-enter-null-guard, client-2026-09-10-korean-name-filter, client-2026-09-14-everplanets-logo, client-2026-09-21-runtime-dlls, launcher-2026-09-27-allow-vm-first, client-2026-09-27-friend-dll, client-2026-09-27-friend-locale-gates, **client-2026-09-29-friend-dll-j471, client-2026-09-29-exe-friend-de-pets-v2, client-2026-09-29-buff-tooltip-1018502**.

| 시각 (파일 mtime) | 바뀐 파일 | 관련 패치 (LIKELY, 이름 기준) |
|---|---|---|
| 2026-09-23 14:55 | Data 의 T2 와 다른 chi 9 개 + T1 전용 chi 9 개, nmconew.dll, fmodex.dll 등 | data-layer-0191be78 등 (분석 시작 **이전**) |
| 2026-09-28 00:26 | PlayEverPlanet.exe (런처 자체) | launcher-* |
| 2026-09-29 22:42:25 | nmcogame.dll, nmcogame.ep.dll | friend-dll-j471 |
| **2026-09-29 22:43:29** | **GameClient.exe** (62e567f8… → **7ce14cdb…**), **Data/aaa.pk**, **Data/pk_24460834.chi (GameDb)**, patch.applied.json | exe-friend-de-pets-v2, buff-tooltip-1018502 |
22:43 은 T1-3 캡처 준비 중 런처 실행 (첫 시도 세션 T1-20260929-224219, attach 없음) 시점.

## 2. GameDb 변경 내용 (현재 T1 Data 를 scratchpad 에 추출해 확인)
현재 `pk_24460834.chi` 의 GameDb 115 파일 중 **114 개는 카탈로그 원본 (`extracted/T1`, 2026-09-29 02:07 추출) 과 동일**, **BuffTable.dttb 1 개만 다름** → 디코드 결과 레코드 4,592 개 중 **1018502 한 개의 b5 (설명 템플릿) 만 변경**: `{statMod:0:x100}%` → `{statMod:0:x1}%` (패치 이름 buff-tooltip-1018502 와 일치, CONFIRMED).
→ Item/NPC/Quest/Monster/Skill/Map 카탈로그 원본 = 현재 T1 과 동일. Buff 는 텍스트 1 필드만 다름 (Skill→Buff 참조 id 는 영향 없음).

## 3. 어떤 분석이 어느 T1 exe 를 썼나
| exe | 사용한 작업 |
|---|---|
| **62e567f8** (2026-09-28 기준, `analysis/hashes/T1-before-capture-20260928.sha256`) | proto-catalog / net-message-schema (09-28 정적), 초기 DTTB 에뮬레이터 개발 (K 데이터 디코드 포함), T1-1 캡처 (09-29 03:03), T1-2 캡처 (09-29 22:12), localhost 실행 ~22:39 (Phase A 포털) |
| **7ce14cdb** (현재) | T1-3 캡처 (22:44), T1-4 캡처 (09-30), localhost 실행 23:00 이후 (채팅·NPC·퀘스트·상점), 09-30 의 T1/T2 전 테이블 재디코드와 모든 카탈로그 (dttb_emu 가 현재 exe 사용), K 비교 (오늘) |
옛 exe (62e567f8) 사본은 없음 → exe 사이 코드 차이 목록은 UNKNOWN. 다만 09-28 옛 exe 에서 얻은 주소들이 현재 exe 에서 그대로 유효함: proto-catalog vtable 859/862 일치 (정적 경로), T1 전 테이블 디코드 0 not clean, 흐름 함수 35 개 위치 유효 → **메시지·역직렬화 코드는 변경되지 않았을 가능성 높음 (INFERENCE)**.
캡처 영향: T1-1/T1-2 (옛 exe) 와 T1-3/T1-4 (새 exe) 사이 프로토콜 차이는 관측되지 않음 (같은 클래스·같은 흐름).

## 4. baseline update required (이번엔 수정하지 않음)
현재 `catalog-baseline.json` 에 없는 정보:
1. T1 GameClient.exe 해시 — 분석에 쓰인 두 버전 (62e567f8 / 7ce14cdb) 과 각 작업의 기준.
2. T1 Data 해시 (특히 pk_24460834.chi, aaa.pk) 와 `extracted/T1` 추출 시점 (09-29 02:07, 패치 전).
3. BuffTable: baseline 해시 (d14dbbb4…) 는 **패치 전** 파일. 현재 T1 Data 의 BuffTable 은 1018502 b5 만 다름.
4. patch.applied.json 스냅샷 (T1 은 런처 실행마다 바뀔 수 있는 소스).
5. K 소스 (build 1842, exe·DP·Data 해시) 를 별도 K 항목으로 (T1/T2 에 합치지 않음).

## 5. baseline 반영 (2026-09-30)
`tools/catalog_baseline_update.py` → `analysis/catalog/catalog-baseline-v2.json` (v1 `catalog-baseline.json` 은 무수정, sha256 으로 참조).
T1 폴더 전체를 2026-09-28 스냅샷과 비교한 결과: **바뀐 파일 7** — Data/aaa.pk, Data/pk_24460834.chi, GameClient.exe, nmcogame.dll, nmcogame.ep.dll, patch.applied.json (모두 09-29 22:42–22:43), Profile/kr/ep.xml (09-30 12:58, 클라이언트 설정 저장). **추가 2** — Cspi.dat (09-29 03:07), crash_sent/GameClient.dmp (이전 GameClient.dmp 가 이동). 삭제 1 — GameClient.dmp.
기록: T1 현재 exe sha256 7ce14cdb48226498…, 이전 62e567f8443cb014…, Data 344 파일 sha256, patch.applied.json 스냅샷 (sha256 7274fc7b…, 내용 포함), K 별도 항목 (build 1842: GameClient.exe 82bbcf10…, GameClient_DP.exe 0f10b538…, GameClient.pin 36d28505…, Data 335 파일).
추가 발견: T1 전용 GameDb/@jp·@kr·@us 아카이브 (09-23) — T1 클라이언트가 어느 로캘을 읽는지 UNKNOWN.
