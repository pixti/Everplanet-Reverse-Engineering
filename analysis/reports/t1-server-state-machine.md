# T1 기준 localhost 서버 상태 머신 설계 (2026-09-29) — 분석만, 코드·실행 없음

> **[지난 기록]** Python 서버 시절의 계획 · 조사 문서다. "localhost" 는 옛 Python 서버를 뜻한다. 지금 상태는 [docs/STATUS.md](../../docs/STATUS.md).

기준 자료
- **T1-1 실서버 캡처** `analysis/net/T1-20260929-030325` (EverPlanet_Free_Server 런처·클라, read-only, 1876 pkt, decode 1876/1876). 값은 events.jsonl 원본 평문 hex 와 decoded.jsonl.
- 기존 localhost 실험 W1~W4 (WORK.md 39절 2026-09-29), `analysis/reports/pin2-gate.md`, `world-server-plan.md`, `net-message-schema.md`, T2 비교 (`t2-action-mapping.md`, `t1-coverage.md`).
- 현재 코드 `tools/local_server/` (검토만).
표기: CONFIRMED / LIKELY / UNKNOWN. 계정·캐릭터명·서버 IP·토큰 값은 기록하지 않음 (fixture 는 로컬 전용).
용어: "T1 클라" = EverPlanet_Free_Server\GameClient.exe (기록상 T1 세트 = 이 폴더, GameDb @th). 요청문의 "한국 클라이언트"가 이것과 다른 exe 라면 설계 전제를 다시 확인해야 함.

---

## 0. 먼저 정정할 사실 (T1-1 재검증)

| 기존 기록 | 재검증 결과 | 근거 |
|---|---|---|
| "T1 게임 서버 = 포트 3395" (WORK.md 2026-09-29 T1-1 항목, compare 문서) | **틀림.** 게임 패킷이 오간 연결 6개(login·world×3·game×2)는 **모두 로그인과 같은 IP:3392**. 3395 connect 1건(sock 0x124c, rv=-1)은 게임 패킷이 전혀 없는 별도 소켓 (용도 UNKNOWN) | sock connect dst 포트/IP 비교 (값 비공개), PcFirstMessage 가 온 연결 = 3392 연결뿐 |
| PrWorldSelect / PdChaMoveServer 의 u64 = 별도 서버 주소 | 두 값이 **같은 u64** 이고 풀면 로그인 IP + 포트 3392 + tail 0 — CONFIRMED | u64 LE = ip[4] + u16 port + u16 0 |

→ T1 실서버는 **한 엔드포인트(IP:3392)** 에서 연결마다 첫 요청(PqLogin / PqWorldMoveIn / PuChaEnterServer)과 토큰으로 역할이 갈림. 로컬도 한 포트 + 역할 판정이 T1 과 가장 가까움 (별도 포트도 클라가 PrWorldSelect 주소를 따르므로 가능 — W1 에서 13393 으로 CONFIRMED).

---

## 1. 현재 `tools/local_server/` 검토

| 파일 | 현재 동작 | T1 설계 관점 평가 |
|---|---|---|
| `wire.py` | 클래스 해시, u8~u64/wstr, 평문 프레임 (u32 len + body), Reader | 그대로 재사용 (CONFIRMED: 로그인·월드 연결에서 실제 T1 클라와 동작) |
| `messages.py` | PcFirstMessage(keyA==keyB → K=0), PrSyncTick(epoch ms), PrSyncDateTime[1], **PrLogin = 클라 기본 객체 151 B**(+0x28=0, 계정 wstr 교체, `f28` 실험 옵션), PrWorldList[1,1,"LocalTest",1,**4**,0], PrWorldSelect[0, u64, u8 0] (**T2형 17 B**) | PrLogin·PrWorldList·PrWorldSelect 는 T1 실서버 형태와 다름 (§3) |
| `login_server.py` | 3392, 스레드/연결, 로그인 단계만. 미처리 요청은 로그 | 상태 전이 구조는 재사용 가능. PrLogin/PrWorldSelect 를 T1형으로 바꿔야 함 |
| `world_server.py` | 13393, W1~W4: PcFirstMessage gen, Sync, PrWorldMoveIn / **PrAuthLogin / PrChaList = T2 fixture** 바이트 | 흐름은 맞으나 데이터가 T2 (캐릭터·계정 키 불일치). PrUserPin2Check 선송신 없음. W5 이후 없음 |
| `fixtures/T2-world.json` + `extract_fixtures.py` | T2-0928 월드 구간 원본 바이트 | T1-1 용 fixture 추출이 필요 (같은 스크립트 방식, 세션만 T1-1) |
| `selftest.py`, `world_selftest.py` | 송신 메시지를 원본 T1 reader(Unicorn)로 정확 소비 검증 | 그대로 재사용 — T1 fixture 에도 적용 |
| `loopback_test.py`, `world_replay_test.py` | Python 클라로 캡처 C2S 재생 | T1-1 C2S 로 재생하도록 확장하면 실행 전 검증 가능 |
| `offline_check.py` | 패킷 id ↔ T1/T2 GameDb 존재 확인 | 재사용 |
| `client_probe.py`, `port_listen.py` | 실제 클라 실행 관찰 | 재사용 (실행은 사용자 승인) |
PcFirstMessage 평문(K=0): 로그인·월드 연결에서 실제 T1 클라로 CONFIRMED. 게임 서버 연결은 같은 클래스·리더라 LIKELY.

