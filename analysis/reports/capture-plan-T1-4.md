# T1-4 실서버 캡처 계획 — 상점 되사기 / 구매·판매 변형 / 259 NPC (2026-09-30, 계획만)

> **[지난 기록]** 끝난 캡처의 계획서다. 세션 목록은 [net/sessions.md](../net/sessions.md).

목적: localhost 에서 **원본이 없어 멈춘 기능**의 T1 실서버 원본 요청·응답 확보. 추측 구현 대신 원본 재생 범위를 넓히기 위한 캡처.
근거: `analysis/reports/t1-quest-shop.md` 8·9장, WORK.md 2026-09-30 12:16.
원칙 (기존과 동일): read-only (주입·변조 없음), GameClient/Data/GameDb 무수정, 기존 T1-1/T1-2/T1-3 세션 폴더 덮어쓰기 금지 (새 폴더 자동 생성), localhost 서버와 동시 실행 금지.

## 1. 확보 대상과 현재 공백
| # | 기능 | localhost 현재 상태 (CONFIRMED) | 없는 원본 | 우선 |
|---|---|---|---|---|
| A | 되사기 | 클라가 `PqShopRebuy` 653a91dc [u32 0] 전송, 무응답 | PqShopRebuy→**PrShopRebuy** (전 캡처 0건) | 필수 |
| B | 구매 변형 | 203010001 ×5 (200) 만 응답. 203020001 요청 [npc, 203020001, **2**, **1**, 120] 무응답 | 다른 아이템·수량·[2] 값의 PqShopBuy→PrShopBuy | 필수 |
| C | 판매 변형 | 슬롯 406 ×5 만 응답. 슬롯 1001 ×1 무응답 | 다른 슬롯·수량의 PqShopSell→PrShopSell | 필수 |
| D | 259 NPC | 12명 Hello 무응답 (대화 안 열림). 사용자가 상점으로 시도: 0x70103001 (4010018), 08 (4010037), 09 (4010019), 0A (4010042) | PdNpcInteractResponse, PuNpcInteractService→PdInvokeGameService (259) | 필수 |
| E | 퀘스트 20 진행·보고 | 아이템 사용 PrInvenUse 만 재생 (PdQuestUpdateMission 미전송) | (T1-1 에 원본 있음 — 이번엔 **관계 확인용** 재관측) | 선택 |
| F | 259 출구 포털 0x7010300D | 무응답 | PuEnterPortal→PdChaMoveZone | 선택 |

## 2. 캐릭터 조건 — 중요
- localhost 는 **T1-1 캐릭터 (id 899)** 를 재생한다. 응답에는 인벤토리 슬롯·수량·돈이 들어 있어 **같은 캐릭터 캡처가 가장 재사용하기 쉽다**.
  T1-1 계정/캐릭터로 접속 가능하면 그 캐릭터를 쓴다 (T1-2/T1-3 캐릭터 1509 도 가능하나 슬롯 상태가 달라 재생 조건이 늘어남).
- 되사기·판매는 판매할 아이템이 있어야 하므로 **B(구매) → C(판매) → A(되사기)** 순서.
- 돈이 부족하면 싼 물약류만 산다. 행동마다 결과(인벤토리 슬롯 위치, 수량, 돈)를 사용자 메모로 남긴다 — 슬롯 번호 해석의 근거가 된다.

## 3. 실행 (관리자 터미널, F:\dev\EverPlanet)
```
python tools/nettrace.py run --set T1 --launcher EverPlanet_Free_Server\PlayEverPlanet.exe
```
mark 는 다른 터미널 또는 이 Claude 세션에서: `! python tools/nettrace.py mark "텍스트"`
(T1-2 에서 mark 가 `!` 없이 입력되어 누락된 적 있음 → 각 mark 뒤 `marked in …` 출력 확인.)
행동 사이 **최소 3 s** 대기 (요청·응답 구간 분리). 종료: 게임 종료 → nettrace Ctrl+C.

