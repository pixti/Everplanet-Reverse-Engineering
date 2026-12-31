# T1 퀘스트 수락·보고 / 상점 진입 localhost 재현 (2026-09-30)

기준: T1-1 실서버 캡처 `analysis/net/T1-20260929-030325` (events sha256 d122e0c0…, read-only).
T1-2 에는 퀘스트 18 보고·20/21 수락·4010003 상점 원본 없음 (T1-2 는 다른 캐릭터 1509, 퀘스트 3574/17/93/18 수락 등) → **T1-1 단일 표본**.
추출: `tools/local_server/extract_t1_quest.py` → `fixtures/T1-quest.json` (T1-1 의 모든 수락/보고/서비스 쌍 11개 원본 바이트, 이번 단계 enabled = 4개).
진행 순서 (사용자 지시): 수락 → 클라 검증 → 보고 → 클라 검증 → 상점 → 클라 검증.

## 1. 원본 요청/응답 쌍 (T1-1)

| 기능 | 요청 (원본 bytes) | 응답 (원본 bytes) | 지연 | 대화 NPC |
|---|---|---|---|---|
| 퀘스트 20 수락 | `PqQuestAccept` 12 B `09e73f62 14000000 00000000` | `PrQuestAccept` 52 B `c8795b6f 14000000 00000000 00000000 000000000000000000000000040000 00 01000000 03 9601 09 90cfc40d ffd10200 00000000` | +296 ms | 0x70102000 (4010004, 258) |
| 퀘스트 21 수락 | `PqQuestAccept` 12 B `09e73f62 15000000 00000000` | `PrQuestAccept` 32 B `c8795b6f 15000000 00000000 00000000 000…(15 B 0) 00` | +425 ms | 0x70102001 (4010003, 258) |
| 퀘스트 18 보고 | `PqQuestReport` 16 B `754fd244 02101070 12000000 ffffffff` | `PrQuestReport` 77 B `34e2ed510210107012000000000000000000000001000000000000000000804184010000035d020000000000000000000054e23c0002000000015803039301032ddb190c055c3d000000005e1e` | +426 ms | 0x70101002 (4010041, 257) |
| 4010003 상점 | `PuNpcInteractService` 12 B `e3ba514a 01201070 02000000` | `PdInvokeGameService` 28 B `17762604 02000000 01201070 00×20` | +240 ms | 0x70102001 |

(공백 = 가독용, 필드 경계 아님. `000…`/`00×20` 은 0 바이트 생략 표기 — 정확한 바이트는 fixtures/T1-quest.json.)

## 2. 필드 구조 (원본 T1 reader decode, 의미는 확정된 것만)

| 메시지 | 정적 구조 (proto-catalog) | decode 값 | 확정 | UNKNOWN |
|---|---|---|---|---|
| PqQuestAccept `623fe709` | u32, wstr | [20, ""] / [21, ""] | [0] = quest id (CONFIRMED, T1·T2) | [1] wstr (항상 "") |
| PrQuestAccept `6f5b79c8` | u32 u32 u32 b15 u8 + 마스크 조건부 | 20: [20, 0, 0, mask(바이트12=04), 0, **1, 3, 406, 9, 231002000, 184831**] / 21: [21, 0, 0, 0-mask, 0] | [0] = quest id. 20 의 조건부 부분에 item 231002000 과 슬롯 406 (T1-1 이후 PuCharActivity_UseItem[231002000] → PqInvenUse[406] 로 사용 — 지급 LIKELY) | [1] [2], 마스크 비트 의미, 1/3/9/184831 |
| PqQuestReport `44d24f75` | b12 | [npc 0x70101002, 18, −1] | [0] npc 인스턴스 (T1), [1] quest id | [2] = −1 (T2 에선 보상 선택 번호 LIKELY) |
| PrQuestReport `51ede234` | u32 u32 u32 u32 b15 u8 + 조건부 | [0x70101002, 18, 0, 0, mask 01…80 41 84 01 00, 0, 3, 605, 0, 0, 3990100, 2, 1, 120, 3, 403, 3, **203021101**, 5, 1980, 0, 0, 0, 0, 990] | [0] npc, [1] quest id, 203021101 = QuestTable 18 b37 보상 (t1-coverage) | 나머지 전부 (레벨 3·경험치 등으로 보이는 값 있으나 필드 미확정) |
| PuNpcInteractService `4a51bae3` | u64 | [npc 0x70102001, 서비스 02] | 02 = 상점 (T2 PdUiOpen 로 확인) | – |
| PdInvokeGameService `04267617` | b24 | [02, 0x70102001, 0, 0, 0, 0] | [0] 서비스, [1] npc | 이후 16 B (T2 는 float x,y,z + 0, **T1 은 전부 0**) |