---

## 2. T1-1 실서버 흐름 (연결별, 확정 순서)

```
[c0 login  3392] S PcFirstMessage → (C PqSyncTick / S PrSyncTick)×8 → C PqSyncDateTime / S PrSyncDateTime
                 → C PqLogin(104) → S PrLogin(1689) → C PqWorldList → S PrWorldList(38) → C PqWorldSelect[1] → S PrWorldSelect(53)
                 → (클라가 연결 종료)
[c1..c3 world 3392] S PcFirstMessage → Sync×8 → SyncDateTime
                 → C PqWorldMoveIn(45)[acct, 1, 32, 토큰A] → S PrWorldMoveIn[0]
                 → C PqAuthLogin(16) → S PrAuthLogin(16) + S PrUserPin2Check(16) (요청 없이, 같은 ms 또는 PqChaList 직후)
                 → C PqChaList → S PrChaList(157)
                 → (사용자) PIN2 등록 / 뒤로가기(PqWorldLeave→PrWorldLeave→PqWorldList…→PqWorldSelect→PrWorldSelect: 같은 연결에서 다시 월드 선택)
                 → C PqUserPin2Check(36) → S PrUserPin2Check(16) → C PqChaSelect(48) → S PrChaSelect(3879) + S PdChaMoveServer(49)
                 → C PqEsaleSearch(39) (응답 없음) → (클라가 연결 종료, 약 0.2 s)
[c4 game   3392] S PcFirstMessage → Sync×8 → SyncDateTime → C PuChaEnterServer(41)[1, 32, 토큰B] → S PdChaMoveZone(62)
                 → C PuNpcMapPosNotify, PuChaMoveZoneAck(20), PqAchvInit, PqEsaleQueryMySales, PuLeaveLog_Login
                 → S PdNpcAppear×3, PdPortalAppear, PdReactorAppear, PdChangeLevel×2, PcZoRemove×2, PrAchvInit, PrEsaleQueryMySales  (약 1.5 s 안)
                 → 플레이 … → C PqChaOut → S PrChaOut → C PqChaList → S PrChaList → PIN2 → PqChaSelect → PrChaSelect + PdChaMoveServer (**게임 연결에서도 캐릭터 목록/선택 처리**)
[c5 game   3392] c4 와 같은 진입.
```
응답 지연: 로그인·월드 요청→응답 약 230~260 ms, PrLogin 526 ms.

---

## 3. 메시지별 분석 (요청 항목)

### 3.1 공통: PcFirstMessage / Sync
| 메시지 | T1 실서버 값 | 로컬 구현 | 필드 판정 |
|---|---|---|---|
| PcFirstMessage (57 B) | [0, 0, **209**, 0, "", keyA, keyB, 32 B 0] — keyA≠keyB (암호화) | **생성**: keyA==keyB=0 → 평문 (로그인·월드 실제 T1 클라 CONFIRMED) | 209 = 국가코드 검사 CONFIRMED(기존 정적 분석), keyA/keyB = 키 CONFIRMED, [0][1][3] UNKNOWN |
| PqSyncTick / PrSyncTick | 연결마다 정확히 8회. T1 값: u64, 상위 32비트가 초당 1000 증가 (서버 ms 틱 LIKELY; PdReactorAppear [9] 값과 같은 크기) | **생성**. T2 는 epoch ms, 로컬 epoch ms 로 T1 클라 통과 (W1 CONFIRMED) | 형식 T1≠T2, 클라 진행에는 무관 CONFIRMED, 의미 LIKELY |
| PqSyncDateTime / PrSyncDateTime (8 B) | u32, 연결마다 증가하는 값 | 고정 [1] 로 T1 클라 통과 (W1 CONFIRMED) | 의미 UNKNOWN |

