# T1-2 실서버 캡처: 258 → 257 포털 + 채팅 조사 (2026-09-29 22:12) — 분석만

세션 **T1-2** = `analysis/net/T1-20260929-221218` (T1 = EverPlanet_Free_Server, `nettrace.py run --set T1 --launcher …PlayEverPlanet.exe`, UAC, read-only, 주입·변조 없음).
- 2975 pkt (C2S 479 / S2C 2496), 정상 end. decode 2973/2975 (실패 2 = PqChangeQuickSlot / PrChangeQuickSlot, 에뮬 한계 — 기존과 같은 계열).
- events sha256 = `analysis/net/.T1-20260929-221218.events.sha256` (83dd73d3…4d5d), decode 전후 동일. T1-1 원본 sha256 도 변동 없음.
- 원본 바이트 사본 (포털·채팅 30 패킷, 로컬 전용): `analysis/net/T1-2-portal-chat-raw.json`.
- mark: "257->258 포털", "258->257 포털" 2개만 기록 (나머지는 `!` 없이 입력되어 미기록) → 구간은 패킷 순서로 판단.
- 사용자 행동: 새 캐릭터 생성 (PqChaCreate 71 B → PrChaCreate 125 B), 캐릭터 id **1509** (PrChaCreate·PdChaMoveZone·PdChaSay 에 같은 값). `/test` 채팅은 **하지 않음** (사용자 확인).
localhost 코드·fixture·T1-1 raw 는 수정하지 않음.

## 1. T1 258 → 257 (CONFIRMED, 2회)
| 항목 | 값 |
|---|---|
| Portal instance | **0x70102020** (1880104992) — 맵 258 스냅샷의 첫 PdPortalAppear, 위치 (70.79, 10.11, -3.25) |
| PuEnterPortal | 8 B = [hash 486…][u32 0x70102020] (t 243720, 252977) |
| PdChaMoveZone | **73 B**, 요청 뒤 239 ms / 388 ms |
| Destination map | **257** (u32 at +20) |
| Destination position | **(88.16, 400.33, -0.90)** (b12 float×3) — 두 번 모두 동일 |
| zoneKey | `01000000 01010000 00000000 00000000` = (1, 0x101, 0, 0) |
| player ID | 1509 (T1-2 새 캐릭터) |
| 기타 필드 | [2] = 1732945531 (T1-2 에서 257·258 공통, T1-1 은 1659967843 — 세션별 값, 의미 UNKNOWN), [4] 0, [6] -1, [7] 0, **[8] 0 → wstr "" ×2 포함 (73 B)**, 뒤 u8 0 ×5 |
| PuChaMoveZoneAck | 20 B, zoneKey 그대로 반송 (1, 0x101) |
| 257 초기화 | PdNpcAppear×3 (0x70101000 4010001 / 001 4010002 / 002 4010041) → PdPortalAppear (0x7010101E) → PdReactorAppear (0x7010101F, 15010002) → PcMonsterAppear×25/×24 (0x70101003~, 3010001) → PdItemAppear×8/×11 → PdChaAppear×3 → PdChangeLevel×2 → PdStatArchive → PrAchvInit |

필드 차이 (원본 바이트 비교):
- T1-2 257→258 vs 258→257: 오프셋 8 (zoneKey 맵 바이트), 20 (맵 id), 36–47 (위치) 만 다름 — 구조 동일.
- T1-1 257→258 vs T1-2 257→258: 오프셋 24–29 ([2] 세션값, 플레이어 id) 만 다름 — **도착 위치는 세션이 달라도 같음** (CONFIRMED).
- 최초 진입 (62 B, [8]=1, wstr 없음) 과 포털 진입 (73 B, [8]=0, wstr 2개) 은 T1-1 과 같은 차이.

도착 위치 vs 목적지 쪽 포털 위치:
| 이동 | 도착 위치 | 목적지 맵의 포털 | 차이 |
|---|---|---|---|
| 257 → 258 (0x7010101E) | (70.79, 12.11, -3.25) | 0x70102020 (70.79, 10.11, -3.25) | y +2 |
| 258 → 257 (0x70102020) | (88.16, 400.33, -0.90) | 0x7010101E (88.16, 402.33, -0.90) | y −2 |
| 258 → 259 (0x70102021) | (53.08, 14.09, -2.96) | 0x7010300C (53.08, 12.09, -2.96) | y +2 |
→ [CONFIRMED] 도착 = 짝 포털 근처 (값은 캡처로 확정). [UNKNOWN] 오프셋 방향 규칙 (±2 의 결정 방식).

