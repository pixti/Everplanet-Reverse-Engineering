# T1-4 실서버 캡처 분석 — 되사기 / 판매 / 259~263 NPC·서비스 / 기타 신규 기능 (2026-09-30)

세션 `analysis/net/T1-20260930-125822` (nettrace run --set T1 --launcher, UAC, read-only). 4850 pkt (C2S 981 / S2C 3869), decode 2건 불완전 (PrChangeQuickSlot, 기존과 같은 에뮬 한계).
events.jsonl sha256 `9e42d12f0ec0f62a22a96030226294d8612eaa209838ec31fa0192c65b269356`. T1-1/T1-2/T1-3 sha256 불변 확인.
계획: `capture-plan-T1-4.md`. mark 17개 — **대부분 행동 뒤에 입력됨** (예: 물약 사용 92923 → mark 뒤, 운송 이동 → mark 뒤) → 구간은 패킷 내용으로 판정.

## 0. 세션 조건 (CONFIRMED)
- 캐릭터 = **899 "HINAnyan" (T1-1 과 같은 캐릭터)**, 캐릭터 목록 2개 (PrChaList 439 B). 레벨 6 (LevelInfo l='6'), 인벤토리·돈은 T1-1 이후 상태.
- 진입 맵 258 (PdChaMoveZone 62 B zoneKey (1,0x102)). 이동: 258 →(0x70102021) 259 →(0x7010300D) 260 →(0x70104034) 261 →(0x7010502A) 260 →(0x70104034) 261 →(0x70105029) 262 →(0x70106041) 263.
- 이번 세션 PdChaMoveZone(포털) 73 B 의 [2] = 1732945546 (259 만 1734071109) — T1-2 와 같이 세션/맵 값 (의미 UNKNOWN).

## 1. 되사기 — 원본 확보 (계획 A 필수) — CONFIRMED
```
589372 C PqShopSell  [slot 1001, 5]                      (상점 0x70107004 = 263, 서비스 02)
589611 S PrShopSell  50 B [0, mask…04, 0, 2, 5, 1001, 5, 1, 75, 1, 0, 0, 3, 202010004, 5]
601861 C PqShopRebuy 8 B  [0]
602124 S PrShopRebuy 51 B [0, 3, 202010004, 5, mask…04, 0, 2, 3, 1001, 3, 202010004, 5, 1, -75, 0, 0]
604089 C PqShopSell  [1001, 5]  → PrShopSell 50 B (위와 바이트 동일)
606011 C PqShopRebuy [0]        → PrShopRebuy 51 B (위와 바이트 동일)
```
- 요청 [0] 은 두 번 모두 0 (되사기 목록에 항목 1개뿐) → **[0] = 목록 번호인지 미확정 (UNKNOWN)**. 계획 A2 (두 번째 항목) 미수행.
- PrShopRebuy 에 되산 아이템 202010004 ×5, 슬롯 1001, 금액 −75 (판매가 +75 와 같은 금액) — 필드 이름은 미확정, 값 대응만 CONFIRMED.
- **localhost 에서 실패했던 판매 [1001, 1] 과 같은 슬롯 번호 1001** — 1001 은 기타 탭 슬롯 LIKELY (드롭 아이템 202010004 가 있음). localhost 캐릭터 상태 (T1-1 시작 시점) 의 1001 내용은 UNKNOWN.
- 판매/되사기 바이트가 두 번 동일 → 같은 상태에서 결정적 응답.

## 2. 구매 변형 (계획 B) — **관측 없음**
PqShopBuy 0건. 203020001 / 수량 1 / 다른 아이템 구매 원본은 여전히 없음 → localhost 구매는 T1-1 의 203010001×5 만.

