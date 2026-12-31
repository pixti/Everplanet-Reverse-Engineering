# localhost ↔ Catalog 연결 — 사전 조사 (2026-09-30, 코드 수정 전)

> **[지난 기록]** Python 서버 시절의 계획 · 조사 문서다. "localhost" 는 옛 Python 서버를 뜻한다. 지금 상태는 [docs/STATUS.md](../../docs/STATUS.md).

대상: `tools/local_server/` (ep_server.py, profile_t1.py, messages.py, extract_t1_*.py, fixtures/). 회귀 기준: `ep_selftest.py` **ALL OK** (수정 전 실행), fixture sha256 저장.

## 1. 현재 하드코딩 / fixture 위치
| 위치 | 내용 | 성격 |
|---|---|---|
| `fixtures/T1-1.json` (extract_t1_fixtures.py) | 로그인·월드·캐릭터 선택·게임 진입 응답 원본 (PrLogin, PrChaList, PrChaSelect 3,879 B, PdChaMoveZone …) | 캡처 원본 — **유지** |
| `fixtures/T1-1-zones.json`, `T1-2-zones.json` (extract_t1_zones.py) | 맵 257·258 (T1-1), 259 (T1-2) 진입 스냅샷: PdNpcAppear / PdPortalAppear / PdReactorAppear / PcMonsterAppear 원본 바이트 + inst·table_id·pos 메타, 포털 이동 3개 (257→258, 258→257, 258→259) | 캡처 원본 |
| `fixtures/T1-npc.json` (extract_t1_npc.py) | NPC 6명 PdNpcInteractResponse 원본 (257·258) | 캡처 원본 |
| `fixtures/T1-quest.json` (extract_t1_quest.py) | 수락/보고/서비스/아이템 사용/구매/판매 요청→응답 14쌍 (enabled 8) | 캡처 원본 |
| `profile_t1.py` | 연결 인덱스 (LOGIN=0 …), 응답 선택, player id (+28), character() 오프셋, zone key·map 오프셋, quest_answer 조건 (캐릭터·요청 바이트·대화 NPC) | 캡처 구조 지식 |
| `ep_server.py` | 흐름 (역할 판정, 토큰, 에코 규칙, 처리기 목록) | 캡처 흐름 |
| `messages.py` | PcFirstMessage·SyncTick·WorldSelect·MoveServer·PdChaSay·PdNpcInteractAction 빌더 | 캡처와 바이트 일치 검증됨 |

## 2. 카탈로그와 대조한 결과 (조사만, 코드 무변경)
현재 존 fixture 의 엔티티 **154/154** 가 Map/NPC/Monster Catalog 예측과 일치: NPC 24 (id·instance), 몬스터 111 (instance → 스폰 후보), 포털 8, 리액터 11 — 257·258 (T1-1, T1-2), 259 (T1-2).
→ 기존 fixture 와 카탈로그 사이에 모순 없음. 카탈로그는 fixture 의 **검증자** 로 바로 쓸 수 있다.

## 3. 중복 (fixture ↔ catalog)
| 정보 | fixture | catalog |
|---|---|---|
| NPC id / instance / 좌표 | zones entities (inst, table_id, pos) | map-catalog objects.npcs (predicted_t1_instance, K pos), npc-catalog capture_spawns |
| 몬스터 instance / id | zones entities | map-catalog monster_points, monster-catalog |
| 포털 목적지 | zones portals (캡처 3개) | map-portal-links (정적 682 + 캡처 이동 19) |
| NPC 대사 | T1-npc.json response 바이트 | npc-catalog raw b11 (Response 대사와 21/21 동일) |
| 서비스 | T1-quest.json service 1쌍 | npc-catalog b8 (서비스 목록), npc-services |
| 퀘스트 NPC·아이템 | T1-quest.json dialog_npc, 응답 바이트 | quest-catalog b15/b32/b26/b37 |
| 상점 품목·가격 | T1-quest.json buy/sell 바이트 | npc-shop-links (b9), item b53 |

## 4. 캡처 기반으로 반드시 유지할 값 (카탈로그로 대체 금지)
- 모든 S2C **응답 바이트** (PdNpcInteractResponse, PrQuestAccept/Report, PdInvokeGameService, PrShop*, PrInvenUse, PdChaMoveZone …): 필드 [2] (세션값), StatArchive 보상 값, 인벤토리 슬롯·돈 등 UNKNOWN/상태 의존 값이 들어 있음.
- PrChaSelect (캐릭터 상태·인벤토리), 플레이어 id 899, zoneKey, PcFirstMessage K=0, 토큰 흐름.
- PdNpcInteractAction 에코 규칙 (현재 (a) 방식 — 서비스 창 에코 개수는 UNKNOWN 유지).
- 퀘스트 응답 조건 (T1-1 캐릭터·요청 바이트 일치).