### 3.2 로그인 서버
| 메시지 | T1 실서버 | T2 | 로컬 현재 | 판정·결정 |
|---|---|---|---|---|
| PqLogin (C, 104 B) | [1, wstr "<ep>…</ep>" 토큰형 문자열, "", u64, u32, u32] | 78 B, 문자열 위치 다름 | 내용 무시하고 수락 | 문자열 = 런처/계정 인증 토큰 LIKELY. 로컬은 검증하지 않음 |
| **PrLogin** (S) | **1689 B, 437 필드**: [0,0,0,0, **acct u32**, 이름 wstr, 12, 31930, **186**(+0x28), acct, 0, 32872, 0, 0, 9, 목록…] | 159 B / 52 필드, +0x28 = 186, [4] = 1 | 클라 기본 객체 151 B (+0x28 = **0**, [4] = 0) | **acct([4])는 이후 PqWorldMoveIn[0]·PqAuthLogin[0:4]·PrUserPin2Check[8:12]·PrChaSelect 에 그대로 쓰임 — CONFIRMED** (T1 실서버·로컬(0)·T2(1) 세 경우 모두 일치). +0x28 = 186 은 T1 실서버도 T2 와 같음 CONFIRMED. 뒤쪽 목록 ~385 필드 UNKNOWN → **T1 캡처 바이트 재생 우선**, acct·이름만 동적 후보 |
| PrWorldList (S, 38 B) | [1, id 1, "EverPlanet", 1, **1**, 0] | [1, 257, "Nova", 1, 1, 1] | [1, 1, "LocalTest", 1, **4**, 0] → 클라 "포화" 표시 | [4] = 혼잡도 LIKELY (T1-0928 캡처 4 + 정원초과 -1 / T1-1 1 + 정상). **1 로 변경 권장** |
| PqWorldSelect (C) | [1] = 월드 id | 큰 값 | [1] | CONFIRMED |
| **PrWorldSelect** (S) | **53 B: [0, u64 주소, 1, 32, 토큰A hex64]** | 17 B: [0, u64, 0] | T2형 17 B | u64 = ip+port+0 CONFIRMED, [2] = 토큰 블록 존재 플래그 LIKELY, 토큰A → 클라가 PqWorldMoveIn 에 그대로 반송 CONFIRMED (3/3). **T1형 우선** (토큰 없는 T2형도 T1 클라가 수락: W1 에서 PqWorldMoveIn 9 B[0,0] 로 진행 — CONFIRMED) |

### 3.3 월드 서버
| 메시지 | T1 실서버 | T2 | 로컬 현재 | 판정·결정 |
|---|---|---|---|---|
| PqWorldMoveIn (C) | 45 B [acct, 1, 32, 토큰A] | 9 B [1, 0] | T1 클라가 [0,0] 9 B 전송 | [0] = PrLogin acct CONFIRMED, 토큰 = PrWorldSelect 토큰 CONFIRMED. 로컬 검증: 토큰 일치 확인 (선택) |
| PrWorldMoveIn (S, 8 B) | [0] | [0] | fixture [0] | result CONFIRMED |
| PqAuthLogin (C, 16 B) | [acct u32][클라 로컬 IPv4][클라 로컬 포트 u16][0 u16] | [1][IP][port] | T1 로컬 [0][127.0.0.1][port] | 구성 CONFIRMED (3회 + 로컬 1회, 포트는 연결마다 다름) |
| **PrAuthLogin** (S, 16 B) | **[01 00 00 00 00 00 00 00 00 00 00 00]** (+c=1, 나머지 0) — 3/3 동일 | 요청 반송형 (T2 클라 IP/포트) | T2 fixture (T2 IP/포트 포함) | **T1 값으로 교체** (IP/포트 불필요 CONFIRMED — 실서버가 0 을 보냄). +c=1 경로 = 정상 경로 (정적 0x5839e0, CONFIRMED) |
| **PrUserPin2Check** (S, 16 B, **요청 없이**) | [0, **186**, acct] (등록 전 첫 입장) → 등록 후 [0, **124**, acct] | 없음 | 없음 | 서버 선송신 CONFIRMED (3/3 입장). 두 번째 u32 와 PIN2 상태의 관계는 §5 (사실만) |
| PqChaList / **PrChaList** (157 B) | [0, 1, **charId 899**, 0, 이름, …, 장비 ref…] (61 필드; 2 캐릭터일 때 274 B) | 133 B | T2 fixture 133 B | charId 899 = 이후 PdChaMoveZone 의 플레이어 인스턴스 CONFIRMED. **T1 fixture 재생** (장비 ref = ItemTable, T1 GameDb 존재 CONFIRMED) |
| PqWorldLeave / PrWorldLeave | [] / [0] | 같음 | 미구현 (로그만) | 뒤로가기 CONFIRMED (사용자 확인). 같은 연결에서 PqWorldList/PqWorldSelect 가 이어짐 → **월드 연결도 PrWorldList/PrWorldSelect 처리 필요** |