## 3. NPC 대화·서비스 — CONFIRMED (Response 전부 [2] = −1)
| 맵 | NPC 인스턴스 | Response | 서비스 → PdInvokeGameService [서비스, npc, 0×16] | 뒤따른 전용 패킷 |
|---|---|---|---|---|
| 259 | 0x70103009 | 240 B | 04, 0x21 | – |
| 259 | 0x7010300A | 178 B | **02 (상점)** | – |
| 259 | 0x70103008 | 476 B | 0x26, **02** | – |
| 259 | 0x70103001 | 336 B | 03, 0x21 | – |
| 260 | 0x70104002 | 50 B (대사 없음) | **0x0e** ×3 | **PdOnOpenPostBox** [0, 0] (우체통) |
| 263 | 0x70107004 | 214 B | **02** | PqShopSell / PqShopRebuy (1장) |
| 263 | 0x70107005 | 302 B | 03, 0x21 | 0x21 뒤 **PqRepair** [4, 16] → PrRepair 50 B (수리 −9) |
| 263 | 0x70107006 | 310 B | 04, 0x21 | – |
| 263 | 0x70107045 | 334 B (선택지 2) | **0x33** ×2 | **PqMonsterCardBookOpen** → PrMonsterCardBookOpen 34 B |
| 263 | 0x70107045 | – | PuNpcInteractSelect [npc] → Response 538 B | (선택지 대화) |
| 263 | 0x70107008 | 160 B (선택지 1) | **0x16** | **PqGuildApplyMember** [0x7FFFFFFF, ""] → PdGuildInfo 45997 B, PdGuildApplyMsg [89, ""], (10 s 뒤) PdGuildMemberAdd·Joined (다른 캐릭터) |
| 263 | 0x70107007 | 320 B (노란뱀 운송조합) | **09** | **PqChaTransport** [8, 9] → PrChaTransport [18, 0-mask, 0] — **이후 PdChaMoveZone 없음** (캡처 종료까지 12 s) |
- 사용자가 localhost 에서 상점으로 시도한 259 NPC 4명 (0x70103001/08/09/0A) 의 Response **전부 확보**.
- 서비스 번호: 02 = 상점 (CONFIRMED T1·T2), 0x0e = 우체통 (PdOnOpenPostBox 동반, CONFIRMED), 0x33 = 몬스터 카드북 (T2 와 같음), 0x16 = 길드 가입 LIKELY, 0x21 = 수리 창 LIKELY (PqRepair 는 0x21 뒤 1회), 09 = 운송 LIKELY. 03/04/0x26 = UNKNOWN (창만 열고 요청 없음).
- 같은 NPC 의 Hello Response 는 반복해도 바이트 동일 (0x70107045 의 두 번째 변형은 PuNpcInteractSelect 응답 538 B).

### 3.1 서비스 창 에코 재확인 (T1-1 의 "Action 3건 → 에코 1건")
- 서비스 21회 중 20회: 서비스 뒤 다음 Hello 전까지 플레이어 899 에코는 **정확히 1건 [npc, 899, 00]** (Action 수 1~3 과 무관).
  0x26 창은 Action 3건이 모두 [0, 00] 인데도 에코 1건, 0x33·0x16 창은 Action 1건 [0, 00] → 에코 1건.
- 예외: 0x0e (우체통) 3회 = Action [npc, 00], [0, 00] → **에코 0건**.
- 에코는 서비스 뒤 첫 Action 보다 ~221 ms 뒤 (일반 에코 지연과 같음). 첫 Action 의 에코 LIKELY, 그러나 둘째 Action 과 2~6 ms 차이라 **확정 불가 (UNKNOWN 유지)**.
- 현재 localhost (a) 규칙은 상점 창에서 에코 3건 → T1 과 출력 다름 (2건 초과). 규칙 변경 여부는 사용자 결정 사항.

