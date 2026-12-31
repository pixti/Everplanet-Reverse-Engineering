# localhost ↔ Catalog 준비 상태 평가 (2026-09-30, Catalog 정리 후 / 코드 무변경)

> **[지난 기록]** Python 서버 시절의 계획 · 조사 문서다. "localhost" 는 옛 Python 서버를 뜻한다. 지금 상태는 [docs/STATUS.md](../../docs/STATUS.md).

전제: 목표는 "모든 게임 데이터를 실제 서버처럼 구현" 이 아니라 **T1 capture fixture + Catalog validation + Catalog lookup** 구조로의 일반화. 응답 패킷은 계속 capture-confirmed bytes 우선, **Catalog 만으로 새 응답 패킷을 만들지 않는다.** 이전 계획 `localhost-catalog-integration.md` (A-0 … C-1) 을 이번 정리 결과로 갱신한 것. ep_server.py / fixture 는 이 평가까지 수정하지 않았다.

## 1. Catalog 를 연결할 수 있는 곳 (lookup / validation 전용)
| 대상 | lookup 경로 | 사용 파일 | 쓰임 |
|---|---|---|---|
| NPC | NPC Catalog → 맵 배치 → 서비스 목록 (b8) → 상점 목록 (b9) | npc-catalog.json, npc-services.json, npc-shop-links.json, map-npc-links.json | 존 스냅샷 NPC (fixture) 검증, 대화·서비스 요청 로그에 "이 NPC 가 이 서비스를 가짐" 판정 |
| Monster | Monster Catalog → 맵 스폰 → 스킬 (b31) → 드롭 참조 (b31, raw rate) | monster-catalog.json, map-monster-links.json, monster-spawn-links.json, monster-drop-links.json | 존 스냅샷 몬스터 검증, 캡처된 드롭 아이템 분류 (NORMAL / QUEST / MONEY) 로그 |
| Quest | Quest Catalog → 시작 NPC (b15) / 보고 NPC (b32) → 미션·아이템·몬스터 참조 | quest-catalog.json, quest-links.json | 수락·보고 요청의 대화 NPC 교차 확인 (B-1), 미등록 퀘스트 요청 로그 |
| Item | Item Catalog → 스킬 (b28) / **World Drop 풀 (b21)** / 상점 (NPC b9) / 가격 (b53) | item-catalog.json, world-drop-item-links.json, npc-shop-links.json | 인벤토리 사용·구매·판매 요청 판정 로그 (C-1), 드롭 아이템이 World Drop 풀인지 표시 |
| Map | Map Catalog → 포털 / NPC / 몬스터 / 리액터 | map-catalog.json, map-portal-links.json, map-reactor-links.json | 포털 이동 목적지·존 스냅샷 검증 (A-1 T1-4 확장의 검증자) |
| **World Drop** | 별도 lookup: map group × rank × difficulty → count 표, 등급 표, 풀 | world-drop-catalog.json | **검증·표시만** (드롭 생성 안 함 — 확률 의미 UNKNOWN, 캡처 NOT_OBSERVED) |

## 2. capture bytes 를 fixture 로 계속 유지해야 하는 것
- 로그인·월드·캐릭터 흐름: PcFirstMessage, PrLogin, PrChaList, **PrChaSelect (3,879 B, 필드 대부분 UNKNOWN)**, PdChaMoveServer, 토큰, PIN2.
- 존 진입 스냅샷 바이트 (PdNpcAppear / PcMonsterAppear / PdPortalAppear / PdReactorAppear), PdChaMoveZone.
- NPC 응답 PdNpcInteractResponse, 서비스 창 PdInvokeGameService, 에코 규칙 (a).
- 퀘스트 PrQuestAccept / PrQuestReport (보상 StatArchive), 상점 PrShopBuy / Sell / Rebuy, PrInvenUse, 수리, 스킬 습득.
- 전투·투사체 응답 묶음 (Dd, AreaEvent: PdSkillCast / PdAreaEventCreate / Move), 드롭 스폰 PdItemSpawn.
- 이유: 세션값·슬롯·보상·상태 의존 필드가 UNKNOWN 이고, 생성 규칙이 캡처로 확인되지 않음.

## 3. Catalog 만으로 일반화할 수 있는 것
- **검증**: fixture 엔티티·포털·NPC·퀘스트 쌍이 Catalog 와 모순 없는지 (현재 154/154 일치) — 시작 시 1 회, 행동 불변.
- **조회·표시·로그**: 요청에 담긴 id (NPC / 퀘스트 / 아이템 / 스킬 / 맵) 의 존재·관계 판정, 미지원 요청의 원인 표시 (예: "퀘스트 X 는 NPC Y 가 시작하지만 캡처 응답 없음").
- **fixture 선택의 보조**: 이미 있는 캡처 응답 중 어느 것을 쓸지 고를 때 Catalog 관계로 확인 (예: 맵 이동 목적지, 대화 NPC 일치).
- **하지 않는 것**: Catalog 값으로 응답 바이트 생성 (보상·가격 합계·드롭·EXP·스폰 instance 규칙 일반화), World Drop 드롭 생성, 261/262 instance, i/e/h 맵, 서비스 0x03/0x04/0x26.

## 4. 준비 상태
| 항목 | 상태 |
|---|---|
| Catalog 7 종 + World Drop | 재생성·검증 완료, 값 변경 없음, broken reference 0 |
| 출처 | T1 Thai GameDb 로 명시 (jp/kr/us 는 AVAILABLE BUT UNUSED), K 참고 전용 |
| 첫 연결 후보 | A-0 (읽기 전용 catalog 로더 + 시작 시 검증 로그) — 행동 변화 없음, selftest 회귀 기준 |
| 이후 | A-1 (T1-4 존·포털 fixture 추가, Catalog 로 검증) → A-2 (T1-4 NPC 응답·서비스) → B-1 → C-1 (World Drop 풀 표시 포함) |
| 착수 조건 | 사용자 승인 (이번 단계에서는 구현하지 않음) |