## 4. 시나리오 (한 세션, mark 순서)
| 단계 | mark | 행동 | 기대 패킷 (확인할 것) |
|---|---|---|---|
| 0 | `T1-4 시작` | 로그인 → 맵 258 도착 | (진입 흐름, 이미 확보) |
| B1 | `B1 4010003 상점 열기` | 4010003 대화 → 상점 | Hello/Response, Service[02]→PdInvokeGameService |
| B2 | `B2 구매 203010001 x1` | 같은 물약 **1개** 구매 | PqShopBuy [2]/[3]/[4] 가 수량 1 에서 어떻게 변하는지 |
| B3 | `B3 구매 203020001 x1` | localhost 에서 실패한 아이템 (203020001) 1개 구매 | [2]=2 가 이 아이템에서 원본에서도 나오는지 |
| B4 | `B4 구매 다른 아이템` | 상점의 다른 아이템 1종 구매 (무기/방어구 등 가능하면) | 아이템 종류별 PrShopBuy 형태 |
| B5 | `B5 구매 겹치기` | B2 와 같은 아이템 1개 더 (같은 슬롯 합쳐지는지) | PrShopBuy 슬롯·수량 필드 |
| C1 | `C1 판매 1개` | B2/B5 물약 스택에서 **1개만** 판매 | PqShopSell [슬롯, 1] |
| C2 | `C2 판매 전체` | 남은 스택 전부 판매 | PqShopSell [슬롯, n] |
| C3 | `C3 판매 장비` | B4 아이템 판매 (슬롯 번호 기록) | 1001 같은 다른 탭 슬롯 여부 |
| A1 | `A1 되사기 1번째` | 되사기 목록 첫 항목 되사기 | **PqShopRebuy [0] → PrShopRebuy** |
| A2 | `A2 되사기 2번째` | 목록에 남은 항목 하나 더 되사기 (가능하면 첫 항목 아닌 것) | PqShopRebuy [n] 값 변화 → 목록 번호 여부 |
| A3 | `A3 상점 닫기` | 상점 창 닫기 | 닫기 Action 에코 여부 (에코 1건 문제 재확인) |
| D0 | `D0 259 이동` | 258 → 259 포털 (0x70102021) | (이미 확보) |
| D1… | `D1 <NPC id> 대화` | 259 NPC 12명 각각 대화 (0x70103000~0B), 선택지 한 번씩 열고 닫기 | NPC별 PdNpcInteractResponse |
| D-shop | `D 상점 <NPC id>` | 상점 메뉴가 있는 259 NPC: 상점 열기 → 1개 구매 → 판매 | 259 PdInvokeGameService, PrShopBuy/Sell |
| F1 (선택) | `F1 259 출구 포털` | 0x7010300D 포털 진입 | PdChaMoveZone |
| E1 (선택) | `E1 퀘스트20 아이템 사용` | 퀘스트 20 진행 중이면 아이템 사용 → 보고 | PrInvenUse + PdQuestUpdateMission 관계 |
| 끝 | `T1-4 종료` | 캐릭터 선택으로 나가기 → 종료 | |

## 5. 캡처 후 처리 (Claude, 새 캡처 파일은 수정하지 않음)
1. `python tools/nettrace.py decode analysis/net/T1-<time>` → decoded.jsonl, `net_analyze.py` → report.md
2. events.jsonl sha256 기록 (T1-1/T1-2/T1-3 sha256 도 재확인·불변)
3. mark 구간별 요청→응답 쌍 추출 → `analysis/reports/t1-4-shop-npc.md`
   - PqShopBuy/Sell/Rebuy 필드 비교표 (값이 바뀐 필드만 의미 후보, 한 번만 관측된 것은 UNKNOWN 유지)
   - 259 NPC 별 Response 원본
4. fixture 반영은 **별도 승인 후**: extract_t1_quest.py / extract_t1_npc.py 에 T1-4 를 추가 소스로 (T1-1 우선 유지), 새 쌍도 "요청 바이트 정확 일치 → 원본 응답" 방식.
   다른 캐릭터로 캡처한 경우 플레이어 id·슬롯 차이를 먼저 보고하고 재생 조건을 따로 정한다.

## 6. 성공 기준
- A: PrShopRebuy 원본 ≥1, 가능하면 [0] 값이 다른 요청 2건
- B/C: 수량·아이템·슬롯이 서로 다른 구매 ≥3, 판매 ≥2
- D: 259 NPC Response ≥ 사용자가 상점으로 시도한 4명 (0x70103001/08/09/0A), 259 상점 1곳 이상 열기
- 기존 기능 재관측 (로그인·포털·채팅·NPC 대화) 은 부수적 — 필요 없음

## 7. 위험·주의
- 실서버 상 실제 돈·아이템이 소모됨 (싼 아이템 위주).
- 되사기 목록은 상점 창을 닫거나 맵 이동 시 초기화될 수 있음 (UNKNOWN) → A 는 C 직후 같은 상점 창에서.
- 다른 플레이어 채팅·이동 패킷이 섞일 수 있음 — 분석 시 플레이어 id 로 분리.
- 캡처에는 계정·캐릭터명 등 민감값이 있음 → events/decoded 는 로컬 전용, 보고서는 마스킹.
