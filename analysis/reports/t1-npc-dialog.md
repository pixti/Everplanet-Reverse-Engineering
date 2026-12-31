# T1 NPC 대화 localhost 복원 (2026-09-29 23:18)

## 1. 근거 (T1 실서버, read-only 캡처)
- T1-1 `analysis/net/T1-20260929-030325`: Hello 9 (NPC 0x70101002, 0x70102000, 0x70102001), Response 9, Action 73, PdNpcInteractAction 71.
- T1-2 `analysis/net/T1-20260929-221218`: Hello 6 (0x70101000, 0x70101001, 0x70101002, 0x70102002), Response 6, Action 49, PdNpcInteractAction 100 (본인 41 + 다른 플레이어 1506 의 59).
- T1-3: NPC 대화 없음.
관측 규칙 (CONFIRMED):
- Hello[npc inst] → PdNpcInteractResponse (218~368 ms). 같은 NPC 의 Response 는 세션 안에서 반복해도 바이트 동일. Response 안에 플레이어 id 없음.
- 세션 간 차이: 0x70101002 만 T1-1 vs T1-2 에서 오프셋 12–15 (필드 [2]: T1-1 0 / T2-2 −1) 다름 — 의미 UNKNOWN.
- PdNpcInteractAction 16 B = [u32 대화 NPC][u32 플레이어 id][Action 페이로드 4..7 바이트 그대로] — 대화 NPC 가 있는 동안의 **모든** Action 을 순서대로 에코 (T1-1 71/71, T1-2 41/41 빌더 재생성 == 원본).
  Action 의 NPC 부분이 0 이어도 에코에는 대화 NPC. 에코되지 않은 Action = 첫 Hello 이전 (T1-2 8건), 상점 서비스 창 중 (T1-1 2건).
- T1 클라 Action 바이트 5–7 은 항상 0 (T1-1 73, T1-2 49).

## 2. 구현 (tools/local_server/)
| 파일 | 내용 |
|---|---|
| `extract_t1_npc.py` (신규) | T1-1·T1-2 events 에서 NPC 별 원본 Response 추출 → `fixtures/T1-npc.json` (T1-1 우선, 다른 세션 변형은 variants 로 기록) |
| `fixtures/T1-npc.json` (신규) | 0x70101000 (4010001, T1-2 228 B), 0x70101001 (4010002, T1-2 172 B), 0x70101002 (4010041, T1-1 372 B; T1-2 변형 [2]), 0x70102000 (4010004, T1-1 304 B), 0x70102001 (4010003, T1-1 416 B), 0x70102002 (4010032, T1-2 220 B) |
| `messages.py` (추가만) | `pd_npc_interact_action(npc, player, action_code4)` |
| `profile_t1.py` | `npc_response(inst)` |
| `ep_server.py` | `on_PuNpcInteractHello` (원본 Response, 없으면 로그만), `on_PuNpcInteractAction` (대화 NPC 가 있을 때만 에코) |
| `ep_selftest.py` | Response 6종 원본 reader 소비, 에코 112건 빌더 재생성 == 원본, 루프백 (Hello 전 Action 무에코 → Hello → 원본 Response → Action 7 → 에코 7) |
선택지 해석·퀘스트·상점·서비스는 구현하지 않음.

## 3. 실제 T1 클라 검증 (logs/ep-20260929-231817.log, 사용자 관찰)
| NPC | Hello | 서버 | 클라 이후 요청 | 결과 |
|---|---|---|---|---|
| 0x70101002 (4010041, 257) ×3 | 도착 | T1-1 Response 372 B | Action 04,00,04,00,06,06,06 → **PqQuestReport [npc, quest 18, −1]** (미처리) | 대화창·대사 표시 [USER_OBSERVED], 보고 진행 안 됨 |
| 0x70102000 (4010004, 258) ×2 | 도착 | T1-1 Response 304 B | Action 04,00,05,00,05,05,05 → **PqQuestAccept [20, ""]** (미처리) | 대화 표시, 수락 안 됨 |
| 0x70102001 (4010003, 258, 상인·퀘스트) ×2 | 도착 | T1-1 Response 416 B | ① Action …05 → **PqQuestAccept [21, ""]** (미처리) ② **PuNpcInteractService [0x70102001, 02]** (미처리) | 대화 표시, 수락·상점 안 됨 |
| 259 NPC 12명 (0x70103000–0x7010300B) | 도착 14회 | **캡처 Response 없음 → 무응답** | – | 대화 안 열림 (길드 게시판 등) |
| 0x70101000 / 0x70101001 | 이번 실행에서 클릭 없음 | – | – | 미검증 |
- 에코 37건 전송 (대화 중 Action 전부).
- 이번 클라 요청은 T1-1 실서버의 같은 NPC·같은 퀘스트 요청과 동일: T1-1 도 0x70101002 에서 PqQuestReport[18], 0x70102000 에서 PqQuestAccept[20], 0x70102001 에서 PqQuestAccept[21]·PuNpcInteractService[02] (재생 캐릭터가 T1-1 캐릭터이기 때문).

## 4. UNKNOWN
- Response 필드 [2] (0 / −1), 그 외 대사 이후 필드 의미.
- Action 코드 04/05/06/00 의 정확한 의미 (T1·T2 관측상 04 대화창, 05 수락 창, 06 보고 창 — LIKELY) 와 에코가 클라에 필요한지 (T2 서버는 에코 없음).
- 259 NPC 12명의 Response (T1 캡처 없음).
