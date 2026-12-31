# T1 기능별 패킷 확인 범위 (T1-1 vs T2-A/B/C 종합) — 2026-09-29, 새 캡처·코드 수정 없음

자료: T1-1 `analysis/net/T1-20260929-030325` (실서버 read-only, 1876 pkt, decode 1876/1876, **mark 0개** → 모든 대응은 요청→응답 순서와 id 값 연결로만 판단).
T2 기준: `analysis/reports/t2-action-mapping.md` (T2-0928/A/B/C). T1 데이터 대조: T1 세트 QuestTable 을 기존 `dttb_emu.decode_table` 로 읽음 (extracted/T1).
판정: CONFIRMED / LIKELY / UNKNOWN. 이름은 K 참고명.

T1 인스턴스 체계 (관측): 플레이어 899 (0x383), NPC·몬스터·포털·리액터 0x7010xxxx, 바닥 아이템 0x6000xxxx.
T2: 플레이어 0x10000001, NPC 0x3000xxxx, 몬스터·리액터·바닥 아이템 0x4000xxxx, 포털 0x6000xxxx. → **id 체계 자체가 다름 (CONFIRMED)**.

## 요약 표

| 기능 | T1 상태 | T1 관측 체인 (근거) | T2 와의 차이 | T1 추가 관측 |
|---|---|---|---|---|
| NPC 대화 시작 | **CONFIRMED** | Hello[npc] → Response(15 필드) → Action[npc,04] … ; 9회, NPC 3종 (PdNpcAppear 로 4010041/4010004/4010003) | T1 은 **서버가 PdNpcInteractAction(S2C 16 B)으로 Action 을 되돌려 보냄**(71회), T2 없음. Response 15 필드 vs T2 19~23. Action 바이트 5–7 T1 항상 0, T2 불규칙 | 불필요 |
| NPC 선택지 | **UNKNOWN** | PuNpcInteractSelect 미관측 (T1-1 의 NPC 응답은 모두 선택지 0개) | – | **필요** |
| NPC 대화 종료 | LIKELY | 대화 끝마다 Action[0,00] (T2 와 같은 형태), 통제된 닫기 관측 없음 | – | 선택 (선택지 캡처와 함께) |
| 대화창 종류 코드 | **CONFIRMED** | Action 바이트4 06 → PqQuestReport, 05 → PqQuestAccept (각 5회, 예외 0) | T2 와 같은 코드 | 불필요 |
| 퀘스트 수락 | **CONFIRMED** | PqQuestAccept[q,""] → PrQuestAccept (19, 20, 22, 21, 23). 수주 NPC = T1 QuestTable b15 **5/5** | T2 와 같은 요청. T1 은 PrQuestAccept 52 B 확장으로 시작 아이템 지급(20 → 231002000). **T1 에 PdQuestShowDialog 없음** | 불필요 |
| 퀘스트 보고 | **CONFIRMED** | PqQuestReport[**npc 인스턴스**, q, -1] → PrQuestReport (18, 19, 20, 22, 21). 보고 NPC = b32 **5/5** | T2 는 [0] = 0. T1 PrQuestReport 59~77 B (레벨·경험치·보상 아이템 포함) vs T2 36 B + PdItemGet/PdChangeLevel 별도 | 선택: 보상 선택형 (23 수락됨, 7개 중 선택, 미보고) |
| 퀘스트 완료/보상 | 보상 포함 CONFIRMED / 필드 배치 LIKELY | 18 → PrQuestReport 안에 203021101 (b37 보상과 일치), 레벨 3→4→6 (PuLeaveLog_LevelInfo l='3'/'4'/'6' 과 일치) | 보상 전달 방식 다름 (위) | 불필요 |
| 퀘스트 진행 | **CONFIRMED** | PdQuestUpdateMission: 21 (231002100 줍기마다 1→2→3, b30 = [231002100 ×3]), 20 (아이템 사용 1회, b30 type 14) | T2 는 리액터 채집으로 갱신 | 불필요 |
| 전투 (단일 대상) | **CONFIRMED** | PuCharUseSkill_Dd[target] → PdStatArchive(target, 피해) → PdIntelChangeState(target) → PdItemSpawn → PdChangeLevel(경험치 +160) ; 다수 | T1: 처치 후 **PcZoRemove 약 5.6 s 뒤 + 같은 인스턴스로 PcMonsterAppear 즉시 재등장**. T2: PcZoRemove ~200 ms, 재등장은 새 인스턴스. T2 처치 묶음엔 PdSkillCast·PdChangeLevel 2개 | 불필요 |
| 범위 스킬 | **CONFIRMED** (T1 만) | PuCharUseSkill_AreaEvent → PdSkillCast + PdAreaEventCreate + PdAreaEventMove → PcZoRemove(영역) 2회 | T2 미관측 (반대 방향 공백) | 불필요 |
| 피격 (몬스터 → 플레이어) | LIKELY | PdSkillCast[몬스터 인스턴스, …] + PdStatArchive[899, …, -1] | – | 불필요 |
| 드롭 생성 | **CONFIRMED** | 처치 묶음 안 PdItemSpawn (아이템 202010004·231002100, **돈: item 0 + [4] = 금액 7/9**) | T1 [5] = 899(소유자), [12] = 몬스터쪽 값; T2 [5]/[12] 다름. 돈 드롭은 T2 미관측 | 불필요 |
| 아이템 줍기 | **CONFIRMED** | PqItemGet[바닥 인스턴스] → PcZoRemove → PrItemGet (아이템 30 B / 돈 26 B) 10회 | T2 는 PdItemGet ×2 + PdSkillCast 알림 추가 | 불필요 |
| 재진입 시 바닥 아이템 | **CONFIRMED** | 재접속 후 PdItemAppear ×3 (줍지 않은 드롭 3개, 같은 인스턴스) | T2 미관측 | 불필요 |
| 리액터 등장 | **CONFIRMED** | PdReactorAppear (5010020 "시원한 약수" ×3, 15010002 이속 리액터) | 같은 클래스 | – |
| 리액터 상호작용 | **UNKNOWN** | InteractWithReactor / PqReactorTrigger **미관측** | T2 는 CONFIRMED (채집 6회) | **필요** |
| 포털 이동 | **CONFIRMED** | PuEnterPortal[0x7010101e] → PdChaMoveZone 73 B (257 → 258) → Ack (1회) | T1 존 진입에 **PdEnterEield 없음**, T2 있음 | 불필요 |
| 상점 구매 | **CONFIRMED** | Service[npc,02] → PdInvokeGameService → PqShopBuy[npc, 203010001, 0, 5, 200] → PrShopBuy 46 B (아이템·슬롯·금액 -200 포함) | 요청 바이트 구조 동일, 응답 방식 다름 | 불필요 |
| 상점 판매 | **CONFIRMED** | PqShopSell[슬롯 406, 5] → PrShopSell 50 B (+50 포함) | 같은 요청 구조. 판매가 10/개 = 구매가 1/4 (T2 와 같은 비율) | 불필요 |
| 아이템 사용 (퀘스트 아이템) | **CONFIRMED** | PuCharActivity_UseItem[231002000] → PqInvenUse[슬롯 406] → PrInvenUse + PdQuestUpdateMission(20) | T2 에서 PqInvenUse 미관측 | 불필요 |
| 아이템 사용 (소모품·물약) | **UNKNOWN** | T1 미관측 | T2 는 PuCharUseSkill_Buff/Heal[…, 슬롯] → PrInvenUse (CONFIRMED) — 요청 클래스가 다름 | **필요** |
| 스킬 습득 | **CONFIRMED** (T1 만) | PqSchoolSkillLearn[skill] → PrSchoolSkillLearn 3회 | T2 미관측 | – |
| 맵 이동 (캐릭터 재선택) | **CONFIRMED** | PqChaOut → PqChaList → PIN2 → PqChaSelect → PdChaMoveServer → 새 게임 연결 → PuChaEnterServer → PdChaMoveZone 62 B | T2 는 같은 연결에서 진입 (기존 비교) | 불필요 |
| 채널 정보 | **CONFIRMED** | PqChannelInfo[256] → PrChannelInfo | – | – |
| 채널 이동 | 실패만 CONFIRMED / 성공 **UNKNOWN** | PuTransferChannel[1] → PdTransferChannelError[513, …] | T2 미관측 | **필요** (성공 경로) |
| 연출 이동 (PdChaMoveScene) | UNKNOWN | T1 미관측 | T2 CONFIRMED | 선택 |

