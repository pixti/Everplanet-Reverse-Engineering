# localhost A-0 — Catalog read-only validation (2026-09-30)

> **[지난 기록]** Python 서버 시절의 계획 · 조사 문서다. "localhost" 는 옛 Python 서버를 뜻한다. 지금 상태는 [docs/STATUS.md](../../docs/STATUS.md).

원칙: **Catalog** = 게임 데이터가 무엇인가 (lookup / validation) · **Fixture** = 실제 T1 서버가 보낸 packet (응답 byte) · **Server** = fixture 재현. A-0 은 Catalog 를 서버 시작 시 검증 로그로만 연결하며, 응답 생성·fixture 수정은 없다.
증거 파일: `analysis/localhost-a0/` (before/after sha256, selftest 출력, packets-before/after.json, compare-before-after.json, packet_regression.py).

## 1. 변경 파일
| 파일 | 변경 |
|---|---|
| `tools/local_server/catalog_source.py` (신규) | read-only `CatalogSource` (load, get_item/npc/quest/monster/skill/map, get_world_drop, map_object_by_instance, npc_shop_items, npc_services, is_world_drop_item, links) + fixture 검증 함수 (`validate_zone_file`, `validate_npc_fixture`, `validate_quest_fixture`, `validate_all`) + `startup_check` (로그 + `logs/catalog-validation.json`) |
| `tools/local_server/ep_server.py` | `start()` 에 try/except 로 감싼 `catalog_source.startup_check(log, prof)` 호출 1 곳 (listener 시작 전). 응답·흐름 코드 무변경 |
| `tools/local_server/ep_selftest.py` | part 4 추가: part 3 실행 중 쓰인 catalog-validation.json 을 읽어 mismatch/error 가 있으면 실패 (UNKNOWN 은 실패 아님). part 1–3 무변경 |
fixture 6 개·기타 코드 sha256 무변경 (before/after-sha256.txt 비교: 바뀐 것은 위 2 파일 + 신규 1 파일뿐). analysis/catalog 61 파일 해시 = baseline v3.

## 2. Catalog 로딩
기준 `catalog-baseline-v3.json`: 파일 sha256 (`catalogs_now`) 과 row count (`regeneration.row_counts`) 대조. Item / NPC / Quest / Monster / Skill / Map (Map 은 catalog key `n1:1` 로 색인, 숫자 id 는 n 그룹만 — i/e/h UNKNOWN 규칙 유지) + World Drop (별도, verify ok 확인 후 LOADED) + Cross links + NPC shop links. 메타: source = T1 Thai GameDb (@th), not used = T1 @jp/@kr/@us, K 미적재. 로딩 0.7–0.9 s.

## 3. 검증 대상과 결과 (수치는 fixture 에서 자동 계산)
| 대상 | 확인 내용 | 결과 |
|---|---|---|
| NPC (zone 스냅샷) | NPC id 존재, instance ↔ Map Catalog 예측 instance, 맵 배치, 위치 (K pos ×4 ±2) | 24/24 OK |
| Monster | id 존재, instance ↔ 스폰 지점, id ∈ 지점 후보 (위치는 이동하므로 미검사) | 111/111 OK |
| Portal | instance, 맵 배치, 위치 | 8/8 OK |
| Reactor | reactor id, instance, 배치, 위치 | 11/11 OK |
| PortalMove | 출발 맵, 도착 맵 (Map Catalog target), portal instance | 4/4 OK |
| NPCResponse (T1-npc.json) | npc id ↔ instance, 대사 참조 존재 (응답 byte 는 fixture) | 6/6 OK |
| Quest (accept/report 10) | quest 존재, 시작 NPC (b15) / 보고 NPC (b32) = 대화 NPC, 미션 몬스터·아이템 참조 존재 (보상 의미 UNKNOWN 표시) | 10/10 OK |
| Service | 대화 NPC 의 서비스 목록 (b8) 에 요청 코드 2 존재 | 1/1 OK |
| Shop buy | item 존재, NPC 4010003 b9 에 등재, 수량 × b53 = 총액 (5 × 40 = 200), World Drop 여부 조회 | 1/1 OK |
| Shop sell / ItemUse | 요청이 인벤토리 슬롯 (406) — slot → item 은 인벤토리 모델 필요 | **UNKNOWN / SKIPPED 2** |
| EntryMap | 진입 맵 257 존재 | 1/1 OK |
합계: **zone entities 154/154**, 전체 177/179 OK, Unknown 2, Mismatch 0, Error 0.
음성 시험 (scratchpad 의 변조 사본, 실제 fixture 무수정): NPC id 교체·비후보 몬스터·reactor id·포털 목적지·퀘스트 대화 NPC·없는 item 6 건 모두 expected/actual 과 함께 검출.

## 4. 회귀
- selftest: 적용 전 **ALL OK** → 적용 후 **ALL OK** (CLI 와 in-process 모두).
- packet: selftest loopback 의 S→C 269 개 — 순서·클래스·출처·길이 동일, fixture 출처 234 개 byte 동일. 다른 35 개는 매 실행 생성값 (PrSyncTick 32, PrWorldSelect 1, PdChaMoveServer 2 의 시간·토큰) 이며 적용 전 두 번 실행끼리도 같은 35 개가 다름.
- 도중 발견·수정: 요약 줄 "MISMATCH: 0" 이 selftest 의 로그 검사 (토큰/zoneKey 실패 단어) 에 걸림 → catalog 로그 표기를 `Mismatch` / `[catalog-mismatch]` 로 바꾸고, catalog 결과는 part 4 에서 따로 판정.
- 실제 T1 클라이언트 (2026-09-30 17:55, `ep-a0-client-regression.log`, `client-20260930-175532.log`): 로그인 → 월드 → 캐릭터 선택 → 맵 257 진입 (zoneKey MATCH, 스냅샷 표시) → 퀘스트 18 보고·19 수락 → 포털 257→258 → NPC 대화 (4010004, 4010032) → 포털 258→259 (zoneKey MATCH) → 259 의 포털 **0x7010300C (259→258)** 에서 멈춤.
  - 원인: 이 포털의 PdChaMoveZone 은 어떤 fixture 에도 없음 (T1-4 에만 있음 = A-1 범위). 서버는 기존 코드대로 "no captured destination - not answered". **A-0 이전 실행 `ep-20260929-223915.log` 에서도 같은 포털에서 같은 로그** → A-0 회귀 아님. 클라의 :3395 SYN_SENT 도 이전 실행들과 같은 횟수 (8–9).

## 5. UNKNOWN / 미검증 목록
- Shop sell slot 406, ItemUse slot 406 (slot 기반 — 인벤토리 모델 없음).
- 검증하지 않는 것 (UNKNOWN 유지): 몬스터 위치, 261/262 instance 배정, i/e/h 맵 숫자 규칙, 서비스 창 이후 동작, 퀘스트 보상 의미, NPC 응답의 대사 외 필드, PrChaSelect 내용, World Drop 확률 (조회만).