### 3.4 캐릭터 선택
| 메시지 | T1 실서버 | T2 | 판정·결정 |
|---|---|---|---|
| PqUserPin2Check (C, 36 B) → PrUserPin2Check (S, 16 B) | [32 B 해시] → [0, 124, acct] (3회 동일) | 없음 | §5. 해시 값은 문서 기록 금지 |
| **PqChaSelect** (C, 48 B) | [u32 X][32 B = PqUserPin2Check 와 같은 해시][클라 IP][포트] | 44 B 페이로드 (T2 도 비슷한 앞 4 B) | X 는 PrChaSelect 안(오프셋 166)에만 나타남, 출처 UNKNOWN. 캐릭터 id(899)는 요청에 없음 → 캐릭터 1명이면 무관. 해시 부분 = PIN2 해시 CONFIRMED(값 동일) |
| **PrChaSelect** (S, 3879 B, 512 필드) | [0, b15 마스크, 0, 1, 1, 31(레벨?), …, 스킬 [2160001,1,…], …, acct(오프셋 3704) …] | 3258 B, 421 필드 (구조 차이 큼) | **T1 fixture 재생** 필수 (필드 대부분 UNKNOWN). 동적 후보: 이름, 레벨, 위치, 인벤토리, 스킬 — 사양 확정 전에는 바꾸지 않음 |
| **PdChaMoveServer** (S, 49 B, PrChaSelect 와 같은 ms) | [u64 주소(=PrWorldSelect 와 같은 값), 1, 32, 토큰B] | **없음** (T2 는 같은 연결에서 PdChaMoveZone) | **T1 방식 필수**: 로컬 게임 서버 주소 + 새 토큰B. 주소 구성 CONFIRMED |
| PqEsaleSearch (C, 39 B) | PdChaMoveServer 뒤 전송, **응답 없이** 연결 종료 | T2 는 PrEsaleSearch 후 PdChaMoveZone | 응답 불필요 CONFIRMED (T1 2/2) |

### 3.5 게임 서버
| 메시지 | T1 실서버 | T2 | 판정·결정 |
|---|---|---|---|
| PcFirstMessage + Sync×8 + SyncDateTime | 로그인·월드와 동일 | (별도 게임 연결 없음) | 로컬 공용 코드 재사용 (LIKELY 동작) |
| **PuChaEnterServer** (C, 41 B) | [1, 32, 토큰B] (2/2) | 없음 | 토큰B = PdChaMoveServer 토큰 CONFIRMED. 서버는 토큰으로 캐릭터를 찾음 LIKELY |
| **PdChaMoveZone** (S) | 62 B/14 필드: [zoneKey b16 = (1, 맵 0x101=257, 0, 0), 맵 257, u32 Y(1659967843), **899**, 0, 위치 float×3, **-1**, 0, **1**, 0×5] | 73 B/16 필드: [zoneKey, 261, 0, 0x10000001, 0, 위치, 0, 0, 0, "", "", 0×5] | zoneKey 구성 CONFIRMED (T1 257/258, T2 261/262/263 모두 [1, 맵]). [1] 맵 id CONFIRMED (MapDb), [3] 플레이어 인스턴스 CONFIRMED (=charId). [5] 위치 float×3 LIKELY. [8]=1 이면 wstr 2개 없음(62 B) / 0 이면 있음(73 B) — 구조 CONFIRMED, 의미 UNKNOWN. [2] Y·[6] -1 UNKNOWN. **T1 fixture 재생 + 맵/위치만 동적 후보** |
| **PuChaMoveZoneAck** (C, 20 B) | zoneKey 그대로 반송 (3/3) | 같음 | CONFIRMED. 서버 검증 선택 |
| 진입 후 C 요청 | PuNpcMapPosNotify, PqAchvInit, PqEsaleQueryMySales, PuLeaveLog_Login | + PqCsGetInventory/Balance | PqAchvInit→PrAchvInit[""], PqEsaleQueryMySales→PrEsaleQueryMySales[0] 응답 관측. 없을 때 클라가 멈추는지 UNKNOWN |
| 진입 후 S 묶음 | NPC/Portal/Reactor Appear, PdChangeLevel 26 B·24 B, PcZoRemove×2(클라 "Cannot find removing zo" 로그), PrAchvInit, PrEsaleQueryMySales. **PdEnterEield 없음**, PdStatArchive 는 27 s 뒤 | PdEnterEield[261], PdStatArchive, QuickSlot, FunEvent… | **T1 에는 PdEnterEield 가 없어도 월드 진입·플레이 가능 CONFIRMED** (T1-1 플레이 정상). T1 방식 우선 |