## 4. 기타 신규 관측 (CONFIRMED 요청→응답, 의미는 값 대응까지만)
| 기능 | 요청 | 응답 | 비고 |
|---|---|---|---|
| 물약 (신속물약) | PuCharUseSkill_Buff [.., 슬롯 404, .., 스킬 2119009] | PdStatArchive ×3 + PdSkillCast (+252 ms), **Pr 없음** | T1 소모품 사용 첫 관측. T2 와 같은 요청 클래스 |
| 탈것 구슬 | PuCharActivity_UseItem [203065173] → PqInvenUse [405] | PrInvenUse 54 B (405 소모, 404 에 203080710 지급) | 첫 시도는 PuCharActivity_Cancel |
| 탈것 소환권 | PuInvenUseFuncItem [404, 203080710, 226753, ""] | PdStatArchive + **PdVehicleAcquired** [1, 24000710, …] | |
| 탈것 탑승 | PuCharUseSkill_Buff [.., −1, .., 2110323] | PdStatArchive (24000710) + PdSkillCast | 해제 PuCharUseSkill_BuffDetach |
| 퀵슬롯 | PqChangeQuickSlot | PrChangeQuickSlot | decode 불완전 |
| 지도 | PuMapOpen [맵] | 없음 | |
| 스킬 레벨업 | PqSchoolSkillLearn [2160003] | PrSchoolSkillLearn 41 B (+261 ms) | 이번 단계 범위 밖 |
| 채널 | PqChannelInfo [256] → PrChannelInfo; PuTransferChannel [1] | **PdTransferChannelError** ×2 | 이동 성공 없음 (T1-1 과 같음) |
| 수리 | PqRepair [4, 16] | PrRepair 50 B (201526001, 금액 −9) | 서비스 0x21 뒤 |
| 운송 | PqChaTransport [8, 9] | PrChaTransport [18, …] | **맵 이동 미관측** — [18] 이 실패 코드인지 UNKNOWN |
| 우체통 | (서비스 0x0e) | PdOnOpenPostBox [0, 0] | 우편 조작 없음 |
| 이동 지점 기록대 | – | – | 전용 요청 **식별 안 됨** (mark 전후에 PuMapOpen·우체통뿐) — UNKNOWN |

## 5. localhost 적용 가능성 (제안, 미적용)
| 항목 | 원본 | 재생 조건 / 위험 |
|---|---|---|
| 259 NPC 4명 대화 | Response 원본 (T1-4) | 낮음 — 기존 NPC fixture 에 T1-4 추가 소스 (T1-1 우선) |
| 259 상점 (0x7010300A, 0x70103008 [02]) 및 03/04/0x21/0x26 창 | PdInvokeGameService 원본 | 낮음 — 창 열기만. 해당 상점의 구매/판매 원본은 없음 |
| 되사기 | PrShopRebuy 51 B | **조건 큼**: T1-4 는 263 상점 0x70107004 에서 슬롯 1001 의 202010004×5 판매 후. localhost 는 263 까지 가야 하고 (포털·스냅샷 추가 필요), 클라 슬롯 1001 에 202010004×5 가 있어야 요청 바이트가 일치. localhost 캐릭터 (T1-1 시작 상태) 에 그 아이템이 있는지 UNKNOWN |
| 포털 259→260→261→262→263 + 맵 스냅샷 | PdChaMoveZone·Appear 원본 | 낮음 — extract_t1_zones 에 T1-4 추가 소스 (플레이어 id 동일 899) |
| 우체통·카드북·수리·길드 가입 | 원본 쌍 | 각 기능별 별도 단계 (이번 범위 밖) |
| 서비스 창 에코 1건 | 20/21 창 관측 | (a) 유지 중 — 변경은 사용자 결정 |
- 선택지: localhost 캐릭터 상태를 T1-4 PrChaSelect (같은 캐릭터 899, 이후 시점) 로 바꾸면 T1-4 요청 (1001 판매 등) 이 일치할 가능성이 커지지만, T1-1 기반 퀘스트 18~21 흐름과 충돌 → 권장하지 않음 (프로필 분리 필요).

## 6. 여전히 없는 원본
- 구매 변형 (수량·아이템·[2] 값), 되사기 두 번째 항목 ([0] ≠ 0), 운송 성공 이동, 채널 이동 성공, 이동 지점 기록대 요청, 우편 송수신.