## 5. 아직 일반화하면 안 되는 것
- 261/262 몬스터 instance 배정, i/e/h 맵 id·zoneKey, 인스턴스 던전 진입.
- 서비스 0x03/0x04/0x26 등 창 이후 동작, 되사기 목록 번호, 구매 요청 [2].
- 퀘스트 보상 생성 (PrQuestReport StatArchive: b35 값 종류 UNKNOWN, EXP·레벨 계산 미확인) → 캡처된 퀘스트 외에는 응답 생성 불가.
- PrShopBuy/Sell 생성 (인벤토리 슬롯 모델 UNKNOWN) → 캡처된 요청 외 불가.
- 몬스터 AI·전투·EXP·드롭 계산.
- PdNpcInteractResponse 생성 (b11 대사는 같지만 응답의 나머지 필드 규칙 미검증) → 캡처 응답이 있는 NPC 만.

## 6. 카탈로그와 바로 연결할 수 있는 부분
| 단계 | 내용 | 근거 | 행동 변화 |
|---|---|---|---|
| A-0 | **catalog 로더 + 시작 시 검증 (로그만)**: 모든 fixture 엔티티·포털·NPC 응답·퀘스트 쌍을 카탈로그와 대조, 불일치 시 경고 | §2 (154/154) | 없음 |
| A-1 | **T1-4 캡처로 존 스냅샷 확장**: 맵 260·261·262·263 진입 스냅샷 (T1-4 원본 바이트) + 포털 이동 6개 (259→258, 259→260, 260→261, 261→260, 261→262, 262→263). 카탈로그로 목적지·instance 검증 | Map Catalog 포털 19/19, instance·좌표 일치 | 새 맵 이동 가능 |
| A-2 | **NPC 응답·서비스 확장 (T1-4 원본)**: Response 11명 (259 4명, 260 우체통, 263 6명) + 서비스 창 16쌍 | npc-catalog b8 16쌍 ⊂ 캡처, b11 대사 일치 | 259·263 NPC 대화·서비스 창 |
| B-1 | 퀘스트 응답 조건의 "대화 NPC" 를 quest-catalog b15/b32 로 교차 확인 (현재 fixture 값과 동일해야 함) | Quest T1 15/15 | 없음 (검증) |
| C-1 | 상점 요청 로그에 카탈로그 판정 추가 (품목 ∈ NPC b9, 수량×b53 = 총액) — 응답은 캡처 쌍만 | b9 CONFIRMED, b53 CONFIRMED | 로그만 |
| D-1 | 몬스터 스냅샷은 A-1 의 캡처 바이트 사용 (261/262 는 캡처 instance 그대로, 규칙 적용 안 함) | 1:N UNKNOWN | A-1 에 포함 |

## 7. 수정할 파일 (단계별 최소)
- A-0: 신규 `tools/local_server/catalog_source.py` (읽기 전용 로더·검증), `profile_t1.py` 에 호출 1곳, `ep_selftest.py` 에 검증 항목 추가.
- A-1: `extract_t1_zones.py` (T1-4 세션을 추가 소스로, 우선순위 T1-1 > T1-2 > T1-4, 기존 파일 무변경 → 새 `fixtures/T1-4-zones.json`), `profile_t1.py` EXTRA_ZONES 에 추가, selftest.
- A-2: `extract_t1_npc.py` (T1-4 추가 소스, 기존 6명은 그대로 T1-1/T1-2 우선), `extract_t1_quest.py` 또는 새 서비스 fixture (T1-4 서비스 16쌍), `profile_t1.py`.
- 서버 흐름 (`ep_server.py`) 은 A-0~A-2 에서 변경 불필요 (기존 처리기가 fixture 를 읽음).

## 8. 추천 최소 변경 순서
A-0 (검증만, 행동 불변) → selftest → A-1 (T1-4 존·포털) → selftest + **실제 T1 클라 확인 (로그인·캐릭터 선택·257→…→263 이동)** → A-2 (NPC 응답·서비스) → selftest + 클라 확인 → B-1 → C-1. 각 단계는 fixture 추가만, 기존 fixture·처리기 무변경. 회귀 기준: 수정 전 selftest ALL OK + fixture sha256.