---

## 4. 단계별 필수 / 불필요 메시지 (다음 상태로 넘어가기 위한)

판정 근거 종류: [실] = T1 실서버 관측 / [로] = localhost T1 클라 실험 / [정] = 정적 분석.

| 전이 | 필수 (근거) | 없어도 됨 (근거) | 미확인 |
|---|---|---|---|
| 연결 → Sync | S PcFirstMessage 평문 K=0 [로] | – | – |
| Sync → 로그인 요청 | PrSyncTick 8회, PrSyncDateTime [로] | 정확한 시간 값 [로] | – |
| PqLogin → 월드 목록 | PrLogin (기본 객체로도 진행 [로]) | T1 실서버의 긴 목록 부분 (기본 객체로 월드 선택까지 진행 [로]) | 목록 부분이 게임 진입 이후 기능에 필요한지 |
| 월드 목록 → 월드 연결 | PrWorldList, PrWorldSelect(result 0, 주소) [로] | 토큰 블록 (T2형 17 B 로 진행 [로]) | – |
| 월드 연결 → 인증 | PrWorldMoveIn[0] [로] | – | 토큰 검증 필요성 (서버 쪽 선택) |
| 인증 → 캐릭터 목록 요청 | PrAuthLogin +c=1 [로][정] | PrAuthLogin 의 IP/포트 (T1 실서버 0 [실]) | – |
| 캐릭터 목록 → 표시 | PrChaList [로: T2 데이터로 표시] | – | T1 데이터 fixture 로 표시 (미실행) |
| 게임 시작 → PqChaSelect | **UNKNOWN** — 로컬에서 PqChaSelect 미도달 (PIN2 경로, §5) | – | §5 |
| PqChaSelect → 게임 서버 접속 | PrChaSelect + PdChaMoveServer [실] | PrEsaleSearch [실] | 로컬 미실행 |
| 게임 접속 → 존 진입 | PuChaEnterServer 후 PdChaMoveZone [실] | PuChaEnterServer 에 대한 별도 Pr (없음 [실]) | 토큰 불일치 시 동작 |
| 존 진입 → 월드 표시 | PdChaMoveZone → Ack [실] | **PdEnterEield** [실], PdStatArchive 즉시 전송 [실: 27 s 뒤] | PrAchvInit/PrEsaleQueryMySales/Appear 중 로딩 완료에 필요한 최소 집합 |

---

## 5. PIN2 — 확인된 사실만