응답과 같은 창에 온 다른 S2C (재생하지 않음, 관계 UNKNOWN):
- 보고 18: +1354 ms PdAchvUpdateMission ×7, +1386 ms PdStatArchive [899, 347, 95], +1420 ms PdNpcInteractAction 에코 3건 (Action 에코 지연).
- 수락 20: +235 ms PdStatArchive [899, 347, 91] (응답보다 앞, MP 값만 변화 — 자연 회복 LIKELY, 미확정).
- 상점: 서비스 뒤 클라 Action 3건 (1274 [0,00], 1275 [npc,00], 1297 [0,00]) → 에코 **1건** [npc, 899, 00] 만. 어느 Action 의 에코인지 UNKNOWN.

## 3. localhost 요청과의 차이 (logs/ep-20260929-231817.log)
| 요청 | localhost payload | T1-1 payload | 차이 |
|---|---|---|---|
| PqQuestReport | `02 10 10 70 12 00 00 00 ff ff ff ff` | 동일 | 없음 (바이트 동일) |
| PqQuestAccept 20 | `14 00 00 00 00 00 00 00` | 동일 | 없음 |
| PqQuestAccept 21 | `15 00 00 00 00 00 00 00` | 동일 | 없음 |
| PuNpcInteractService | `01 20 10 70 02 00 00 00` | 동일 | 없음 |
상황 차이 (CONFIRMED): T1-1 은 18 보고 → 19 수락 → 19 보고 → **20 수락** → 20 보고 → 22 수락 → 22 보고 → **21 수락** → 상점 순서.
localhost 는 캐릭터 상태가 T1-1 세션 시작 시점 (PrChaSelect 원본) 이라 19/22 없이 20·21 을 바로 요청함 → 응답은 T1-1 시점 상태의 결과 (예: 20 의 슬롯 406 지급) 를 그대로 재생하는 것.

## 4. 구현 (tools/local_server/)
| 파일 | 내용 |
|---|---|
| `extract_t1_quest.py` (신규) | T1-1 요청 → 응답 쌍 추출 (수락: [0] quest 일치 PrQuestAccept, 보고: [1] quest 일치 PrQuestReport, 서비스: 다음 PdInvokeGameService), 대화 NPC·캡처 플레이어 id(899)·동반 S2C 기록 |
| `fixtures/T1-quest.json` (신규) | 쌍 11개, enabled: accept 20·21, report 18, service 0x70102001 |
| `profile_t1.py` | `quest_answer(kind, request, dialog_npc)` — 캐릭터 = 캡처 캐릭터, 요청 바이트 = T1-1 원본, 대화 NPC = T1-1 당시 NPC, enabled 일 때만 원본 응답 |
| `ep_server.py` | **1단계: `on_PqQuestAccept` 만** (보고·상점 처리기는 다음 단계) |
| `ep_selftest.py` | 응답 4종 원본 reader 정확 소비, 루프백: 다른 NPC 대화 중 20 → 무응답 / Hello 0x70102000 + 20 → 원본 52 B / Hello 0x70102001 + 21 → 원본 32 B / 19 (관측·비활성) → 무응답 |

## 5. 1단계 실제 클라 검증 (2026-09-30 11:44, logs/ep-20260930-114412.log) + 성공/실패 차이 분석
사용자 보고: 20 수락 성공, 21 수락 성공, "나머지 퀘스트 1개 수락 실패", 상점 안 열림.

### 5.1 로그 사실 (CONFIRMED)
| 시각 | NPC (대화) | 창 코드 (Action 바이트4) | 퀘스트 요청 | 서버 |
|---|---|---|---|---|
| 35.8–40.9, 42.6–44.8 | 0x70101002 (4010041, 257) ×2 | 04 → **06** ×3 | **PqQuestReport** `02101070 12000000 ffffffff` ×2 | 처리기 없음 → 무응답 |
| 68.9–71.5 | 0x70102000 (4010004) | 04 → 05 ×4 | PqQuestAccept [20] | 원본 PrQuestAccept 52 B |
| 79.5, 83.9 | – | – | PuCharActivity_UseItem → **PqInvenUse [406]** ×2 | 처리기 없음 |
| 131.0–133.1 | 0x70102001 (4010003) | 04 → 05 ×3 | PqQuestAccept [21] | 원본 PrQuestAccept 32 B |
| 135.8, 140.0 | 0x70102001 | 04 | PuNpcInteractService `01201070 02000000` ×2 | 처리기 없음 → 무응답 |
- 세션 전체 PqQuestAccept = **2건 (20, 21) 뿐**. 세 번째 PqQuestAccept 는 서버에 도착하지 않았다.
- 실패한 "세 번째 퀘스트" = 4010041 대화: 창 코드 06 (T1·T2 에서 06 → PqQuestReport, 5/5) 이고 클라가 보낸 것은 **퀘스트 18 보고** 요청. 수락이 아님.
  원인 = 2단계 (보고) 처리기 미구현. 원본 응답은 fixture 에 이미 있음 (enabled). 새 값 불필요.