## 2. 추가 확보: 0x70102021 → 259 (CONFIRMED, 1회)
- 355681 PuEnterPortal [0x70102021] → 356150 PdChaMoveZone 73 B: zoneKey (1, 0x103), **맵 259** (MapDb n1:3 "Working Camp", town), 위치 (53.08, 14.09, -2.96), [2] = 1734071109 (257·258 과 다름).
- 259 초기화: PdNpcAppear ×12 (0x70103000~, 4010033 등), PdPortalAppear ×2 (0x7010300C, 0x7010300D), PdReactorAppear ×1 (15010002), 몬스터 없음.
- 기존 UNKNOWN "0x70102021 의 목적지" → **259 로 확정**.

## 3. 257 초기화 비교 (최초 vs 재진입, T1-1 vs T1-2)
| | T1-1 최초 257 | T1-2 최초 257 | T1-2 258→257 #1 | #2 |
|---|---|---|---|---|
| NPC (inst·id) | 3 (0x70101000–002) | 같음 | 같음 | 같음 |
| 포털 / 리액터 | 0x7010101E / 0x7010101F | 같음 | 같음 | 같음 |
| 몬스터 | 27 | 26 | 25 | 24 (라이브 상태 — 처치된 개체 빠짐) |
| PdItemAppear (바닥 아이템) | 0 | 4 | 8 | 11 |
| PdChaAppear (다른 플레이어) | 0 | 5 | 3 | 3 |
| 순서 | NPC → 포털 → 리액터 → 몬스터 → PdChangeLevel×2 → (PcZoRemove, 이동) → PrAchvInit | NPC → 포털 → 리액터 → 몬스터 → 아이템 → 플레이어 → PdChangeLevel×2 → (PdStatArchive) → PrAchvInit (T1-2 3회 동일) | | |
- [CONFIRMED] 고정 오브젝트(NPC·포털·리액터)의 inst·종류·순서는 세션·진입 방식과 무관하게 동일. 포털로 들어와도 최초 진입과 같은 초기화 묶음.
- [CONFIRMED] 몬스터·아이템·다른 플레이어 수는 서버의 현재 상태에 따라 달라짐.

## 4. 채팅
| 항목 | 값 | 판정 |
|---|---|---|
| 송신 클래스 | **PuChaSay** (hash `071fd014`) | CONFIRMED (5회) |
| 레이아웃 | [u32 0][wstr ""][wstr 본문] — 정적 레이아웃 `+c:u32 +10:wstr +14:wstr` 와 일치 | CONFIRMED |
| 길이 | 16 + 2×글자 수 (예: 4자 → 24 B, 12자 → 40 B) | CONFIRMED |
| 문자열 인코딩 | wstr = u32 글자 수 + UTF-16LE (한글 포함 문장도 동일) | CONFIRMED |
| [0] u32 0, [1] wstr "" | 일반 채팅에서 항상 0 / 빈 문자열 — 용도 UNKNOWN (귓속말 대상 등은 미관측) | UNKNOWN |
| 서버 응답 | **PdChaSay** (hash `4e45f983`), 요청 뒤 약 215–230 ms, 5/5 | CONFIRMED |
| PdChaSay 레이아웃 | [u32 화자 캐릭터 id 1509][u32 0][wstr 캐릭터 이름 (6자, 값 비공개)][u32 0][wstr 본문 — 요청과 **동일 문자열**] | CONFIRMED (5/5 동일) |
| 브로드캐스트 | 이 캡처에서는 자신의 채팅 에코만 관측. 다른 플레이어의 PdChaSay 는 없음 | 다른 사람 채팅 수신 = UNKNOWN |
| `/test` 송신 | **수행 안 함** (사용자) — 본문에 `/` 가 들어간 채팅 0건 | UNKNOWN |
| `/` 명령어 별도 패킷 | 관측 없음 | UNKNOWN |
| 명령어 처리 흔적 | 없음. 정적 카탈로그에 `PuGmCommand` [wstr], `PdGmCommandMsg` [wstr], `PuGmWarpZone`/`PuGmWarpPos` [u64] 클래스가 **존재함** (클래스 등록만 확인, 클라가 언제 보내는지·서버 처리 여부는 미확인) | 존재만 CONFIRMED, 사용 UNKNOWN |
localhost 관측 참고: 앞선 localhost 실행에서도 채팅 입력 시 PuChaSay 24 B 가 도착했고 서버가 응답하지 않았음 (T1-2 에서 확인된 응답 = PdChaSay).

## 5. 판정 요약
- CONFIRMED: 0x70102020 → 257, 도착 (88.16, 400.33, -0.90), PdChaMoveZone 73 B 구조·zoneKey·Ack, 257 재진입 초기화 구조, 0x70102021 → 259, PuChaSay/PdChaSay 구조와 에코.
- LIKELY: 없음 (이번 결론은 모두 캡처 값).
- UNKNOWN: PdChaMoveZone [2] 의미 (세션·맵 그룹별 값), 도착 오프셋 규칙, PuChaSay [0]/[1] 용도, `/` 명령어 전송 방식, 다른 플레이어 채팅 수신 형식.
- 기존 UNKNOWN 해소: "257 도착 위치" → 확정, "0x70102021 의 목적지" → 259.