1. T1 실서버 PrLogin +0x28 = **186** (T2 와 같음) — CONFIRMED.
2. T1 실서버는 월드 인증 뒤 **요청 없이 PrUserPin2Check[0, v, acct]** 를 보냄: 사용자 등록 전 첫 입장 v = 186, `PqUserPin2Register` → `PrUserPin2Register[0, 124, acct]` 이후 입장에서 v = 124 — CONFIRMED (T1-1).
3. v = 124 상태에서 게임 시작 시 클라는 PqUserPin2Check → PrUserPin2Check[0, 124, acct] → PqChaSelect 순서 (3회) — CONFIRMED.
4. v = 186 상태에서 게임 시작을 누른 관측은 T1-1 에 **없음** (사용자가 먼저 등록함) → "186 이면 PIN2 창 없이 PqChaSelect" 는 **미검증**.
5. 로컬: PrLogin +0x28 = 0 → 게임 시작 시 PIN2 입력창 → PqUserPin2Check (CONFIRMED); +0x28 = 186 실험은 게임 시작 조작 여부 미확인으로 **결론 없음**. 로컬은 PrUserPin2Check 선송신을 한 적이 없음.
6. 정적: PIN2 플래그(세션 +0x20)는 PrLogin 처리와 PrUserPin2* 처리 경로에서만 쓰임 (pin2-gate.md, CONFIRMED). v 와 플래그의 대응은 이 문서에서 추정하지 않음.
→ 설계상 선택지 (실행 시 사용자 결정): (A) T1 실서버 첫 입장 그대로 PrLogin 186 + PrUserPin2Check[0,186,acct] 선송신, (B) 등록 후 상태 그대로 선송신 124 + PqUserPin2Check 에 T1 캡처 응답 [0,124,acct] 재생.
두 경우 모두 **캡처된 실서버 바이트의 재생**이며 새 값을 만들지 않음. 어느 쪽이 PqChaSelect 에 도달하는지는 실행으로만 확인 가능.

---

## 6. 캡처 재생 값 vs 동적 생성 값

| 분류 | 값 |
|---|---|
| **반드시 생성** | PcFirstMessage keyA==keyB (평문), PrSyncTick, 주소 u64 (PrWorldSelect·PdChaMoveServer → 로컬 IP/포트), 토큰A·토큰B (32 B, 서버가 만들고 클라 반송값과 대조 — 값 자체는 무작위 가능 LIKELY) |
| **요청에서 복사** | (선택) PuChaMoveZoneAck 검증용 zoneKey |
| **T1 캡처 그대로 재생 (의미 미확정 필드 포함)** | PrLogin(1689 B), PrWorldList, PrWorldMoveIn, PrAuthLogin(T1 16 B), PrUserPin2Check, PrChaList(157 B), PrChaSelect(3879 B), PdChaMoveZone(62 B), PrAchvInit, PrEsaleQueryMySales, 진입 후 Appear 묶음 |
| **캡처 재생하되 일관성 유지 필요 (동적 후보, 사양 확정 후)** | acct u32 (PrLogin[4]·[9], PrUserPin2Check, PrChaSelect 오프셋 3704 — 한 값이면 캡처값 그대로 사용해도 일관), charId 899 (PrChaList·PdChaMoveZone·PdItemSpawn 등), 캐릭터 이름 |
| **GameDb 에서 생성 (후속 Phase)** | 맵 id·zoneKey (MapDb n1:1 = 257 …), 스폰 위치(MapDb/맵 리소스에 없음 → 캡처 좌표), NPC/몬스터/리액터 종류 (NpcTable/MonsterTable/ReactorTable — 배치 좌표는 GameDb 에 없음, 기존 분석 CONFIRMED), 아이템·스킬 ref (ItemTable/SkillTable), 퀘스트 (QuestTable b15/b30/b32/b37 — T1 대조 CONFIRMED), 상점 가격 (ItemTable b53 LIKELY), 드롭 (MonsterTable b31 LIKELY) |

---

## 7. T1 방식을 우선해야 하는 부분 (T2 와 다름)

| 항목 | T1 방식 (우선) | T2 방식 | 근거 |
|---|---|---|---|
| 서버 엔드포인트 | 한 IP:3392, 연결별 역할 | 로그인·월드 포트 다름 (3431/13431) | §0 |
| PrWorldSelect | 53 B 토큰 블록 | 17 B | [실] |
| PqWorldMoveIn / PqAuthLogin 의 acct | PrLogin[4] 값 | 1 | [실] |
| PrAuthLogin | [1, 0…] | 반송형 | [실] |
| PrUserPin2Check 선송신 | 있음 | 없음 | [실] |
| 캐릭터 선택 후 | PrChaSelect + **PdChaMoveServer → 게임 연결 → PuChaEnterServer** | 같은 연결에서 PdChaMoveZone | [실] |
| PrEsaleSearch | 없음 | 있음 | [실] |
| PdChaMoveZone | 62 B ([8]=1), 플레이어 = charId | 73 B, 0x10000001 | [실] |
| 존 진입 후 | **PdEnterEield 없음** | PdEnterEield | [실] |
| 인스턴스 id | 플레이어 = charId, NPC/몬스터 0x7010xxxx, 바닥 0x6000xxxx | 0x1000…/0x3000…/0x4000… | t1-coverage.md |
| 게임 응답 형식 | 보상·상점·줍기 결과를 Pr 에 포함, PdNpcInteractAction 에코 | 최소 Pr + 알림 분리 | t1-coverage.md |
| 캐릭터 목록 복귀 | 게임 연결에서 PqChaOut → PqChaList → PqChaSelect → PdChaMoveServer | – | [실] |