- 수락 20 뒤 클라가 PqInvenUse[406] 을 보냄 → PrQuestAccept 20 의 조건부 부분 (슬롯 406, item 231002000) 이 클라 인벤토리에 반영됨 (CONFIRMED, 간접). T1-1 은 이것에 PrInvenUse 34 B + PdQuestUpdateMission(20) 으로 응답 — 범위 밖, 미구현.

### 5.2 성공 20/21 vs 실패 (18 보고) vs T1-1 의 다른 수락
| 항목 | 20 수락 (성공) | 21 수락 (성공) | 18 보고 (실패) | 19/22/23 수락 (T1-1, disabled) |
|---|---|---|---|---|
| 요청 클래스 | PqQuestAccept | PqQuestAccept | **PqQuestReport** | PqQuestAccept |
| NPC | 0x70102000 | 0x70102001 | 0x70101002 | 19: 0x70101002, 22: 0x70102000, 23: 0x70102001 |
| 요청 payload | `14000000 00000000` | `15000000 00000000` | `02101070 12000000 ffffffff` | [q, ""] |
| localhost 도착 | O | O | O (×2) | **요청 없음** |
| localhost 응답 | 원본 52 B | 원본 32 B | **없음 (처리기 없음)** | – |
| 원본 응답 길이 | 52 B | 32 B | 77 B | 32 B (모두 마스크 0) |
| 응답 필드 | [20,0,0, 마스크 바이트12=04, 0, 1,3,406,9,231002000,184831] | [21,0,0, 0,0] | [npc,18,0,0, 마스크, 0, …, 203021101, …] | [q,0,0,0,0] |
| T1-1 응답 직후 S2C | PdStatArchive(+235, 응답 앞), 에코 | 에코, (재 Hello) | PdAchvUpdateMission ×7 (+1354), PdStatArchive (+1386), 에코 ×3 (+1420) | 에코 |
- 선행조건 값: 응답 안에 선행조건/상태로 해석할 수 있는 필드는 확인되지 않음 (UNKNOWN). 20 과 21 의 차이는 마스크 조건부 부분 (아이템 지급) 유무뿐.
- T1-1 순서상 19 수락은 18 보고 **뒤**에 같은 NPC 에서 나왔다. localhost 클라는 18 보고가 끝나지 않아 19 를 요청하지 않음 → 19 를 enabled 로 바꿔도 이번 실패는 해결되지 않음 (요청 자체가 없음).
  18 보고가 성공한 뒤 클라가 PqQuestAccept[19] 를 보내면 그때 원본 19 응답 활성화 여부를 판단.

### 5.3 상점
- 수신: PuNpcInteractService ×2, payload `01201070 02000000` = T1-1 과 바이트 동일 (CONFIRMED). 대화 NPC = 0x70102001 (T1-1 과 같음).
- localhost 전송: PdInvokeGameService **보내지 않음** (처리기 없음 — 3단계). → 상점 안 열림은 예상된 결과.
- 응답 없이 클라 후속: +2.7 s / +0.6 s 에 Action [0, 00] (localhost 는 에코함), 이후 재 Hello.
- T1-1 PdInvokeGameService 이후 (CONFIRMED):
  ```
  338810 C Service [0x70102001, 02]
  339050 S PdInvokeGameService 28 B [02, 0x70102001, 0×16]   (+240)
  339051 C Action [0, 00]
  339053 C Action [0x70102001, 00]
  339290 S PdNpcInteractAction [0x70102001, 899, 00]          (+480, 에코 1건)
  343973 C PqShopBuy → 344291 S PrShopBuy 46 B
  346430 C PqShopSell → 346701 S PrShopSell 50 B
  348291 C Action [0, 00]                                      (에코 없음)
  ```
- 에코 재확인: 서비스 뒤 Action 3건 중 에코 1건. 1274 [0,00] 과 1275 [npc,00] 의 에코는 **바이트가 동일** ([npc, 899, 00]) → 어느 Action 의 에코인지 캡처로 구별 불가 (UNKNOWN). 확정 사실은 "서비스 뒤 에코 바이트 1건, 닫기 Action 무에코" 라는 출력뿐.
  상점 밖 T1-1 대화에서는 Action[0,00] 포함 모든 Action 이 에코됨 (71/71) — 상점 창만 예외.