## 1. 기존 T1 캡처로 이미 확인된 것 (CONFIRMED)
NPC 대화 시작, 대화창 종류 코드(04/05/06), 퀘스트 수락·보고·진행·보상, 전투(단일·범위), 드롭 생성(아이템·돈), 줍기(아이템·돈), 재진입 드롭 표시,
리액터 등장, 포털 이동, 상점 열기·구매·판매, 퀘스트 아이템 사용, 스킬 습득, 캐릭터 재선택 → 게임 서버 이동, 채널 정보·채널 이동 실패.
퀘스트 NPC 관계는 T1 QuestTable 과 전부 일치: 18 (수주·보고 4010041), 19 (4010041 → 4010004), 20 (4010004), 22 (4010004 → 4010003), 21 (4010003), 23 수주 4010003.

## 2. T2 와 비교해 T1 에서 차이가 확인된 것 (CONFIRMED)
1. 서버 구성·토큰 블록·PIN2 (기존 비교 문서 그대로).
2. 인스턴스 id 체계 (플레이어 899 vs 0x10000001, NPC 0x7010xxxx vs 0x3000xxxx 등).
3. NPC: T1 서버 PdNpcInteractAction 에코, Response 필드 수, Action 여분 바이트(T1 0 / T2 불규칙), T1 에 PdQuestShowDialog 없음.
4. 퀘스트: PqQuestReport [0] (T1 npc 인스턴스 / T2 0), PrQuestReport 에 보상 포함(T1) vs 별도 메시지(T2), PrQuestAccept 확장으로 시작 아이템 지급(T1).
5. 전투: 처치 후 제거 지연(5.6 s vs 0.2 s)과 재등장 인스턴스(같은 id vs 새 id), 처치 묶음 구성(T2 만 PdSkillCast·PdChangeLevel 27 B).
6. 줍기·상점: 요청 동일, 응답이 T1 은 한 메시지에 포함 / T2 는 최소 응답 + PdItemGet·PdSkillCast 알림.
7. 존 진입: T1 PdEnterEield 없음, PdChaMoveZone 62 B(캐릭터 진입) / 73 B(포털).
(해석 주의: 사용자 행동이 달라 생긴 차이는 제외함 — 예: T1 퀘스트 종류, T2 버프 사용.)

## 3. T1 에서 실제 패킷을 추가로 관측해야 하는 것
필수 후보 (T2 에서 확정됐지만 T1 에 전혀 없음):
1. **리액터 상호작용** (채집/조작) — T1 맵 258 에 리액터 5010020 "시원한 약수" ×3 이 있었음.
2. **NPC 선택지 선택** (PuNpcInteractSelect) — 선택지가 여러 개인 NPC.
3. **소모품(물약) 사용** — T2 는 스킬 패킷 경로, T1 경로 미확인. T1-1 퀘스트 18 보상 203021101(마나 물약)을 보유 중일 가능성.
선택:
4. 채널 이동 **성공** (이번엔 PdTransferChannelError).
5. NPC 대화 선택 없이 닫기 (통제 관측) — 선택지 캡처와 같이 가능.
6. 보상 선택형 퀘스트 보고 — 퀘스트 23 (7개 중 선택, 수락 상태) 보고 시 다른 보상 선택.
7. 열기구 등 연출 이동 (T1 맵에 해당 NPC 가 있으면).
불필요: 전투, 드롭, 줍기, 포털, 상점, 퀘스트 수락·보고, 퀘스트 아이템 사용.