---

## 8. 구현 로드맵

### [Phase 1] Login Server
- 메시지: PcFirstMessage(gen), PrSyncTick(gen)×8, PrSyncDateTime, PrLogin, PrWorldList, PrWorldSelect.
- 기존 코드: wire.py, messages.py, login_server.py (로직 재사용), selftest.py.
- 변경 방향: PrLogin = T1 캡처(1689 B) 재생 옵션 추가(기본 객체는 비교용 유지), PrWorldList [4] = 1, PrWorldSelect = T1형 53 B(주소 gen + 토큰A gen).
- GameDb: 없음.
- 성공 기준: 실제 T1 클라가 PqWorldSelect 후 로컬 월드 연결에서 **45 B PqWorldMoveIn[acct, 1, 32, 토큰A]** 를 보냄 (acct·토큰A 가 서버가 보낸 값과 일치).
- 부족 정보: PrLogin 뒤쪽 목록의 의미, PqLogin 토큰 문자열을 검증해야 하는지 (로컬은 불필요).

### [Phase 2] World Server
- 메시지: 공통 핸드셰이크, PrWorldMoveIn[0], PrAuthLogin(T1 16 B), PrUserPin2Check 선송신(§5 선택), PrChaList(T1 157 B), PrWorldLeave[0] + 같은 연결의 PrWorldList/PrWorldSelect.
- 기존 코드: world_server.py 상태 구조(W1~W4), Fixtures 클래스, world_selftest.py → **T1-1 fixture** (extract_fixtures.py 를 T1-1 세션·모든 연결 대상으로).
- GameDb: PrChaList 장비 ref (ItemTable, T1 존재 CONFIRMED).
- 성공 기준: 캐릭터 목록에 T1-1 캐릭터 표시 + (뒤로가기 시) PqWorldLeave → PrWorldLeave 후 월드 선택으로 복귀.
- 부족 정보: 캐릭터 0명 / 생성 흐름 (T1-1 에 없음), 토큰A 검증 방식.

### [Phase 3] Character Select
- 메시지: (PIN2 선택지 A/B) → PqChaSelect → PrChaSelect(T1 3879 B) + PdChaMoveServer(로컬 주소 + 토큰B). PqEsaleSearch 무응답.
- 기존 코드: world_server.py 확장, world_selftest.py (PrChaSelect 3879 B 원본 reader 소비 검증 — 신규 케이스).
- GameDb: PrChaSelect 안의 Item/Skill/Quest ref (T1 존재 확인 필요 — offline_check 재사용).
- 성공 기준: 클라가 월드 연결을 닫고 PdChaMoveServer 주소로 **새 연결**을 엶.
- 부족 정보: **PIN2 경로에서 PqChaSelect 도달 조건 (최대 위험)**, PqChaSelect 앞 4 B 의 출처, PrChaSelect 필드 사양.

### [Phase 4] Game Server 접속
- 메시지: 공통 핸드셰이크, PuChaEnterServer 수신 → 토큰B 대조.
- 기존 코드: 공통 핸드셰이크 함수 (login/world 와 공유). 한 포트에서 첫 요청으로 역할 판정하는 디스패처 (T1 방식) 또는 별도 포트.
- GameDb: 없음.
- 성공 기준: 게임 연결에서 **PuChaEnterServer[1, 32, 토큰B]** 수신 (토큰B 일치).
- 부족 정보: 게임 연결 평문 동작 (LIKELY, 미실행).

### [Phase 5] 빈 게임 월드 진입
- 메시지: PdChaMoveZone(T1 62 B, 맵 257) → PuChaMoveZoneAck 확인 → PrAchvInit, PrEsaleQueryMySales 응답. Appear 묶음은 **처음엔 빼고** 시험 (빈 월드).
- 기존 코드: world_replay_test.py 방식으로 T1-1 C2S 재생 검증 (게임 연결 구간).
- GameDb: MapDb 257 (n1:1, T1 리소스 존재 확인 필요), 스폰 위치 = 캡처 좌표.
- 성공 기준: 로딩 화면 종료 + 캐릭터가 맵 257 에 표시 + 이후 PuChaPosNotify 등 이동 패킷 송신 시작.
- 부족 정보: PdEnterEield 없이 로딩이 끝나는 조건 중 Appear/PdChangeLevel/PcZoRemove 가 필요한지 (T1-1 에서는 모두 있었음) → 없으면 순서대로 추가.