- 현재 localhost 에코 규칙을 그대로 두면 상점 창에서 에코 3건 (T1 은 1건) → T1 원본과 다른 출력.

## 6. 최소 변경 제안 (미적용)
1. 2단계: `on_PqQuestReport` — `quest_answer('report', …)` 로 원본 PrQuestReport 77 B 재생 (fixture 기존, 새 값 없음). 동반 S2C (업적·스탯) 는 재생 안 함.
2. 3단계: `on_PuNpcInteractService` — 원본 PdInvokeGameService 28 B 재생.
   에코는 늘리지 않는다. 선택지 (사용자 결정):
   (a) 에코 규칙 무변경 — PdInvokeGameService 만으로 상점이 열리는지 먼저 검증 (출력은 T1 보다 에코 2건 많음)
   (b) 서비스 뒤 다음 Hello 전까지 에코를 끄고 T1 원본 에코 바이트 1건만 재생 — T1 출력과 같아지지만 "어느 Action 에 대응하는지" 는 여전히 UNKNOWN
3. 19 수락 활성화, PqInvenUse[406] (PrInvenUse + PdQuestUpdateMission) 는 이번 범위 밖 — 해당 요청이 실제로 도착한 뒤 별도 판단.

## 7. 결과 표
| 기능 | 요청 수신 | 서버 응답 | 클라이언트 결과 |
|---|---|---|---|
| 퀘스트 20 수락 | CONFIRMED | CONFIRMED (원본 52 B) | CONFIRMED 수락 [USER_OBSERVED] + 슬롯 406 아이템 사용 요청 발생 |
| 퀘스트 21 수락 | CONFIRMED | CONFIRMED (원본 32 B) | CONFIRMED 수락 [USER_OBSERVED] |
| 퀘스트 18 보고 ("실패한 퀘스트") | CONFIRMED ×2 | 없음 (미구현) | 진행 안 됨 |
| 4010003 상점 | CONFIRMED ×2 (payload 동일) | 없음 (미구현) | 안 열림 |

## 8. 2·3단계 이후 실제 검증 (2026-09-30 12:04–12:16)
| 기능 | 요청 수신 | 서버 응답 | 클라이언트 결과 |
|---|---|---|---|
| 퀘스트 18 보고 | CONFIRMED (payload = T1-1) | CONFIRMED 원본 PrQuestReport 77 B | CONFIRMED 보상·경험치 반영 [USER_OBSERVED] |
| 퀘스트 19 수락 (보고 직후 창 05) | CONFIRMED (payload = T1-1) | CONFIRMED 원본 32 B (enabled 로 전환) | CONFIRMED 수락 [USER_OBSERVED] |
| 4010003 상점 진입 | CONFIRMED | CONFIRMED 원본 PdInvokeGameService 28 B (에코 규칙 무변경) | CONFIRMED 상점 UI 열림 |
| 퀘스트 아이템 사용 (슬롯 406) | CONFIRMED | CONFIRMED 원본 PrInvenUse 34 B | CONFIRMED (이후 구매가 406 에 들어감) |
| 구매 203010001 ×5 (200) | CONFIRMED | CONFIRMED 원본 PrShopBuy 46 B | CONFIRMED 구매·돈 감소 |
| 판매 슬롯 406 ×5 | CONFIRMED | CONFIRMED 원본 PrShopSell 50 B | CONFIRMED 판매·돈 증가 |
| 다른 아이템 구매 (203020001) / 판매 (슬롯 1001) | CONFIRMED | 없음 (T1-1 원본 없음, 의도) | 안 됨 |
| 되사기 PqShopRebuy [0] | CONFIRMED ×5 | 없음 (모든 캡처에 원본 0건) | 안 됨 — UNKNOWN |
| 259 NPC 상점 | Hello 만 도착 | 없음 (대화 Response 원본 없음) | 대화도 안 열림 |
동반 패킷 미전송 유지: 보고 18 의 업적·스탯, PrInvenUse 옆 PdQuestUpdateMission(20)·PdStatArchive.
보고 18 이후 PqSchoolSkillLearn 도착 (범위 밖, 미처리).

## 9. 다음에 필요한 T1 실서버 캡처 (제안)
1. 상점 판매 → 되사기 (PqShopRebuy → PrShopRebuy 원본)
2. 같은 상점에서 다른 아이템·수량 구매 / 다른 슬롯 판매 (PqShopBuy·PqShopSell 필드 [2]/[3] 비교용)
3. 259 NPC 대화 + 상점 (Response·PdInvokeGameService 원본)
4. (선택) 퀘스트 아이템 사용의 PdQuestUpdateMission 과 퀘스트 20 보고