### [Phase 6] 캐릭터 위치/상태 동기화
- 메시지: C PuChaPosNotify / PuLeaveLog_Position (응답 없음 [실]), S PdStatArchive(플레이어 HP/MP 28 B), PdChangeLevel(26/24 B 진입 시), PqSyncTick 재동기(없음 — 연결당 8회뿐 [실]).
- 기존 코드: 위치 파싱 (T2 분석: PuChaPosNotify float×100 좌표 LIKELY).
- GameDb: 캐릭터 스탯 기준 (ItemStatPreset 등, 미정).
- 성공 기준: 이동 후 재접속(또는 포털) 시 위치 유지, 서버 연결 유지 (keepalive = PuLeaveLog_Position 8 s 주기 LIKELY).
- 부족 정보: PdStatArchive 마스크(15 B) 사양, 서버→클라 heartbeat 필요성 (T2 없음 CONFIRMED, T1 동일 여부 확인).

### [Phase 7] NPC / 몬스터
- 메시지: PdNpcAppear, PdPortalAppear, PdReactorAppear, PcMonsterAppear, PdIntelIdlePathMove / PdIntelChangeState (몬스터 이동), PcZoRemove, PuNpcInteractHello → PdNpcInteractResponse → Action ↔ **PdNpcInteractAction 에코(T1)**.
- 기존 코드: 없음 (캡처 재생부터).
- GameDb: NpcTable/MonsterTable/ReactorTable (종류), 대사·스크립트 (NPC 스크립트 위치 UNKNOWN), 배치 좌표 = T1-1 캡처 (맵 257·258 만 있음).
- 성공 기준: NPC·몬스터 표시, NPC 대화창 열림/닫힘, 몬스터 이동.
- 부족 정보: 배치 데이터 원천(서버 전용), 몬스터 AI 경로, NPC 대화 내용 원천 (Response 문자열 = 서버 전송), 선택지 (T1 미관측).

### [Phase 8] 실제 게임플레이
- 메시지 (T1 실서버 CONFIRMED 체인): 전투 PuCharUseSkill_Dd → PdStatArchive → PdIntelChangeState → PdItemSpawn → PdChangeLevel (+5.6 s 뒤 PcZoRemove + 같은 id 재등장), 범위 스킬 AreaEvent, 줍기 PqItemGet → PcZoRemove → PrItemGet, 포털 PuEnterPortal → PdChaMoveZone(73 B), 퀘스트 PqQuestAccept/Report → Pr(보상 포함), 상점 Service[02] → PdInvokeGameService → PqShopBuy/Sell → Pr, 아이템 사용 PuCharActivity_UseItem → PqInvenUse → PrInvenUse, 스킬 습득, PqChaOut → 캐릭터 목록 복귀 → 새 게임 연결.
- 기존 코드: 없음. 상태 모델(인벤토리·퀘스트·경험치·소지금) 필요.
- GameDb: ItemTable(가격 b53), MonsterTable(드롭 b31, 스탯), SkillTable, QuestTable(b15/b30/b32/b37), MapDb/포털 목적지.
- 성공 기준: T1-1 에서 관측된 각 체인을 로컬에서 같은 순서·같은 클래스로 재현.
- 부족 정보: 리액터 상호작용·NPC 선택지·소모품 사용·채널 이동 성공 (T1 미관측, t1-coverage.md §3), 피해·경험치 공식, 포털 목적지 표, PrQuestReport/PrShopBuy 내장 필드 사양, 몬스터 리스폰 규칙.

---

## 9. 위험·미결 (우선순위)
1. **PIN2 → PqChaSelect 도달** (Phase 3 차단 요인). §5 의 A/B 중 하나를 실행해 봐야 함.
2. PrChaSelect 3879 B 를 로컬 환경(다른 계정 키/토큰)에서 그대로 받아들이는지 — acct 일관성 유지로 대응.
3. 게임 연결 평문 동작, PdEnterEield 없는 로딩 완료 조건.
4. 캐릭터 생성·삭제 (관측 없음) — 1차 범위 밖.
