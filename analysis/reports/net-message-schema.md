# 네트워크 메시지 스키마 (정적 분석 + T2 캡처 대조)

> T1 정적 분석 기준이고 2026-09-28 뒤로 갱신하지 않았다. **K 에서 확인하거나 바로잡은 레이아웃은 [WORK 4장](../../docs/java-server/WORK.md) 에 있다** — 메시지 이름으로 grep 해서 함께 볼 것.

- 기준 코드: T1 `EverPlanet_Free_Server\GameClient.exe` (언패킹). T2 런타임 코드는 훅 6곳 바이트 일치로 동일 빌드 확인(T2 세션 `code-match`) — 그 외 주소는 T2 에서 **미검증**.
- 대조 데이터: T2 세션 `analysis/net/T2-20260928-205605` (843 패킷). T1 캡처 결과와 혼합하지 않음.
- 이번 단계: **정적 분석만** (게임/런처 실행·접속·캡처·원본 수정 없음). 원본 함수 단독 에뮬레이션(Unicorn)은 사용.
- 상태: CONFIRMED(코드 + 데이터로 확인) / LIKELY / SUSPECTED / UNKNOWN. **필드 이름은 근거가 있는 것만** 붙이고 나머지는 `+오프셋:타입`.
- 재현:
  ```
  python tools/proto_catalog.py                       # 862 클래스 왕복 검증 + 기본 골격
  python tools/msg_schema.py analysis/net/T2-20260928-205605   # 오프셋/관측 레이아웃 → analysis/net/msg-schema.json
  python tools/nettrace.py decode <세션>; python tools/net_analyze.py <세션>
  python -c "import tools.netcrypto"                  # 프레이밍/암호 재구현 (아래 §2)
  ```

## 1. 와이어 기본형 (CONFIRMED — 리더/라이터 vtable 0xd8dbec, 원본 코드)

| 토큰 | 인코딩 | 근거 |
|---|---|---|
| u8/u16/u32/u64 | 리틀엔디언 고정 크기 (reader +0x24 read(n), +0x28/+0x2c/+0x30/+0x34) | vtable 분석 |
| cnt | u32 (readU32 +0x30). 개수 또는 u32 값 — 문맥으로만 구분 | |
| wstr | `u32 글자수 + UTF-16LE` (ReadWString 0xadc820) | |
| vint | ReadVarInt 0xadcae0: `b0>>6` 등급 — 0: `b0&31`, 1: `(b0&31)\|b1<<5`, 2: `(b0&31)\|u16<<5`, 3: 이어지는 u32 원값; 등급0–2 에서 `b0&0x20` 이면 `-1-v` | 디스어셈블 (§본문) |
| object | `u32 클래스해시 + obj->vtable[+0xc](reader)` (쓰기: `vtable[+0x14]`). 해시 = `h*0x1003f+ch & 0x7fffffff`, 0→1 | 862 클래스 왕복 |
| StatArchive | `u8[15] 비트마스크 + u8` 뒤에 비트별 조건부 필드 (리더 0x975ab0) — §5 | |
| 메시지 | 패킷 body = object 1개 | TcpCom 0xbe7f90/0xbe7cb0 |

## 2. 프레이밍 / 암호화 / 키 (CONFIRMED)

```
K == 0 :  u32 len | body
K != 0 :  u32 (len+4)^K^0xf834a608 | enc_K(body) | u32 cs^K^0xc9f84a90 ;  K += 0x1473f19 (0→1) 매 패킷
enc/dec (0xaf3610/0xaf3700): pad = K^{0x14b307c8,0x8cbf12ac,0x240397c1,0xf3bd29c0} (16B) 블록 XOR,
          cs = 평문 dword XOR 누적 + 꼬리 바이트 (b<<j) XOR
```
- **재구현 `tools/netcrypto.py` = 원본 함수와 무작위 600건 완전 일치** (암호/복호 × 크기 0–1024, 에뮬레이션 대조).
- **키 설정 지점**: `0x657aa0` (PcFirstMessage 동기 대기, 30 s) 가 수신 객체의 `+0x1c ^ +0x20` 을 **송신 키(TcpCom+0x10080)와 수신 키(+0x44)에 동일하게** 기록.
  PcFirstMessage 리더 0xa11b80: `+0xc u32, +0x10 u16, +0x12 u8, +0x14 u16, +0x18 wstr, +0x1c u32, +0x20 u32, +0x24 u8[32]` → **K = 필드5 ^ 필드6**.
  (키를 쓰는 다른 지점: TcpCom 접속/종료 시 0 초기화 0xbe7b69/0xbe7b78/0xbe81e8/0xbe8294/0xbe8ee2 뿐 — 전체 코드 스캔)
- 호출자: 0x43ca00(로그인 서버 접속), 0x7af310(월드 서버 접속), 0xaa6b90(게임 서버 접속) → **서버마다 연결 직후 PcFirstMessage 로 키 설정**.
- 평문 경계: PcFirstMessage 자체는 K=0 상태에서 평문 수신, **그 다음 패킷부터 암호화** (K≠0 일 때). nettrace 의 캡처 지점(writeObject 직후 / readObject 직전)은 암호화 **안쪽**이라 항상 평문.
- T2 실서버: 캡처된 PcFirstMessage 필드5 ≠ 필드6 → K≠0 → **T2 로그인/월드 서버 통신은 첫 메시지 이후 암호화** (코드 + 값으로 CONFIRMED; 와이어 원본은 미캡처).
- **로컬 서버 평문 운용**: 필드5 == 필드6 (예: 0,0) 이면 K=0 → 송수신 모두 평문 유지, 키도 증가하지 않음 (분기 `test K; je` 가 암호·키증가를 모두 감쌈) — **코드상 CONFIRMED, 실행 미검증**.
- **PcKeyAuthRequest 는 암호 키 교환이 아님** (CONFIRMED): 로그인 루틴 0x43d060 이 `{PrLogin, PcKeyAuthRequest}` 중 먼저 온 것을 받음 →
  PcKeyAuthRequest 이면 대화상자 0x929070 (`GameClient2.bmp`, DialogBoxParamW) → 사용자 입력을 **PqKeyAuthRequest(wstr)** 로 보내고 **PrKeyAuthRequest(u32)** 대기
  (오류 `invalidKeyAuthValue`, `keyAuthErrorFiveCount`) → 보안키(2차 인증) 입력 절차. T2 에서는 PrLogin 이 먼저 와 이 분기를 타지 않음.
- random/nonce: 키 재료는 서버가 PcFirstMessage 로 주는 두 u32 뿐. 클라 측 난수 기반 키 생성 코드는 이 경로에 없음 (UNKNOWN: 다른 경로 없음을 전수 확인하진 않음 — 키 필드 쓰기 전수 스캔 기준으로는 없음).

## 3. 클라이언트가 요구하는 핸드셰이크 (코드 기준)

### 3.1 로그인 서버 (0x43ca00 접속 → 0x43d060 로그인)
| 순서 | 클라 | 서버가 해야 할 것 | 클라 검사 (코드) | 상태 |
|---|---|---|---|---|
| 1 | TCP connect (주소 = 명령줄) | 30 s 안에 **PcFirstMessage** | 미수신 → `invalidConnectionRespond`. `+0x12`(u8) 국가코드 검사 → **T1 exe 는 `cmp al,al; nop×4` 로 무력화**(T2 는 미확인, 캡처값 209 사용 권장). `+0x14`(u16) ≠ 클라버전 && ≠0 && `+0x18` 문자열 비어있지 않음 → 패치 절차 (0 / "" 이면 통과) | CONFIRMED |
| 2 | doSyncTick 0x657d40: PqSyncTick | 각 10 s 안에 **PrSyncTick(u64)** | 샘플 8회 (플래그 시 3회), 수신 클래스가 PrSyncTick(0xeb21e4) 아니면 실패 `doSyncTick fail!` | CONFIRMED (8회 T2 실측 일치) |
| 3 | PqSyncDateTime | PrSyncDateTime(u32) | 호출 위치 (sync 루틴 내부 여부) | 순서 CONFIRMED(실측) / 코드 위치 LIKELY |
| 4 | PqLogin `[+c u32, +10 wstr, +14 wstr, +18 u64, +20 u32, +24 u32]` | 30 s 안에 **PrLogin**, `+0xc`=0 | PcKeyAuthRequest 를 먼저 보내면 보안키 대화상자. PrLogin `+0xc`≠0 → 오류 분기 (6=점검 계열, alreadyConnected, blockedUser, unblockTime…) | CONFIRMED (분기 존재), 코드값별 의미 LIKELY |
| 5 | (WorldStage) PqWorldList | PrWorldList `[cnt, {u16 id, wstr name, u16, u8, u8}…]` | | CONFIRMED (관측) |
| 6 | PqWorldSelect `[u32]` | PrWorldSelect `[+c u32 result, +10 u64 addr{ip4,port16,u16}, u8]` | result≠0 → -1 정원초과 / -2 알 수 없는 접속정보 / 그 외 `worldEnterError_%d`. **addr 의 ip·port 가 모두 0 → 재접속 없이 같은 연결에서 ChaSelStage 로** (0x7af80a) | CONFIRMED (분기), 0-주소 동작은 실행 미검증 |

### 3.2 월드 서버 (0x7af310)
| 순서 | 클라 | 서버 | 클라 검사 | 상태 |
|---|---|---|---|---|
| 1 | connect (PrWorldSelect 주소) | **PcFirstMessage** (키 설정) | 실패 → `Cannot Connect Server1! (FirstPacket)` | CONFIRMED |
| 2 | doSyncTick | PrSyncTick ×8 (+ SyncDateTime) | `doSyncTick fail!` | CONFIRMED |
| 3 | PqWorldMoveIn `[u32, u8]` | **PrWorldMoveIn** `[+c u32]` =0 | 미수신 `PrWorldMoveIn is not found!`, ≠0 `PrWorldMoveIn error! (%d)` | CONFIRMED |
| 4 | (ChaSelStage) PqAuthLogin `[b12]` | **PrAuthLogin** `[+c u8, +d u8, +e u8, +f ?, +10 u32]` | `+0xc`=0 → 다른 경로(0x58ada0, 재요청 계열 LIKELY). T2 성공값: `+c=1, +d=0, +e=0`; `+e`≠0 → PIN 관련 분기. `+0x10` 은 연결객체+0x110 에 저장 | CONFIRMED (분기/관측값), 의미 LIKELY |
| 5 | PqChaList | **PrChaList** `[+c u32 result, cnt 캐릭터, …]` | 0x583bc0 (`chaSelectButton`) | CONFIRMED (관측) |
| 6 | PqChaSelect `[b44]` | **PrChaSelect** `[+c u32 result, +10 StatArchive, … +2e8 u16, +2ec wstr(이름), …]` | 0x584090: 오류코드 분기(-6, -1 …) 후 `GameStage` | CONFIRMED |
| 7 | — | **PdChaMoveZone** → 클라 PuChaMoveZoneAck → PdEnterEield + Appear… | (게임 스테이지) | 순서 CONFIRMED (관측) |
- ChaSelStage 가 처리하는 기타 응답: PrChaDelete/Restore/CheckName/Rename, PrUserPin2Check/Register/Change/Unregister/Init (2차 비밀번호), PdNotifyUserTerminate, PrWorldLeave — 단일 사용자 로컬 서버에서는 요청이 올 때만 필요 (LIKELY).

## 4. 우선 메시지 상세 (관측값 대조)

표기: 오프셋 = 메시지 객체 내 위치(원본 리더가 쓰는 주소). `elem` = 객체 밖(임시변수/컨테이너 원소). 값은 T2 관측(민감값 마스킹).

| Message | 방향 | 필드 (순서대로) | 관측값 / 의미 | 상태 |
|---|---|---|---|---|
| PcFirstMessage `007191ca` | S2C | +c u32, +10 u16, +12 u8, +14 u16, +18 wstr, +1c u32, +20 u32, +24 u8[32] | [0, 0, **209=국가코드(검사)**, **0=패치버전**, **""=패치정보**, **키A**, **키B**, 32B(UNKNOWN)] K=키A^키B | 구조 CONFIRMED (디스어셈블+관측). 필드5/6=키 CONFIRMED(코드). 필드2 검사·필드3/4 패치 분기 CONFIRMED(코드), 이름 '국가코드/패치버전' 은 오류 문자열 기반 LIKELY. 필드0/1/7 UNKNOWN |
| PcKeyAuthRequest `3a9499db` | S2C | (없음) | 보안키 입력 요청 — 로컬 서버는 보내지 않음 | CONFIRMED |
| PqSyncTick / PrSyncTick | C2S/S2C | +c u32 / +c u64 | 클라 틱 ms / **서버 Unix epoch ms** | CONFIRMED |
| PqSyncDateTime / PrSyncDateTime | C2S/S2C | (없음) / +c u32 | [] / [1] | 구조 CONFIRMED, 값 의미 UNKNOWN |
| PqLogin `40c38368` | C2S | +c u32, +10 wstr, +14 wstr, +18 u64, +20 u32, +24 u32 | [2, "", <23자>, <u64>, <u32>, <u32>] — +18 은 0xbea5b0/0xaefef0 결과, +24 = 해시(+20) ^ 해시(연결+0x6c) (0x43d26f–0x43d281) | 구조 CONFIRMED, 의미 SUSPECTED(계정/토큰/기기값) |
| PrLogin `56efe4a7` | S2C | +c u32 **result**, +10 u32, +14 u16, +16 u32, +1c u32, +20 wstr, +24 u8, +26 u16, +28 u8, +2c u32, +30 u8, +32 u32, +36 u8, +37 u8, cnt…(리스트 다수) | result 0 = 성공 (분기 코드) | 구조 CONFIRMED(159B 관측), result CONFIRMED, 나머지 UNKNOWN |
| PqWorldList / PrWorldList | C2S/S2C | (없음) / cnt × {u16 id, wstr name, u16, u8, u8} | [1, {257, "Nova", 1, 1, 1}] | CONFIRMED (id/이름), 뒤 3값 UNKNOWN |
| PqWorldSelect `3b97f44d` | C2S | +c u32 | 0x10FA0101 (하위 16bit = 월드 257) | 구조 CONFIRMED, 상위 16bit UNKNOWN |
| PrWorldSelect `48b3870c` | S2C | +c u32 **result**, +10 u64 **{ip u8[4], port u16 LE, u16}**, u8 | [0, <주소>, 0]; ip/port 0 → 동일 연결 | CONFIRMED |
| PqWorldMoveIn / PrWorldMoveIn | C2S/S2C | +c u32, u8 / +c u32 **result** | [1, 0] / [0] | CONFIRMED |
| PqAuthLogin / PrAuthLogin | C2S/S2C | +c u8[12] / +c u8, +d u8, +e u8, (+f), +10 u32 | 마스킹 / [1, 0, 0, ?, <u32>] | 구조 CONFIRMED, 의미 부분 (§3.2) |
| PqChaList / PrChaList | C2S/S2C | (없음) / +c u32 result, cnt × 캐릭터 {cnt, u16?, wstr 이름, …, 외형/장비 ItemTable ref…} | [0, 1, <charId>, 0, <이름>, …] | 상단 CONFIRMED, 캐릭터 원소 내부 LIKELY |
| PqChaSelect | C2S | +c u8[44] | 마스킹 | 구조 CONFIRMED, 의미 UNKNOWN |
| PrChaSelect `7d385136` | S2C | +c u32 result, **+10 StatArchive** (§5), +2e8 u16, +2ec wstr 이름, +2f0 u32 charId?, +2f4 u8, 리스트들(+318…+374 cnt) | 3258B, 인벤토리 레코드 `69/71, itemId, …` | 상단 CONFIRMED, 리스트 내부 LIKELY |
| PdChaMoveZone `6b6e7a05` | S2C | +c u8[16] zoneKey, +1c u32 mapId, +20 u32, +24 u32 instId, cnt, +38 u8[12] 위치 float3, +44 u32, cnt, u8, +64 wstr, +68 wstr, +6c u8, +70 cnt, u8, +78 u8, +79 u8 | [01000000 05010000…, 261, 0, 0x10000001, 0, (56.9, 64.43, 2.59), …] | 구조 CONFIRMED, zoneKey/mapId/instId/위치 CONFIRMED(값 대응), 나머지 UNKNOWN |
| PuChaMoveZoneAck | C2S | +c u8[16] | zoneKey 그대로 반송 | CONFIRMED |
| PdEnterEield `06a18575` | S2C | +c u64 | 261 (= mapId) | CONFIRMED |
| PdNpcAppear `379ac7e2` | S2C | +c u32 instId, +10 u32 **npcId**, +14 u16 x, +16 u16 y, +18 u8[16], +28 u8, +29 u8, +2c cnt, +30 u8, +31 u8, +34 u32, +38 u8 | [0x30000018, 4010011, 378, 208, 0…] | instId/npcId CONFIRMED, x/y LIKELY(×4 스케일), 나머지 UNKNOWN |
| PdNpcPosNotify | S2C | u32 id(0x2100…), u32 npcId, u16, u16 | [0x21000018, 4010011, 378, 208] | npcId CONFIRMED |
| PcMonsterAppear `3c04acfc` | S2C | +c u32 instId, +10 u32 **monsterId**, +14 u8, **+18 StatArchive** (vint HP 등), +2f0 u32, +2f4 u16, +2f6 u16, … +308..+30e u16×4 (좌표) , +310 u32, +314 u8, +340 u8 | [0x4000003A, 3010010, …, x,y …] | instId/monsterId CONFIRMED, 좌표 LIKELY |
| PdReactorAppear | S2C | +c u32 instId, +10 u32 **reactorId**, +14 u32, +18 u16, +1a u16, +1c u8[12] 위치 float3, +28 u8[16] 회전?, +38/+3c/+40 u32, +44 wstr, +48 cnt, +4c u8, +4d u8 | [0x40000000, 5010003, …] | reactorId CONFIRMED, 위치 LIKELY |
| PdIntelIdlePathMove | S2C | +c u32 instId, +10 u16 x0, +12 u16 y0, +14 u16 x1, +16 u16 y1, +18 u32 ms, +1c u32(float) | [inst, 184, 316, 188, 320, 4000, 1.4f] | instId CONFIRMED, 나머지 LIKELY |
| PuChaPosNotify | C2S | +c u32 **clientTick**, +10 u16, +12 u8, +14 u32(float), +18 u8, +20 u8(모드), +22 u16 x, +24 u16 y, +26 u16 z?, +28..+2a u8, +30 u64, +54 u8 (레이아웃 2종) | x,y = float×100 | tick CONFIRMED, x/y LIKELY, 나머지 UNKNOWN |
| PuCharUseSkill_Dd | C2S | +c u64, +14 u32 clientTick, +18 u32, +1c u8, +1d u8, +1e u16 x, +20 u16 y, +24 u8[12], 리스트{StatArchive-like, 대상 instId, skillId 2020001 …} | 대상 0x4000003D, 스킬 2020001 | 대상/스킬 CONFIRMED(값), 구조 부분 |
| PdSkillCast | S2C | **+10 StatArchive**, +28 cnt 리스트{cnt, u8, vint}, +2e8 u64, +2f0 u8, +2f4 u8[12] 위치, +300 u8 | | 부분 |
| PdStatArchive / PdChangeLevel | S2C | **StatArchive 만** (+10) — 같은 리더 0x6fc9c0 | §5 | CONFIRMED |
| PdItemSpawn | S2C | +c u32 instId, +10 u32 **itemId**, +14 u32, +18 u8, +1c u32, +20 cnt, +24 u8, +25 u8, +28..+2e u16×4 (좌표), +30 u32 | [0x40000059, 202010011, …, 252, 328, 252, 328] | itemId CONFIRMED (드롭표 대응) |
| PcZoRemove | S2C | +c u64 (하위 32 = instId) | 처치 몬스터 제거 | CONFIRMED |
| PrQuestAccept `6f5b79c8` | S2C | +c u32 **questId**, +10 u32, +14 u32, **+18 StatArchive** | [3575, 0, 0, …] | questId CONFIRMED |
| PqQuestAccept `623fe709` | C2S | +c u32, wstr (기본 경로) | 미관측 | LIKELY (questId 추정 SUSPECTED) |
| PuLeaveLog_Position | C2S | +c u8[32] = {u32 레벨, u32 exp, u32, u32 zone(0x105), …} | 8 s 주기 | 주기 CONFIRMED, 내부 LIKELY |

## 5. StatArchive (u8[15] 마스크 + u8 + 비트별 필드) — 리더 0x975ab0 (CONFIRMED 구조)

직렬화 순서 = 아래 표 순서 (코드 순서). 오프셋은 archive 기준 (메시지 객체에서 PdStatArchive/PdChangeLevel/PdSkillCast=+0x10, PrChaSelect=+0x10, PcMonsterAppear=+0x18, PrQuestAccept=+0x18).

| 비트 | 마스크 | +off | 타입 | 의미 (근거) | 상태 |
|---|---|---|---|---|---|
| 81 | b10&02 | 18 | u32 | **대상 instId** (플레이어 0x10000001, 몬스터 0x4000003D) | CONFIRMED |
| 82 | b10&04 | 1c | u8 [,u8 조건] | 내부 서브마스크 | UNKNOWN |
| 83 | b10&08 | 24 | u8 | | UNKNOWN |
| 0 | b0&01 | 28 | u8 | 레벨? (PdChangeLevel 에서 9) | LIKELY |
| 1 | b0&02 | 2c | vint | **현재 HP?** (캐릭터 384, 처치 몬스터 0) | LIKELY |
| 2 | b0&04 | 30 | vint | 현재 MP? (679) | SUSPECTED |
| 3 | b0&08 | 34 | u16 | | UNKNOWN |
| 74–78 | b9&04..40 | 38–48 | u16×5 | | UNKNOWN |
| 84 | b10&10 | 50 | sub 0x40b0f0 | | UNKNOWN |
| 85 | b10&20 | 60 | sub 0x7003c0 | **스킬 목록 (skillId, 레벨)** (2020001,1 …) | CONFIRMED (값) |
| 86 | b10&40 | 70 | sub 0x7003c0 | 같은 형식 목록 | UNKNOWN |
| 87 | b10&80 | 80 | u32 | **누적 경험치** (1670→2570→3320→4220) | CONFIRMED |
| 88 | b11&01 | 84 | u32,u32 | [3, 2] | UNKNOWN |
| 89 | b11&02 | 8c | sub 0x6ff110 | **버프 목록** (BuffTable 1011001) | LIKELY |
| 90 | b11&04 | 9c | sub 0x5b7b70 | | UNKNOWN |
| 91, 92 | b11&08/10 | 17c/180 | u32 | | UNKNOWN |
| 93 | b11&20 | 184 | sub 0x97f070 | | UNKNOWN |
| 94 | b11&40 | ac | u32 | 4 000 000 → 처치마다 −1000 | UNKNOWN |
| 95, 97 | b11&80/b12&02 | b0/b4 | u8 | | UNKNOWN |
| 98 | b12&04 | b8 | sub 0x976370 | **장비 목록** (ItemTable + ItemStatPreset ref) | CONFIRMED (값) |
| 99 | b12&08 | c8 | sub 0x976550 | | UNKNOWN |
| 100 | b12&10 | d8 | u16,u16 | | UNKNOWN |
| 101 | b12&20 | dc | u32 | | UNKNOWN |
| 102 | b12&40 | e0 | sub 0x571f70 | **상태/사망 기록** (생존 1, 사망 99 + 처치자 instId + skillId) | LIKELY |
| 103 | b12&80 | 160 | vint | **획득 경험치** (900 = 누적 증가분) | CONFIRMED |
| 104 | b13&01 | 164 | vint | 추가 경험치? (0) | SUSPECTED |
| 105 | b13&02 | 260 | u32 | | UNKNOWN |
| 79 | b9&80 | 264 | u32,u8 | | UNKNOWN |
| 106–108 | b13&04/08/10 | 26c/270/274 | u32 / u8 / sub 0x40a980 | | UNKNOWN |
| 64–66 | b8&01/02/04 | 284/288/298 | u32 / sub 0x5b78a0 / u8 | | UNKNOWN |
| 109–111 | b13&20/40/80 | 29c/2b0/2c0 | sub 0x9e8240 / 0x976700 / 0x9768d0 | | UNKNOWN |
| 112 | b14&01 | — | u32 | | UNKNOWN |
- 비트 4–63(64–66 제외), 67–73, 80, 96 은 이 리더에 없음 → 사용 안 함 또는 다른 경로 (UNKNOWN).
- 하위 sub 함수들(목록/중첩 구조)의 원소 구조는 관측된 것만 LIKELY, 나머지 UNKNOWN.

## 6. 로컬 서버 구현 가능성 판단

| 질문 | 판단 | 근거 |
|---|---|---|
| A. serializer/deserializer 구현 가능? | **예 (관측 59 클래스 + 전 클래스 기본 경로)**. 조건부/리스트 부분은 해당 메시지의 원본 리더를 추가 분석하거나, 클라 원본 직렬화기를 에뮬레이션으로 호출(이미 동작: `serialize_default`/`run_object`)해 생성 가능 | §1, 862 왕복, 59 관측 |
| B. 평문 packet 사용 가능성? | **높음 — 코드상 확정적**: PcFirstMessage 필드5==필드6 → K=0 → 양방향 평문, 키 불변. 대안으로 암호 재구현(netcrypto, 원본과 600/600 일치)도 준비됨 | §2 |
| C. 최소 로그인 handshake | PcFirstMessage(국가코드 209, 패치버전 0, 패치정보 "", 키A=키B) → PrSyncTick ×8 → PrSyncDateTime → PrLogin(result 0, PcKeyAuthRequest 금지) → PrWorldList(1개) → PrWorldSelect(result 0, 주소) | §3.1 |
| D. 최소 월드 handshake | (주소가 로컬이면 재접속) PcFirstMessage → Sync ×8 → PrSyncDateTime → PrWorldMoveIn(0) → PrAuthLogin(1,0,0,…) → PrChaList(1 캐릭터) → PrChaSelect(0, 캐릭터 상태) → PdChaMoveZone → (Ack) → PdEnterEield + Appear. 주소 0/0 이면 같은 연결 유지 경로 존재 | §3.2 |
| E. 암호화 때문에 필수 추가 분석 | **없음** (평문 운용 가능 + 암호 구현 검증 완료). 남은 위험은 T2/T1 원본 클라의 국가코드 검사(T1 은 패치됨) 등 **비암호 검증** | §2, §3 |

**판단: 최소 로컬 로그인 서버를 만들어 "로그인 → 월드 목록 → 월드 선택" 까지 실험할 수 있는 단계다 (T1 클라이언트 기준).**
단, PrLogin/PrChaList/PrChaSelect 의 UNKNOWN 필드는 T2 관측 바이트를 그대로 재사용(캐릭터명·계정값만 교체)하는 방식이 가장 안전하며, 실험 자체(클라 실행)는 사용자 승인 필요.

## 7. 862 메시지 전체 표 (자동 생성 — 관측 59 는 관측 레이아웃, 나머지는 기본 경로만)

`Fields` 는 원본 리더가 쓰는 객체 오프셋:타입 목록. `elem:` = 객체 밖(임시변수·컨테이너 원소), `{Class` … `}` = 중첩 객체.
**기본 경로만** 인 항목은 모든 개수/마스크가 0 일 때의 필드이며, 리스트 원소·조건부 필드는 포함되지 않음 (UNKNOWN).

| Message | Direction | Fields (+obj오프셋:타입, 관측 우선) | Confidence | Evidence |
|---|---|---|---|---|
| Panel `11828b64` | UNKNOWN | `(없음)` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PcFirstMessage `007191ca` | S2C (CONFIRMED) | `+c:u32 +10:u16 +12:u8 +14:u16 +18:wstr +1c:u32 +20:u32 +24:b32` | CONFIRMED (관측 2회) | T2 캡처 len=57; 원본 readObject 디코딩 |
| PcGuardianAppear `75397659` | S2C (SUSPECTED) | `+c:u32 +10:u32 +14:cnt +18:u8 +19:u8 +1c:u16 +1e:u16 +20:b15 +2f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 38B |
| PcIntelMoveApproach `7ab7b0fc` | S2C (SUSPECTED) | `+c:u32 +10:u32 +14:u16 +16:u16 +18:u32 +1c:u16 +1e:u16 +20:u16 +22:u16 +24:u16 +26:u16 +28:u32 +2c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 40B |
| PcIntelMoveStop `3adac5b6` | S2C (SUSPECTED) | `+c:u32 +10:u32 +14:u16 +16:u16 +18:u8` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 17B |
| PcIntelMoveTo `0bd994af` | S2C (SUSPECTED) | `+c:u32 +10:u32 +14:u16 +16:u16 +18:u16 +1a:u16 +1c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PcKeyAuthRequest `3a9499db` | S2C (CONFIRMED) | `+c:b0` | CONFIRMED (관측 1회) | T2 캡처 len=4; 원본 readObject 디코딩 |
| PcMinionAppear `5061665e` | S2C (SUSPECTED) | `+c:u32 +10:u32 +14:u32 +18:u32 +20:b15 +2f:u8 +2f8:u32 +2fc:u16 +2fe:u16 +300:u32 +304:u32 +308:u32 +30c:u32 +310:u16 +312:u16 +314:u16 +316:u16 +318:u32 +31c:u8 +31d:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 74B |
| PcMonsterAppear `3c04acfc` | S2C (CONFIRMED) | `+c:u32 +10:u32 +14:u8 +18:b15 +27:u8 elem:u8 +34:u8 +38:u32 elem:u8 +44:vint +48:vint +2f0:u32 +2f4:u16 +2f6:u16 +2f8:u32 +2fc:u32 +300:u32 +304:u32 +308:u16 +30a:u16 +30 …` | CONFIRMED (관측 32회) | T2 캡처 len=97; 원본 readObject 디코딩 |
| PcPartySetFlagPosition `6b26fa04` | S2C (SUSPECTED) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PcPetAppear `638eb501` | S2C (SUSPECTED) | `+c:u32 +10:u32 +14:u32 +18:u32 +1c:u16 +1e:u16 +20:b15 +2f:u8 +2f8:u32 +2fc:u32 +300:u32 +304:wstr +308:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 60B |
| PcZoRemove `2be56e6c` | S2C (CONFIRMED) | `+c:u64` | CONFIRMED (관측 3회) | T2 캡처 len=12; 원본 readObject 디코딩 |
| PdAcceptSharedQuest `51f7c361` | S2C (LIKELY) | `+c:u32 +10:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdAchvNotifyComplete `14388ac6` | S2C (LIKELY) | `+c:u32 +10:u32 +14:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdAchvNotifyFirstMissionComplete `20808582` | S2C (LIKELY) | `+c:cnt +10:cnt elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdAchvUpdateMission `18834bff` | S2C (CONFIRMED) | `+c:b12` | CONFIRMED (관측 2회) | T2 캡처 len=16; 원본 readObject 디코딩 |
| PdAreaEventAppear `6fa6a26e` | S2C (LIKELY) | `+c:u32 +10:u32 +14:u64 +1c:u32 +20:u16 +22:u16 +24:u32 +28:u8 +2c:u32 +30:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 45B |
| PdAreaEventCreate `2227f155` | S2C (LIKELY) | `+c:u32 +10:u32 +14:u64 +1c:u32 +20:u16 +22:u16` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 28B |
| PdAreaEventMove `7c53c38a` | S2C (LIKELY) | `+c:b20` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PdAskForHitchVehicle `4b141358` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdAskForInviteSubRider `68710c07` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdAttrStatExtraGiven `7d9387e6` | S2C (LIKELY) | `+10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PdBeginTrade `5a6066cf` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdBookOpen `5c8855a7` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdBreakableAppear `230a49da` | S2C (LIKELY) | `+c:u32 +10:u32 +18:b15 +27:u8 +2f0:u16 +2f2:u16 +2f4:b12 +300:b16 +310:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 64B |
| PdCannotAcceptSharedQuest `52e34bfe` | S2C (LIKELY) | `+c:u32 +10:wstr +14:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdChaAppear `609c32dd` | S2C (LIKELY) | `+c:u32 +10:b12 +1c:u8 +1d:u8 +20:wstr +24:u32 +28:u8 +2c:u32 +30:wstr +34:u32 +38:b15 +47:u8 elem:u8 +31c:wstr +320:wstr +324:u8 +328:cnt +32c:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 77B |
| PdChaEmotion `095b7293` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdChaEsNotify `128dfebf` | S2C (LIKELY) | `+c:cnt elem:cnt elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdChaMove `2c745b79` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdChaMoveScene `5c071c53` | S2C (LIKELY) | `+c:u32 elem:u8 +1c:wstr +20:wstr +24:u8 +28:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 22B |
| PdChaMoveSceneEnd `502bdb28` | S2C (LIKELY) | `+c:b16` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PdChaMoveServer `2ab4cc9c` | S2C (LIKELY) | `+c:u64 elem:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 13B |
| PdChaMoveZone `6b6e7a05` | S2C (CONFIRMED) | `+c:b16 +1c:u32 +20:u32 +24:u32 elem:cnt +38:b12 +44:u32 elem:cnt elem:u8 +64:wstr +68:wstr +6c:u8 +70:cnt elem:u8 +78:u8 +79:u8` | CONFIRMED (관측 1회) | T2 캡처 len=73; 원본 readObject 디코딩 |
| PdChaPosNotify `5b954b15` | S2C (LIKELY) | `+c:u32 +10:u32 +14:u16 +16:u8 +17:u8 +18:u8 +1a:u16 +1c:u16 +1e:u16 +20:u8 +21:u8 +22:u8 +28:u64 +4c:u8` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 35B |
| PdChaSay `4e45f983` | S2C (LIKELY) | `+c:u32 +10:u32 +14:wstr +18:u32 +1c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PdChaSnapshots `79130c27` | S2C (LIKELY) | `elem:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 5B |
| PdChangeLevel `278b95e0` | S2C (CONFIRMED) | `+10:b15 +1f:u8 +170:vint +174:vint +178:vint +17c:vint +180:vint +184:vint` | CONFIRMED (관측 9회, 레이아웃 4종=리스트/조건부) | T2 캡처 len=27,36,37,66; 원본 readObject 디코딩 |
| PdCharActivity_Cancel `25fd51a0` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdCharActivity_Directing `353dee33` | S2C (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdCharActivity_InteractWithReactor `79972640` | S2C (LIKELY) | `+c:b28` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 32B |
| PdCharActivity_ProduceItem `74cc1a4d` | S2C (LIKELY) | `+c:b16` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PdCharActivity_UseItem `33760eb4` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdCharUseSkillError_Warp `62401033` | S2C (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PdCharacterHide `0ca3e457` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdChatChannelJoin `39451321` | S2C (LIKELY) | `+c:u8 +10:cnt` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 9B |
| PdChatChannelMsg `6bca400a` | S2C (LIKELY) | `+c:u8 +10:cnt +14:cnt +18:wstr +1c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 21B |
| PdChatChannelMsgIdCheck `7c2b9263` | S2C (LIKELY) | `+c:u8 +10:cnt +14:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 13B |
| PdChatChannelQuit `01e92566` | S2C (LIKELY) | `+c:u8 +10:cnt` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 9B |
| PdClearDailyQuest `23d24f62` | S2C (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PdCombatCondition `7e7c17b3` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdConfirmTrade_Partner `1c41f421` | S2C (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PdCoupleConnState `223aa091` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdCoupleFarewellForcible `49141a3c` | S2C (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PdCoupleRecall `5ecb2e05` | S2C (LIKELY) | `+c:b16` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PdCoupleRecallError `669ccbc3` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdCoupleRecallMoveCancel `0ace44f0` | S2C (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PdCoupleResult `51117011` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdCsEpRefresh `1e9c350c` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdCsIncomingGift `561c53da` | S2C (LIKELY) | `+c:wstr +10:wstr +14:u32 +18:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PdCsSendProductsInfo `143aaabe` | S2C (LIKELY) | `+c:u32 +10:u32 elem:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 13B |
| PdCsUnreadGift `7065c403` | S2C (CONFIRMED) | `+c:u32` | CONFIRMED (관측 1회) | T2 캡처 len=8; 원본 readObject 디코딩 |
| PdCutScene `3277431e` | S2C (LIKELY) | `+c:wstr +10:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdDecoyAppear `38d1ae6d` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8 +2e8:u16 +2ea:u16` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 28B |
| PdDuel `0c05220c` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdDuelEnd `402e702f` | S2C (LIKELY) | `+c:u32 +10:wstr +14:u32 +18:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PdDuelInvite `1aba8e55` | S2C (LIKELY) | `+c:u32 +10:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdDuelPlayerSnapshots `607db542` | S2C (LIKELY) | `elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdDuelResult `7946e869` | S2C (LIKELY) | `+c:wstr +10:u8 +14:u32 elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 17B |
| PdDuelStart `14294d36` | S2C (LIKELY) | `+c:u32 +10:wstr +14:u32 +18:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PdDunFightResult `62ea6a44` | S2C (LIKELY) | `+c:wstr +10:u32 +14:u32 elem:cnt elem:cnt elem:cnt elem:cnt elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 36B |
| PdDunGuildFightNotifyGetReady `0804577c` | S2C (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PdDunGuildFightStopWatchStart `12e497fb` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdDunHordeMissionProgressOnUpdate `6ec9ad1e` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdDunHordeResult `5174fc40` | S2C (LIKELY) | `+c:wstr elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdDunNormalMissionProgressOnEnter `6e11ef70` | S2C (LIKELY) | `elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdDunNormalMissionProgressOnUpdate `06157571` | S2C (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdDunNormalResult `41cd232d` | S2C (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdDunTowerMissionProgressOnUpdate `32391201` | S2C (LIKELY) | `+c:cnt +10:cnt` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdDunTowerNotifyGetReady `22228ef6` | S2C (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PdDunTowerResult `435f229d` | S2C (LIKELY) | `+c:wstr +10:u32 +14:u32 +18:u32 elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PdDunTowerStopWatchStart `2d02cf75` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdDunTowerStopWatchStop `68e2642f` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdDungeonClear `02869fa7` | S2C (LIKELY) | `+c:b16` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PdDungeonRankUpdate `68de6d3b` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdEndTrade `367866dd` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdEnhanceResultNotify `38888140` | S2C (LIKELY) | `+c:wstr +10:u32 +14:u32 +18:u8 +19:u8` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 18B |
| PdEnterDungeon `2d5029f6` | S2C (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdEnterEield `06a18575` | S2C (CONFIRMED) | `+c:u64` | CONFIRMED (관측 1회) | T2 캡처 len=12; 원본 readObject 디코딩 |
| PdEnterHostile `335d4e76` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdEnterPortalError `2da76a98` | S2C (LIKELY) | `elem:u8 +1c:wstr` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 9B |
| PdEnterRoom `75ae1fdf` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdErrorRelateVehicleRider `6df157fb` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdEsaleStateChanged `12ffd2db` | S2C (LIKELY) | `elem:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 5B |
| PdExpandChaCount `16463b41` | S2C (LIKELY) | `+c:u32 +10:u8 +18:b15 +27:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 25B |
| PdExtraSkillPointGiven `730f55c2` | S2C (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdFeJumpUpNotify `32ff0aa5` | S2C (LIKELY) | `elem:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 5B |
| PdFeRecommendCheck `162924bf` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdFeReturnUserNotify `33da2017` | S2C (LIKELY) | `elem:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 5B |
| PdFeRoseNpcSell `7e6de311` | S2C (LIKELY) | `+c:u32 elem:u8 +38:u32 +40:b15 +4f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 29B |
| PdFeRoseNpcSetPriceDlg `30ce1419` | S2C (LIKELY) | `+c:u32 +10:u32 elem:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 13B |
| PdFeTimeSaleUpdate `1c4aee90` | S2C (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdFeTreasureHuntResult `4a3d1152` | S2C (LIKELY) | `+c:u8 +10:wstr +14:wstr +18:u32 +1c:u32 +20:u8 +24:u32 +28:b15 +37:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 42B |
| PdFlagPlayerSnapshots `76ebf34e` | S2C (LIKELY) | `elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdFlagResult `34ef4f5d` | S2C (LIKELY) | `+c:wstr +10:u8 +14:u32 elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 17B |
| PdFunEventDataChanged `6a6a931b` | S2C (LIKELY) | `+c:u32 elem:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 9B |
| PdFunEventInit `3218383f` | S2C (CONFIRMED) | `+c:u32 +10:wstr +14:u32 +18:u32 elem:u8 elem:u8` | CONFIRMED (관측 75회) | T2 캡처 len=30,36,38,40; 원본 readObject 디코딩 |
| PdFunEventParamChanged `3987eb56` | S2C (LIKELY) | `+c:u32 elem:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 9B |
| PdFunEventRewardGive `0068dd8f` | S2C (LIKELY) | `+c:wstr +10:u32 elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdFunEventStop `0656be31` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdFunEventTimeChanged `25401218` | S2C (CONFIRMED) | `+c:b12` | CONFIRMED (관측 75회) | T2 캡처 len=16; 원본 readObject 디코딩 |
| PdGameDbReload `065f9b9d` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdGemSynth `44e2f6c1` | S2C (LIKELY) | `+c:u32 +10:u32 +18:b15 +27:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 28B |
| PdGmCommandMsg `7902fb90` | S2C (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdGmWarpZoneError `6e37103a` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdGuildApplyMsg `24a1c912` | S2C (LIKELY) | `+c:u32 +10:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdGuildArchive `520f1b03` | S2C (LIKELY) | `+10:cnt +c:cnt elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdGuildClose `5aaf1dd9` | S2C (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PdGuildCreate `2c6957fb` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdGuildCreateAgreement `7e05c84f` | S2C (LIKELY) | `+c:wstr +10:u32 +14:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdGuildEventDungeonStarted `780651a2` | S2C (LIKELY) | `+10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PdGuildInfo `1e8a46cd` | S2C (LIKELY) | `+10:cnt +c:cnt elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdGuildInvite `3ca67c28` | S2C (LIKELY) | `+c:wstr +10:u32 +14:wstr +18:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PdGuildMemberAdd `227ae048` | S2C (LIKELY) | `+c:cnt +10:u8 +14:wstr +18:u32 +1c:u16 +1e:u16 +20:u8 +22:u16 +24:b16 +34:u16 +36:u16` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 44B |
| PdGuildMemberDelete `12701944` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdGuildMemberJoined `37812c62` | S2C (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdGuildMemberOffline `15a2abca` | S2C (LIKELY) | `+c:u32 +10:u32 +14:cnt +40:cnt` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PdGuildMemberOnline `6b99da8c` | S2C (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdGuildMsg `0fa58162` | S2C (LIKELY) | `+c:u32 +10:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdGuildNotifyToAround `443c7cd0` | S2C (LIKELY) | `+c:u32 +10:u32 +14:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdGuildRegisterScore `1f168b50` | S2C (LIKELY) | `+c:u32 +10:wstr +14:u32 +18:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PdHaveLearnedSkill `28ce33aa` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdHordeDungeonStarted `20e4d57f` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdHordeSkillPointChanged `34f974fd` | S2C (LIKELY) | `+c:u32 +10:wstr +14:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdHostilePlayerEnter `4e89b0b1` | S2C (LIKELY) | `+c:cnt +10:wstr +14:cnt +18:cnt +1c:cnt` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PdHostilePlayerLeave `7df8d090` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdHubReturnMapId `33eb3646` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdIncLimitedZoneEnterCount `62359df3` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdIntelChangeState `24bdfcbf` | S2C (CONFIRMED) | `+c:b20` | CONFIRMED (관측 3회) | T2 캡처 len=24; 원본 readObject 디코딩 |
| PdIntelIdlePathMove `7708e32c` | S2C (CONFIRMED) | `+c:u32 +10:u16 +12:u16 +14:u16 +16:u16 +18:u32 +1c:u32` | CONFIRMED (관측 365회) | T2 캡처 len=24; 원본 readObject 디코딩 |
| PdInvenUseFuncItemErr `401ccc6d` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdInviteTrade2 `0ec70fcb` | S2C (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdInviteTradeRejected `095a0d45` | S2C (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdInvokeGameService `04267617` | S2C (LIKELY) | `+c:b24` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 28B |
| PdItemAppear `51bf16fc` | S2C (LIKELY) | `+c:u32 +10:u32 +14:u32 +18:u8 +1c:u32 +20:cnt +24:u8 +25:u8 +28:u16 +2a:u16` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 31B |
| PdItemGet `0852a50f` | S2C (LIKELY) | `+c:u32 +10:u32 +14:u32 +18:u32 elem:u8 +48:u32 +4c:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 26B |
| PdItemGetMsg `19fd1cb2` | S2C (LIKELY) | `+c:wstr elem:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 9B |
| PdItemOwnershipChange `6bbc8b38` | S2C (LIKELY) | `+c:u32 +10:cnt +14:u8 +15:u8` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 14B |
| PdItemSpawn `6cae70f4` | S2C (CONFIRMED) | `+c:u32 +10:u32 +14:u32 +18:u8 +1c:u32 +20:cnt +24:u8 +25:u8 +28:u16 +2a:u16 +2c:u16 +2e:u16 +30:u32` | CONFIRMED (관측 3회) | T2 캡처 len=39; 원본 readObject 디코딩 |
| PdItemSwapWithEp `4aba1bab` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8 +2e8:u32 +2ec:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 32B |
| PdLearnProfession `7caa6b0c` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdLearnRecipe `2fba7c3e` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdLeaveRoom `208500be` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdLockTrade_Partner `5f54434e` | S2C (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PdMinionModeChanged `06079327` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdNewUserEvent `3f70d043` | S2C (LIKELY) | `+c:u8 +d:u8 +10:b15 +1f:u8 elem:u8 +2ec:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 27B |
| PdNotifyBanProcessInDungeon `7857b158` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdNotifyDungeonRank `633d3689` | S2C (LIKELY) | `elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdNotifyRemoveChannelSchedule `12c10219` | S2C (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdNotifyUserTerminate `54844ed9` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdNpcAppear `379ac7e2` | S2C (CONFIRMED) | `+c:u32 +10:u32 +14:u16 +16:u16 +18:b16 +28:u8 +29:u8 +2c:cnt +30:u8 +31:u8 +34:u32 +38:u8` | CONFIRMED (관측 4회) | T2 캡처 len=45; 원본 readObject 디코딩 |
| PdNpcChangeState `6af680d4` | S2C (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdNpcCreatedNotify `3c080204` | S2C (LIKELY) | `+c:u32 +10:u32 +14:u16 +16:u16` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdNpcIdlePathMove `43066457` | S2C (LIKELY) | `+c:u32 +10:u16 +12:u16 +14:u16 +16:u16 +18:u32 +1c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PdNpcInteractAction `1ea642d9` | S2C (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdNpcInteractResponse `5cc06584` | S2C (LIKELY) | `+c:u32 +10:u32 +14:u32 +18:u32 +1c:u8 +1d:u8 +20:wstr +24:wstr elem:cnt elem:cnt +48:u8 elem:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 40B |
| PdNpcPosNotify `033889d0` | S2C (CONFIRMED) | `+c:u32 +10:u32 +14:u16 +16:u16` | CONFIRMED (관측 4회) | T2 캡처 len=16; 원본 readObject 디코딩 |
| PdNpcRemovedNotify `1b53c8dc` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdOnOpenPostBox `16097cce` | S2C (LIKELY) | `+c:u32 elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdOpenRebirthDlg `6ee3bfb1` | S2C (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdOverrideQuickSlot `16e976ab` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdPartyDisband `57fb7c71` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdPartyInviteMember2 `2fb04b3d` | S2C (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdPartyJoin `47612a7c` | S2C (LIKELY) | `+c:u32 +10:u8 +14:u32 +18:u32 +1c:u32 elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 25B |
| PdPartyJoinRequest `007fc313` | S2C (LIKELY) | `+c:wstr +10:u32 +14:u32 +18:u8` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 17B |
| PdPartyJoinRequestCancel `241b33ad` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdPartyMemberAdd `65365d55` | S2C (LIKELY) | `+c:cnt +14:u8 +15:u8 +10:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 14B |
| PdPartyMemberArchive `68a521b6` | S2C (LIKELY) | `elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdPartyMemberLeave `385dd78b` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdPartyMemberOffline `1ac1fbd7` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdPartyMemberOnline `55e4b73f` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdPartyMemberRecall `0e6ab0bd` | S2C (LIKELY) | `+c:wstr +10:b16 +20:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 36B |
| PdPartyMessage `1db934f5` | S2C (LIKELY) | `+c:u32 +10:wstr +14:u8` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 13B |
| PdPartySetLeader `45763db9` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdPartySetLootMethod `4623fef9` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdPartySetType `502e5a2a` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdPartyWantedUnregisterByForce `72041957` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdPetSayOneself `1ea49a12` | S2C (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdPlanetAddHazeCnames `75a0237e` | S2C (LIKELY) | `elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdPlanetAreaChangeResult `24844b46` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdPlanetChangeResult `1a4ffd19` | S2C (LIKELY) | `+c:u32 +10:u8 +11:u8 +12:u8` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 11B |
| PdPlanetEnter `093782cc` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdPlanetFurniAction `3ad38bc8` | S2C (LIKELY) | `+c:b16` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PdPlanetGradeUp `0beeacc6` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdPlanetInvite2 `620bcfdd` | S2C (LIKELY) | `+c:wstr +10:u32 +14:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdPlanetOp `5bcf372d` | S2C (LIKELY) | `+c:u32 elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdPlanetRemoveHazeCname `0856eeda` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdPlanetRepositionReady `4c44805b` | S2C (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdPortalAppear `6bf9aa35` | S2C (CONFIRMED) | `+c:u32 +10:u16 +12:u16 +14:u8 +18:cnt +1c:cnt +20:cnt +24:b16 +34:u32 +38:u32 +3c:u8 +3d:u8 +40:wstr` | CONFIRMED (관측 2회) | T2 캡처 len=55; 원본 readObject 디코딩 |
| PdPortalEnabled `67e87f01` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdPostUnreadList `5015f961` | S2C (LIKELY) | `elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdPracticeProfession `23087b4b` | S2C (LIKELY) | `+c:b16` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PdProduceResultNotify `64f50792` | S2C (LIKELY) | `+c:wstr +10:u32 +14:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdQuestShareNotifyAcceptance `023d3371` | S2C (LIKELY) | `+c:wstr +10:u8 +11:u8` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 10B |
| PdQuestShowDialog `264bc873` | S2C (LIKELY) | `+c:b16` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PdQuestUpdateMission `145517d5` | S2C (LIKELY) | `+c:b20` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PdReactorAppear `3d9c03c3` | S2C (CONFIRMED) | `+c:u32 +10:u32 +14:u32 +18:u16 +1a:u16 +1c:b12 +28:b16 +38:u32 +3c:u32 +40:u32 +44:wstr +48:cnt +4c:u8 +4d:u8` | CONFIRMED (관측 58회) | T2 캡처 len=70; 원본 readObject 디코딩 |
| PdReactorChangeState `7da07e33` | S2C (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdReactorCreatedNotify `4e4b3fe3` | S2C (CONFIRMED) | `+c:u32 +10:u32 +14:u16 +16:u16` | CONFIRMED (관측 58회) | T2 캡처 len=16; 원본 readObject 디코딩 |
| PdReactorRemovedNotify `2d9706bb` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdReactorSpawn `6066e26d` | S2C (LIKELY) | `+c:u32 +10:u32 +14:u32 +18:u16 +1a:u16 +1c:b12 +28:b16 +38:u32 +3c:u32 +40:u32 +44:wstr +48:cnt +4c:u8 +4d:u8 +50:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 70B |
| PdRefilledResult `631309c6` | S2C (LIKELY) | `+c:u32 +10:u32 +18:b15 +27:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 28B |
| PdRejectedHitchVehicle `60ec4926` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdRejectedInviteSubRider `10ef3ad5` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdRepeatUiMessage `42de1d84` | S2C (LIKELY) | `+c:u8 +10:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 9B |
| PdRequestMonsterCard `11c3822f` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PdRestrictedChatByGm `347542c4` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdRoomChangeMap `2b0cd67d` | S2C (LIKELY) | `+c:b32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 36B |
| PdRoomInvite `0fba99b8` | S2C (LIKELY) | `+c:u32 +10:wstr +14:b16 +24:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 32B |
| PdRoomInviteResult `77321e15` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdRoomMasterChanged `76a5b263` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdRoomMyPlayStateChanged `1f87ce52` | S2C (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdRoomPlayerChanged `2c60afc4` | S2C (LIKELY) | `+c:cnt +10:wstr +14:u8 +18:cnt +1c:u8 +1d:u8 +20:cnt +24:cnt` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 27B |
| PdRoomPlayerEnter `342d8fe8` | S2C (LIKELY) | `+c:cnt +10:wstr +14:u8 +18:cnt +1c:u8 +1d:u8 +20:cnt +24:cnt` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 27B |
| PdRoomPlayerLeave `639cafc7` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdRoomPlayerList `0c619a8e` | S2C (LIKELY) | `+c:u32 elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdRoomRecordScore `4dfc2052` | S2C (LIKELY) | `+c:b36` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 40B |
| PdRoomScore `30f23563` | S2C (LIKELY) | `elem:cnt +1c:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 9B |
| PdSetOxQuizDlg `67f58c93` | S2C (LIKELY) | `+c:wstr +10:wstr +14:u32 +18:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PdSetTradeMoney_Partner `17715673` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdSetTradeSlot_Partner `3b6d059d` | S2C (LIKELY) | `+c:u32 elem:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 9B |
| PdSkillCast `26ee8a9c` | S2C (CONFIRMED) | `+10:b15 +1f:u8 +28:cnt elem:cnt elem:u8 elem:vint +2e8:u64 +2f0:u8 +2f4:b12 +300:u8` | CONFIRMED (관측 3회) | T2 캡처 len=52,53; 원본 readObject 디코딩 |
| PdSkillIssue `7c56047c` | S2C (LIKELY) | `elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdSkillSimpleHandlerFail `559f2a79` | S2C (LIKELY) | `+c:u64 elem:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 13B |
| PdStarEmblemRegister `02beff63` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PdStarEmblemTake `5ae77347` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PdStatArchive `28f0725a` | S2C (CONFIRMED) | `+10:b15 +1f:u8 +28:cnt +3c:vint +f0:cnt +f4:u8 +f8:vint elem:u8 elem:u8 elem:u16 +118:cnt elem:u8 elem:cnt elem:u8 elem:u8` | CONFIRMED (관측 10회, 레이아웃 6종=리스트/조건부) | T2 캡처 len=28,30,31,33; 원본 readObject 디코딩 |
| PdTitleAcquired `68f5bdb2` | S2C (LIKELY) | `elem:u8 +c:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 9B |
| PdTitleExpired `72b323c1` | S2C (LIKELY) | `elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdTransferChannelError `3fea44c4` | S2C (LIKELY) | `+c:u32 +10:u32 elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdUiMessage `13c79e1f` | S2C (LIKELY) | `+c:u32 +10:wstr +14:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdUiMessage2 `7c3ee9d3` | S2C (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdUiOpen `6a224412` | S2C (LIKELY) | `+c:wstr +10:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PdUnitActivity_SkillPrecast `6334b289` | S2C (LIKELY) | `+c:u32 +10:u64 +18:u8 elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 21B |
| PdVehicleAcquired `00348166` | S2C (CONFIRMED) | `elem:u8 +c:u32 +10:u32` | CONFIRMED (관측 1회) | T2 캡처 len=13; 원본 readObject 디코딩 |
| PdVehicleExpired `7f04330d` | S2C (LIKELY) | `elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdVehicleRemoved `07431d68` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdWhisperBlocked `7eacee7e` | S2C (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdWhisperFail `6393fdac` | S2C (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdWorldBuffList `7696b68f` | S2C (CONFIRMED) | `elem:cnt elem:cnt` | CONFIRMED (관측 1회) | T2 캡처 len=12; 원본 readObject 디코딩 |
| PdZoSay `4d8e8d42` | S2C (LIKELY) | `+c:u32 +10:wstr +14:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PdZombiePlayerSnapshots `698d0934` | S2C (LIKELY) | `elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PdZombieResult `7f3813f7` | S2C (LIKELY) | `+c:wstr +10:u8 +14:u32 elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 17B |
| PdZoneEffect `637cbad1` | S2C (LIKELY) | `+c:u32 +10:wstr +14:wstr +18:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PdZoneRegisterModified `31322cac` | S2C (LIKELY) | `+c:u32 elem:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 9B |
| PhysicsProperty `0d0b799c` | UNKNOWN | `(없음)` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PiAlarmCallRandom `41e12cf9` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u32 +38:u32 +40:u64` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 40B |
| PiAlarmCallSchedule `1983858d` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:wstr +30:u64` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 28B |
| PiAttrCapsule `448f7e43` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u32 +38:u8 +3c:u32 +50:u8 elem:cnt elem:cnt elem:cnt elem:cnt elem:cnt +a4:wstr +a8:u32 elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 66B |
| PiAttrStatExtraGive `7105afc3` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u32 +38:u32 +3c:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 36B |
| PiBookOpen `7c090bac` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PiBreakableSpawn `3df9051b` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u32 +38:u32 +3c:u32 +40:u32 +44:u64` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 48B |
| PiBuffAttach `5c313671` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 25B |
| PiBuffAttachToAll `7d9af0b5` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:wstr +34:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 25B |
| PiBuffAttachToStar `233663be` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:wstr +34:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 25B |
| PiBuffAttachToZone `667cce98` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:wstr +34:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 25B |
| PiBuffCheck `4a99c4bc` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PiBuffDetach `23dcc91f` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u8 +35:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 26B |
| PiBuffDetachToZone `0adb7c46` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PiChaLevelChange `136968b1` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u8 +30:u32 +34:u8 +38:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 26B |
| PiChangeToMonster `33271776` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u32 +38:u32 +3c:u8 +3d:u8 +40:u32 +44:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 39B |
| PiChangeToNone `685f313c` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PiChangeToNpc `4615299d` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u32 +38:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 32B |
| PiChangeToReactor `28de16fe` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u32 +38:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 32B |
| PiCheckParty `5a1ffb37` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 17B |
| PiCheckPartyLeader `0ad752e0` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 17B |
| PiComment `71fd6be6` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:wstr` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PiCustomProcess `13d16845` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PiCutScene `51f7f923` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:wstr +34:wstr` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 28B |
| PiDungeonCheck `4715ee27` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u64 +34:u64` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 32B |
| PiEquipCheck `19e6db51` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PiFunEventCall `13341bf2` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:wstr +30:wstr +34:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 25B |
| PiFunEventCheck `17f92774` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:wstr` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PiGatherResource `5dd53b02` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u32 elem:cnt elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 36B |
| PiGiveDungeonReward `6eda83bf` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PiHpMpChange `65599e14` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u8 +34:u32 +38:u32 elem:u8 elem:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 31B |
| PiInvokeGameService `69710b52` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PiItemCheck `3247ff3c` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PiItemDrop `4bb3ab3b` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u32 +38:u32 +3c:u8 +40:cnt +44:u16 +46:u16 +48:u8 +49:u8 +4a:u8 +4b:u8 +4c:u8 +4d:u8 +50:u32 +54:u32 +58:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 59B |
| PiItemGive `52e0939d` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u32 +38:u32 +3c:u8 +40:cnt +44:u16 +46:u16 +48:u8 +49:u8 +4a:u8 +4b:u8 +4c:u8 +4d:u8 +50:u8 +51:u8 +54:u32 +58:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 54B |
| PiItemTake `2bbdae93` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u8 +35:u8 +36:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 27B |
| PiItemWorldDrop `3d765c35` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u32 +38:u32 +3c:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 36B |
| PiJobClassCheck `16ff18b4` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PiLearnProfession `40e0adc7` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 28B |
| PiLearnRecipe `714459f9` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PiLevelCheck `7fc5b5bd` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PiLimitedValueCheck `3a76d438` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u8 +30:u32 +34:u32 +38:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 26B |
| PiLimitedValueSet `04d46ad2` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u8 +30:u32 +34:u32 +38:u32 +3c:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 33B |
| PiMinionSpawn `6f3d998c` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u32 +38:u8 +39:u8 +3c:u32 +40:u32 +44:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 42B |
| PiMoneyDrop `74cf52f6` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 28B |
| PiMoneyTake `54d9564e` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PiMonsterAwake `73d90d24` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 25B |
| PiMonsterBuffChange `24027fe4` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 25B |
| PiMonsterCheck `43bbcc07` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 28B |
| PiMonsterMaggro `58904ad2` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u32 +38:u32 +3c:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 36B |
| PiMonsterRemove `723d0e85` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u32 +38:u32 +3c:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 33B |
| PiMonsterSpawn `74d408fa` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u32 +38:u8 +3c:u32 +40:u8 +44:u32 +48:u32 +4c:u64 +54:u32 +58:u8 +5c:u32 +60:wstr +64:wstr +68:wstr +6c:u8 +70:u32 +74:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 77B |
| PiNotice `4b543c71` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:wstr +30:u32 +34:u32 +38:u32 +3c:u32 +40:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 40B |
| PiNpcRemove `3584212c` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u32 +38:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 32B |
| PiNpcSpawn `06dadc93` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u32 +38:u32 +3c:u32 +40:u64 +48:wstr +4c:wstr +50:u32 +54:u32 +58:u32 +5c:u32 +60:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 69B |
| PiPlanetCheck `245ad4f7` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u8 +31:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 22B |
| PiPlanetCommand `7d31121a` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +30:u64 +38:u32 +3c:u32 +40:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 36B |
| PiPlanetDailyGift `225b1178` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PiPortalSpawn `36885d36` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:wstr +34:u32 +38:u32 +3c:u32 +40:u64` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 44B |
| PiProfessionXpGive `61ea549e` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 28B |
| PiQuestAchieve `38d26788` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u32 +38:u8 +39:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 30B |
| PiQuestCheckAchieve `73a8ea12` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PiQuestFilter `29e0ade1` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 28B |
| PiQuestReportDialog `4c3638a5` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PiQuestStartDialog `68477c41` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PiRandomBuffAttach `71e64b34` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 elem:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 21B |
| PiRandomEquipmentGive `2cbd9583` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u8 elem:cnt +48:u8 +4c:cnt +50:u16 +52:u16 +54:u8 +55:u8 +56:u8 +57:u8 +58:u8 +59:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 44B |
| PiRandomItemGive `603a99e0` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u32 +38:u8 +3c:u32 +50:u8 elem:cnt elem:cnt elem:cnt +84:u8 elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 51B |
| PiRandomMoneyGive `4b66c5d5` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PiRandomXpGive `3f1c72c5` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PiRank1GuildCheck `0bd811a1` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PiReactorCall `710a9a27` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u64 +38:u32 +3c:u32 +40:u64 +48:u32 +4c:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 52B |
| PiReactorRemove `0154420d` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u32 +38:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 32B |
| PiReactorSpawn `5f0f7372` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u32 +38:u32 +3c:u64 +44:wstr +48:u32 +4c:u32 +50:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 56B |
| PiRegionCheck `3412251b` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 21B |
| PiSay `78696dd2` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:wstr` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PiSkillPointGive `6927c7a9` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PiTriggerEvent `42bda8fb` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PiUiOpen `18f8ec97` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:wstr +30:wstr` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PiWarpPos `4bc6c473` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:wstr +30:u32 +34:wstr +38:wstr +3c:u8 +40:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 37B |
| PiWarpZone `3b9c7eed` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:wstr +34:u32 +38:wstr +3c:wstr +40:wstr +44:wstr +48:u8 +49:u8 +4c:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 50B |
| PiWorldBuffAttach `520b4c11` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 25B |
| PiWorldBuffDetach `19b6debf` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PiZoMoneyDrop `69a82821` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u32 +30:u32 +34:u32 +38:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 32B |
| PiZoneEffect `6478be56` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:wstr +30:wstr +34:u32 +38:u32 +3c:u32 +40:wstr +44:wstr` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 44B |
| PiZoneFilter `64f80a1d` | — (DTTB 액션, 네트워크 미관측) | `+8:wstr elem:cnt elem:cnt +2c:u8 +30:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 21B |
| PopupMenu `69e8cfab` | UNKNOWN | `(없음)` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PqAchvInit `1f9285c1` | C2S (CONFIRMED) | `+c:b0` | CONFIRMED (관측 1회) | T2 캡처 len=4; 원본 readObject 디코딩 |
| PqAchvReceiveReward `13687221` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqActivateLatentAbility `1ca3d56a` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqAttendanceReward `53c01739` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqAuthLogin `0ee91300` | C2S (CONFIRMED) | `+c:b12` | CONFIRMED (관측 1회) | T2 캡처 len=16; 원본 readObject 디코딩 |
| PqBingoReceiveReward `036f5804` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqBingoStamp `55067395` | C2S (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PqCavenMove `3d05c951` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqCavenRemove `56dbc2c4` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqChaCheckName `30613e38` | C2S (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqChaCreate `14855ef7` | C2S (LIKELY) | `+c:b32 +2c:wstr +30:u32 +34:u8 +38:u32 +3c:u32 +40:u8 +44:u32 +48:u8` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 59B |
| PqChaDelete `7f58e066` | C2S (LIKELY) | `+c:b36` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 40B |
| PqChaList `42dc33b9` | C2S (CONFIRMED) | `+c:b0` | CONFIRMED (관측 1회) | T2 캡처 len=4; 원본 readObject 디코딩 |
| PqChaOut `2c8fdcf3` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PqChaRename `10d49399` | C2S (LIKELY) | `+c:u32 +10:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqChaRestore `0091ce73` | C2S (LIKELY) | `+c:b36` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 40B |
| PqChaSelect `4be18ef7` | C2S (CONFIRMED) | `+c:b44` | CONFIRMED (관측 1회) | T2 캡처 len=48; 원본 readObject 디코딩 |
| PqChaTransport `0338cd2e` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqChangeJobClass `3f3347cc` | C2S (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PqChangeLevelByGm `2aa1cdb0` | C2S (LIKELY) | `+c:wstr +10:u32 +14:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PqChangeQuickSlot `3b7f7e9a` | C2S (LIKELY) | `+c:u32 elem:u8 +14:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 13B |
| PqChannelInfo `0ffc1e90` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqChatChannelMissingMsg `0ee1db25` | C2S (LIKELY) | `+c:u8 +10:cnt +14:u32 +18:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 17B |
| PqCsCheckCoupon `3274001d` | C2S (LIKELY) | `elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqCsCheckGiftTarget `2f14de78` | C2S (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqCsCheckProducts `6f362f3b` | C2S (LIKELY) | `+c:b20` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PqCsGetBalance `0e752f97` | C2S (CONFIRMED) | `+c:b0` | CONFIRMED (관측 1회) | T2 캡처 len=4; 원본 readObject 디코딩 |
| PqCsGetInventory `73747717` | C2S (CONFIRMED) | `+c:b0` | CONFIRMED (관측 2회) | T2 캡처 len=4; 원본 readObject 디코딩 |
| PqCsItemSwapWithEp `213a66a8` | C2S (LIKELY) | `elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqCsPickUpOnce `4fbea06e` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqCsPurchaseGift `1f646d42` | C2S (LIKELY) | `+c:u32 +10:wstr +14:wstr elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PqCsPurchaseItem `01dbb905` | C2S (LIKELY) | `elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqCsPurchaseItemByEp `25bccaa7` | C2S (LIKELY) | `elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqCsRefund `269f3a29` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqCsUseCoupon `4b68da1c` | C2S (LIKELY) | `elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqDecomposeItem `312ba7c3` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqDecomposeMagicStone `51d83f48` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqDecomposeOverlayItem `7eb9d0b3` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqDtEvent `55624d29` | C2S (LIKELY) | `+c:b16` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PqEcho `24b2af86` | C2S (LIKELY) | `+c:cnt +10:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqEnchantItem `62b73c0b` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqEnhanceItem `7e2873a0` | C2S (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PqEnhanceMonsterCard `6f7a84bd` | C2S (LIKELY) | `+c:u32 elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqEnhanceScroll `1332f4ba` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqEsaleItemOperation `4c0759a9` | C2S (LIKELY) | `+10:u64 +18:u8 +1c:u32 elem:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 18B |
| PqEsaleLatestPrice `274c60b7` | C2S (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PqEsaleQueryMySales `3bc9ea03` | C2S (CONFIRMED) | `+c:b0` | CONFIRMED (관측 1회) | T2 캡처 len=4; 원본 readObject 디코딩 |
| PqEsaleRegister `692d006e` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqEsaleSearch `2245abf3` | C2S (CONFIRMED) | `+c:u32 +10:cnt +14:cnt +18:u8 +19:u8 +1a:u8 +1c:u32 +20:wstr +24:u32 +28:u8 +29:u8 +2c:cnt +30:u8 +31:u8` | CONFIRMED (관측 1회) | T2 캡처 len=39; 원본 readObject 디코딩 |
| PqExchangeItem `0d6a1897` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqFeJumpUpRewardAccept `0679a360` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PqFeRecommendSet `19ea1166` | C2S (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqFeReturnUserReward `0d51fdaa` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PqFeTimeSaleRemainAll `2b531ce1` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqFlagShopPurchase `08e04f64` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqGemAttach `170fa253` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqGemDetach `5ebb3501` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqGemSocketExtend `76c4e97b` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqGetRoomReward `1e14663f` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PqGetSpecialDungeonReward `02c1cec5` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PqGsxsData `7caeb492` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PqGuildApplyConfirm `5e5b95c4` | C2S (LIKELY) | `+c:u32 +10:u32 elem:u8 +18:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 14B |
| PqGuildApplyList `339ed59a` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqGuildApplyMember `5a33ab96` | C2S (LIKELY) | `+c:u32 +10:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqGuildFightCurServerTime `4dbfb572` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PqGuildFightList `29d1ecdc` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqGuildFightReward `1a7c432d` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqGuildLevelUp `48dfa4ad` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PqGuildSearch `14c7ccfa` | C2S (LIKELY) | `+c:wstr +10:wstr +24:u8 +14:cnt +18:cnt +1c:cnt +20:cnt +30:u32 +34:u8 +25:u8 +28:cnt +2c:u8` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 40B |
| PqHatcheryEmpty `20ba55a0` | C2S (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PqHatcheryFood `469ce08b` | C2S (LIKELY) | `+c:b20` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PqHatcheryGetPet `18bded36` | C2S (LIKELY) | `+10:u64 +18:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PqHitchVehicle `226ee315` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqHsSvr `61611783` | C2S (LIKELY) | `elem:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 5B |
| PqIncreaseSafety `12fc9815` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqInvenDeposit `3b36b325` | C2S (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PqInvenItemLock `721028d7` | C2S (LIKELY) | `+c:b20` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PqInvenMove `7786440a` | C2S (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PqInvenRemove `3fd870fd` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqInvenSort `0eab2797` | C2S (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PqInvenUnsealCashItem `61c823d5` | C2S (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PqInvenUse `4cea000e` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqInvenUseAttrCapsule `07cf440e` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqInvenWithdraw `00473963` | C2S (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PqInviteSubRider `7e65cd44` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqInviteTrade `5564edda` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqItemGet `5038abc2` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqItemIdentify `047f6780` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqItemUnidentify `74d858b9` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqKeyAuthRequest `258008e9` | C2S (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqLearnProfession `2e044bbf` | C2S (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PqLearnRecipe `5a20eff1` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqLogin `40c38368` | C2S (CONFIRMED) | `+c:u32 +10:wstr +14:wstr +18:u64 +20:u32 +24:u32` | CONFIRMED (관측 1회) | T2 캡처 len=78; 원본 readObject 디코딩 |
| PqLoginBot `4602a59f` | C2S (LIKELY) | `+c:b32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 36B |
| PqMagicStoneAttach `6e7dde7e` | C2S (LIKELY) | `+c:u32 elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqMagicStoneMove `05efce2a` | C2S (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PqMagicStoneUpgrade `1513c823` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqMonsterCardBookOpen `6953d19c` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PqMonsterCardBookOpenDeckSlot `3d0d8e23` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqOverlayExtender `24eb5256` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqPartyWantedGetItems `146f1cbe` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqPartyWantedRegister `4c50c5b7` | C2S (LIKELY) | `+c:u8 +d:u8 +e:u8 +10:wstr +14:u8` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqPartyWantedUnregister `40e236f0` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PqPetAbilityReset `041c58e3` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqPetCompose `228ff8f4` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqPetDelete `33a224c9` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqPetEggToHatchery `23fc1fee` | C2S (LIKELY) | `+c:b20` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PqPetExpandMyPets `4f16d098` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqPetFeed `51e1139c` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqPetFeedItemSet `3a1f0d93` | C2S (LIKELY) | `elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqPetPlayWith `37811e78` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqPetPresentGet `7bf94c99` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqPetProduce `21ae8762` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqPetRepresentativeSet `4f57e3a7` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqPetSummon `7174131f` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqPetUnsummon `1425fbd8` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqPetWake `66e2b3c2` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqPlanetAreaCommand `6f61e2a5` | C2S (LIKELY) | `+c:b20` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PqPlanetBoardDelete `5fe51ed8` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqPlanetBoardLoad `012363b3` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqPlanetBoardPost `3b50ab2d` | C2S (LIKELY) | `+c:u32 +10:u32 +14:wstr +18:u8 +19:u8` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 18B |
| PqPlanetChangeFlag `34ca05b5` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqPlanetCreate `51daea75` | C2S (LIKELY) | `+c:wstr +10:u8 +11:u8 +12:u8` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 11B |
| PqPlanetDeployingFurniRecall `3c314e2d` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqPlanetFurniAdd `6679969c` | C2S (LIKELY) | `+c:b24` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 28B |
| PqPlanetFurniBatchRecall `17c1bd06` | C2S (LIKELY) | `elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqPlanetGetRanking `44c9ff99` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqPlanetGiveHeartSticker `6e879181` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PqPlanetInvite1 `328d9a0f` | C2S (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqPlanetLeave `630d165e` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PqPlanetLevelUp `2f6337a6` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PqPlanetMemberAdd `7116494e` | C2S (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqPlanetMemberRemove `74bf1277` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqPlanetReposition `7859e855` | C2S (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqPostDiscard `0dcacdfd` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqPostDiscardAll `7a894a84` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PqPostGetAllAttachments `5c4887a4` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqPostGetAttachedItem `4c63f8ec` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqPostGetAttachedMoney `70fc3467` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqPostRead `41f556d7` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqPostSend `70892ac9` | C2S (LIKELY) | `+c:wstr +10:wstr +14:wstr +18:u32 elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PqProduceFromRecipe `65fd14f7` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqQueryDungeonRanking `114bf603` | C2S (LIKELY) | `+c:b16` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PqQueryDungeonRankingFirstTime `39f4935a` | C2S (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PqQueryDungeonStatus `2eaa4685` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqQueryRoomList `5d0f8060` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqQuestAccept `623fe709` | C2S (LIKELY) | `+c:u32 +10:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqQuestCancel `0583c1fb` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqQuestReport `44d24f75` | C2S (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PqQuestShare `2d45ca1e` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqReactorTrigger `5d528857` | C2S (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PqRepair `701bc1ee` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqRequestFunEventList `20816787` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqResetIndun `5309b76a` | C2S (LIKELY) | `+c:cnt` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqSafePinChange `06b0a797` | C2S (LIKELY) | `+c:b64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 68B |
| PqSafePinCheck `55a5a7a1` | C2S (LIKELY) | `+c:b32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 36B |
| PqSafePinInit `4b906dd7` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PqSafePinRegister `2837220a` | C2S (LIKELY) | `+c:b32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 36B |
| PqSafePinUnregister `003999c3` | C2S (LIKELY) | `+c:b32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 36B |
| PqSchoolSkillLearn `27bc0268` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqSetTradeMoney `773bf5dd` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqSetTradeSlot `6f2c27e1` | C2S (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PqShopBuy `543b4c8f` | C2S (LIKELY) | `+c:b20` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PqShopRebuy `653a91dc` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqShopSell `162cb909` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqShowChaInfo `1eb7996c` | C2S (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqShowChaInfoToTarget `2ed3b158` | C2S (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqStarEmblemRanking `1ecc0509` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqSwapQuickSlot `12e2c117` | C2S (LIKELY) | `+c:u32 elem:u8 +14:cnt +18:u32 elem:u8 +20:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 22B |
| PqSyncDateTime `6c388fd7` | C2S (CONFIRMED) | `+c:b0` | CONFIRMED (관측 2회) | T2 캡처 len=4; 원본 readObject 디코딩 |
| PqSyncTick `764f67d9` | C2S (CONFIRMED) | `+c:u32` | CONFIRMED (관측 16회) | T2 캡처 len=8; 원본 readObject 디코딩 |
| PqUnbindItem `4aad1eaa` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqUnlearnProfession `77dfe4c6` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqUserPin2Change `5117f399` | C2S (LIKELY) | `+c:b64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 68B |
| PqUserPin2Check `1da13b1f` | C2S (LIKELY) | `+c:b32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 36B |
| PqUserPin2Init `0d021ad9` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PqUserPin2Register `1cb48d0c` | C2S (LIKELY) | `+c:b32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 36B |
| PqUserPin2Unregister `37ada3c5` | C2S (LIKELY) | `+c:b32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 36B |
| PqWarpPointGetByCname `238adac8` | C2S (LIKELY) | `+c:wstr +10:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PqWayPoint `402ffa42` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqWhoIs `6a0c5767` | C2S (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PqWorldLeave `05a04686` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PqWorldList `0fd1640f` | C2S (CONFIRMED) | `+c:b0` | CONFIRMED (관측 1회) | T2 캡처 len=4; 원본 readObject 디코딩 |
| PqWorldMoveIn `2ef383e7` | C2S (CONFIRMED) | `+c:u32 elem:u8` | CONFIRMED (관측 1회) | T2 캡처 len=9; 원본 readObject 디코딩 |
| PqWorldSelect `3b97f44d` | C2S (CONFIRMED) | `+c:u32` | CONFIRMED (관측 1회) | T2 캡처 len=8; 원본 readObject 디코딩 |
| PrAchvInit `72ac43c2` | S2C (CONFIRMED) | `+c:b0` | CONFIRMED (관측 2회) | T2 캡처 len=4; 원본 readObject 디코딩 |
| PrAchvReceiveReward `0e10f660` | S2C (LIKELY) | `+c:u32 +10:u32 +18:b15 +27:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 28B |
| PrActivateLatentAbility `0773baa9` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrAttendanceReward `22f7933a` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrAuthLogin `403fd53f` | S2C (CONFIRMED) | `+c:b12` | CONFIRMED (관측 1회) | T2 캡처 len=16; 원본 readObject 디코딩 |
| PrBingoReceiveReward `3726e385` | S2C (LIKELY) | `+c:u32 +10:u32 +18:b15 +27:u8 +2f0:cnt +2f4:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 36B |
| PrBingoStamp `3b9f4116` | S2C (LIKELY) | `+c:u32 +10:u32 +14:u8 +18:b15 +27:u8 +2f0:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 33B |
| PrCavenMove `6e5c8b90` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrCavenRemove `63f75583` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrChaCheckName `7ce95b39` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PrChaCreate `45dc2136` | S2C (LIKELY) | `+c:u32 +10:cnt +14:u16 +18:wstr +1c:u16 +1e:u16 +20:u8 +22:u16 +24:u16 +26:u8 +27:u8 +28:cnt +2c:b16 elem:u8 elem:u8 elem:u8 elem:u8 elem:u8 elem:u8 elem:u8 elem:u8 elem: …` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 79B |
| PrChaDelete `30afa2a5` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PrChaList `65ede578` | S2C (CONFIRMED) | `+c:u32 elem:cnt elem:cnt elem:u16 elem:wstr elem:u16 elem:u16 elem:u8 elem:u16 elem:u16 elem:u8 elem:u8 elem:cnt elem:b16 elem:u8 elem:cnt elem:u8 elem:cnt elem:u16 +55c: …` | CONFIRMED (관측 1회) | T2 캡처 len=133; 원본 readObject 디코딩 |
| PrChaOut `02bacb74` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PrChaRename `422b55d8` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PrChaRestore `672a9bf4` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PrChaSelect `7d385136` | S2C (CONFIRMED) | `+c:u32 +10:b15 +1f:u8 +34:u8 elem:u8 +3c:vint +40:vint elem:u16 elem:u16 elem:u16 elem:u16 elem:u16 elem:u16 +90:cnt +2e8:u16 +2ec:wstr +2f0:u32 +2f4:u8 elem:cnt elem:cnt …` | CONFIRMED (관측 1회) | T2 캡처 len=3258; 원본 readObject 디코딩 |
| PrChaTransport `4fc0ea2f` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrChangeJobClass `0ffaf44d` | S2C (LIKELY) | `+c:u8 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 21B |
| PrChangeLevelByGm `3846416f` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PrChangeQuickSlot `4923f259` | S2C (CONFIRMED) | `<decode error: Invalid memory read (UC_ERR_READ_UNMAPPE>` | CONFIRMED (관측 11회, 레이아웃 2종=리스트/조건부) | T2 캡처 len=14; 원본 readObject 디코딩 |
| PrChannelInfo `1d17b14f` | S2C (LIKELY) | `+c:u32 elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PrChatChannelMissingMsg `79b1c064` | S2C (LIKELY) | `+c:u8 +10:cnt +14:u32 elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 17B |
| PrCsCheckCoupon `24f4235c` | S2C (LIKELY) | `+c:u32 elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PrCsCheckGiftTarget `29bd62b7` | S2C (LIKELY) | `+c:u32 +10:wstr +14:u32 +18:u8 +19:u8 +1a:u16` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PrCsCheckProducts `7cdaa2fa` | S2C (LIKELY) | `+c:b20` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrCsGetBalance `5afd4c98` | S2C (CONFIRMED) | `+c:b12` | CONFIRMED (관측 2회) | T2 캡처 len=16; 원본 readObject 디코딩 |
| PrCsGetInventory `443c2398` | S2C (CONFIRMED) | `+c:u32 elem:cnt elem:cnt elem:cnt elem:u8 elem:wstr elem:u32 elem:wstr elem:u16 elem:u16 elem:u16 elem:u16 elem:u8 elem:u8 elem:u8 elem:wstr elem:cnt elem:cnt` | CONFIRMED (관측 3회) | T2 캡처 len=126; 원본 readObject 디코딩 |
| PrCsItemSwapWithEp `7071e2a9` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8 +2e8:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 28B |
| PrCsPickUpOnce `1c46bd6f` | S2C (LIKELY) | `+c:u32 +10:u32 +18:b15 +27:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 28B |
| PrCsPurchaseGift `702c19c3` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PrCsPurchaseItem `52a36586` | S2C (LIKELY) | `elem:cnt +1c:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PrCsPurchaseItemByEp `59745628` | S2C (LIKELY) | `elem:cnt +1c:u32 +20:b15 +2f:u8 +2f8:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 32B |
| PrCsRefund `79b8f82a` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PrCsUseCoupon `58846cdb` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PrDecomposeItem `23abcb02` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrDecomposeMagicStone `17849407` | S2C (LIKELY) | `+c:u32 elem:u8 +38:b15 +47:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 25B |
| PrDecomposeOverlayItem `78e1abb4` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrDtEvent `7873fee8` | S2C (LIKELY) | `+c:u32 +10:u32 +14:u32 +18:u32 +1c:u32 +20:b15 +2f:u8 +2f8:wstr +2fc:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 48B |
| PrEcho `689f0e87` | S2C (LIKELY) | `+c:cnt +10:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PrEnchantItem `6fd2ceca` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrEnhanceItem `0b44065f` | S2C (LIKELY) | `+c:u32 +10:u32 +18:b15 +27:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 28B |
| PrEnhanceMonsterCard `2332103e` | S2C (LIKELY) | `+c:u32 +10:u8 +18:b15 +27:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 25B |
| PrEnhanceScroll `05b317f9` | S2C (LIKELY) | `+c:u32 +10:u32 +18:b15 +27:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 28B |
| PrEsaleItemOperation `7fbee52a` | S2C (LIKELY) | `+c:u32 +10:u64 +18:b15 +27:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 32B |
| PrEsaleLatestPrice `7683dcb8` | S2C (LIKELY) | `+c:b16` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PrEsaleQueryMySales `36726e42` | S2C (CONFIRMED) | `elem:cnt` | CONFIRMED (관측 1회) | T2 캡처 len=8; 원본 readObject 디코딩 |
| PrEsaleRegister `5bad23ad` | S2C (LIKELY) | `+c:u32 elem:u8 +18:b15 +27:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 25B |
| PrEsaleSearch `2f613eb2` | S2C (CONFIRMED) | `+c:u8 +10:u32 +14:u32 elem:cnt` | CONFIRMED (관측 1회) | T2 캡처 len=17; 원본 readObject 디코딩 |
| PrExchangeItem `59f23598` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrFeJumpUpRewardAccept `00a17e61` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PrFeRecommendSet `6ab1bde7` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrFeReturnUserReward `4109892b` | S2C (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PrFeTimeSaleRemainAll `70ff71a0` | S2C (LIKELY) | `+c:u32 elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PrFlagShopPurchase `5817cb65` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PrGemAttach `48666492` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrGemDetach `1011f740` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrGemSocketExtend `04695d3a` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrGetRoomReward `1094897e` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrGetSpecialDungeonReward `58f50484` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrGsxsData `4fc87293` | S2C (LIKELY) | `elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PrGuildApplyConfirm `59041a03` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PrGuildApplyList `0466821b` | S2C (LIKELY) | `+c:u32 elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PrGuildApplyMember `296b2797` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PrGuildFightCurServerTime `23f2eb31` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PrGuildFightList `7a99995d` | S2C (LIKELY) | `+c:u32 +10:u32 elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PrGuildLevelUp `1567c1ae` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrGuildSearch `21e35fb9` | S2C (LIKELY) | `+c:u8 +10:u32 +14:u32 elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 17B |
| PrHatcheryEmpty `133a78df` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrHatcheryFood `1324fd8c` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrHatcheryGetPet `698599b7` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrHitchVehicle `6ef70016` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PrHsSvr `778d78c2` | S2C (LIKELY) | `elem:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 5B |
| PrIncreaseSafety `63c44496` | S2C (LIKELY) | `+c:u32 +10:u32 +18:b15 +27:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 28B |
| PrInvenDeposit `07bed026` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrInvenItemLock `64904c16` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrInvenMove `28dd0649` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrInvenRemove `4cf403bc` | S2C (LIKELY) | `+c:u8 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 21B |
| PrInvenSort `4001e9d6` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8 elem:cnt +2f8:u32 +2fc:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 36B |
| PrInvenUnsealCashItem `27747894` | S2C (LIKELY) | `+c:u32 +10:u32 +18:u64 +20:b15 +2f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 36B |
| PrInvenUse `2003be0f` | S2C (LIKELY) | `+c:u8 +10:u32 elem:u8 +28:b15 +37:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 26B |
| PrInvenUseAttrCapsule `4d7b98cd` | S2C (LIKELY) | `+c:u32 +10:u32 elem:u8 +40:b15 +4f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 29B |
| PrInvenWithdraw `72c75ca2` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrInviteSubRider `4f2d79c5` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PrInviteTrade `62808099` | S2C (LIKELY) | `+c:u32 +10:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PrItemGet `734a5d81` | S2C (LIKELY) | `+c:u32 +10:u32 +14:u32 +18:u32 elem:u8 +48:u32 +4c:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 26B |
| PrItemIdentify `51078481` | S2C (LIKELY) | `+c:u8 +d:u8 +10:u32 +18:b15 +27:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 26B |
| PrItemUnidentify `45a0053a` | S2C (LIKELY) | `+c:u8 +10:u32 +18:b15 +27:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 25B |
| PrKeyAuthRequest `7647b56a` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PrLearnProfession `3ba8bf7e` | S2C (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PrLearnRecipe `673c82b0` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PrLogin `56efe4a7` | S2C (CONFIRMED) | `+c:u32 +10:u32 +14:u16 +16:u32 +1c:u32 +20:wstr +24:u8 +26:u16 +28:u8 +2c:u32 +30:u8 +32:u32 +36:u8 +37:u8 elem:cnt +48:cnt +4c:cnt +50:cnt elem:cnt elem:cnt elem:cnt ele …` | CONFIRMED (관측 1회) | T2 캡처 len=159; 원본 readObject 디코딩 |
| PrLoginBot `191c63a0` | S2C (LIKELY) | `+c:u32 +10:u32 +14:wstr +18:wstr +1c:u32 +20:u8 +24:cnt +28:cnt +4c:cnt +64:cnt +50:cnt +68:cnt +54:cnt +6c:cnt +58:cnt +70:cnt +5c:cnt +74:cnt +60:cnt +78:cnt +2c:cnt +3 …` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 311B |
| PrMagicStoneAttach `3db55a7f` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrMagicStoneMove `56b77aab` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrMagicStoneUpgrade `0fbc4c62` | S2C (LIKELY) | `+c:u32 +10:u32 +14:u32 +18:b15 +27:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 32B |
| PrMonsterCardBookOpen `2f00265b` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrMonsterCardBookOpenDeckSlot `1d46a4e2` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrOverlayExtender `328fc615` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrPartyWantedGetItems `5a1b717d` | S2C (LIKELY) | `+c:u32 +10:u32 +14:u32 elem:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 17B |
| PrPartyWantedRegister `11fd1a76` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PrPartyWantedUnregister `2bb21c2f` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PrPetAbilityReset `11c0cca2` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrPetCompose `0928c675` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8 +2e8:u8 +2ec:u32 +2f0:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 33B |
| PrPetDelete `64f8e708` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrPetEggToHatchery `73339bef` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrPetExpandMyPets `5cbb4457` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrPetFeed `74f2c55b` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrPetFeedItemSet `0ae6ba14` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PrPetPlayWith `449cb137` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PrPetPresentGet `6e796fd8` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrPetProduce `084754e3` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrPetRepresentativeSet `497fbea8` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PrPetSummon `22cad55e` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrPetUnsummon `21418e97` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrPetWake `09f46581` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrPlanetAreaCommand `6a0a66e4` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrPlanetBoardDelete `5a8da317` | S2C (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PrPlanetBoardLoad `0ec7d772` | S2C (LIKELY) | `+c:u32 +10:u32 elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PrPlanetBoardPost `48f51eec` | S2C (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PrPlanetChangeFlag `040181b6` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PrPlanetCreate `1e630776` | S2C (LIKELY) | `+c:u32 +10:u8 +11:u8 +12:u8` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 11B |
| PrPlanetDeployingFurniRecall `1c0b97ae` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrPlanetFurniAdd `3741431d` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrPlanetFurniBatchRecall `462a2787` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrPlanetGetRanking `14017b9a` | S2C (LIKELY) | `+c:u32 +10:u8 +14:u32 elem:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 14B |
| PrPlanetGiveHeartSticker `1ceffc02` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PrPlanetInvite1 `250dbd4e` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PrPlanetLeave `7028a91d` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PrPlanetLevelUp `21e35ae5` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PrPlanetMemberAdd `7ebabd0d` | S2C (LIKELY) | `+c:u32 +10:u32 +14:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PrPlanetMemberRemove `28769df8` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PrPlanetReposition `47916456` | S2C (LIKELY) | `+c:wstr +10:u8` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 9B |
| PrPostChanged `6aa2b4f2` | S2C (LIKELY) | `+c:u32 elem:u8 +18:b15 +27:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 25B |
| PrPostDiscard `1ae660bc` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PrPostDiscardAll `4b50f705` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PrPostRead `150f14d8` | S2C (LIKELY) | `elem:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 5B |
| PrPostSend `43a2e8ca` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrProduceFromRecipe `60a59936` | S2C (LIKELY) | `+c:u32 +10:u8 +18:b15 +27:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 25B |
| PrQueryDungeonRanking `56f84ac2` | S2C (LIKELY) | `+c:u32 +10:u32 +14:u32 +18:u32 elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrQueryDungeonRankingFirstTime `7ec02c5b` | S2C (LIKELY) | `+c:u32 +10:u32 +14:u32 +18:u32 elem:u8 elem:cnt +30:u32` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 29B |
| PrQueryDungeonStatus `6261d206` | S2C (LIKELY) | `+c:u32 +10:cnt +14:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PrQueryRoomList `4f8fa39f` | S2C (LIKELY) | `+c:u32 +10:u32 +14:u32 elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PrQuestAccept `6f5b79c8` | S2C (CONFIRMED) | `+c:u32 +10:u32 +14:u32 +18:b15 +27:u8` | CONFIRMED (관측 5회) | T2 캡처 len=32; 원본 readObject 디코딩 |
| PrQuestCancel `129f54ba` | S2C (LIKELY) | `+c:u32 +10:u8 +18:b15 +27:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 25B |
| PrQuestReport `51ede234` | S2C (LIKELY) | `+c:u32 +10:u32 +14:u32 +18:u32 +20:b15 +2f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 36B |
| PrQuestShare `13de979f` | S2C (LIKELY) | `elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PrReactorTrigger `2e1a34d8` | S2C (LIKELY) | `+c:u8 +10:u32 +14:u32 +18:u32 +1c:u32 +20:u32 elem:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 26B |
| PrRepair `4646b06f` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrRequestFunEventList `662dbc46` | S2C (LIKELY) | `+c:u8 elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 9B |
| PrResetIndun `39a284eb` | S2C (LIKELY) | `+c:cnt +10:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PrSafePinChange `7930cad6` | S2C (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PrSafePinCheck `222dc4a2` | S2C (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PrSafePinInit `58ac0096` | S2C (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PrSafePinRegister `35db95c9` | S2C (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PrSafePinUnregister `7ae21e02` | S2C (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PrSchoolSkillLearn `76f37e69` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrSetTradeMoney `69bc191c` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PrSetTradeSlot `3bb444e2` | S2C (LIKELY) | `+c:b16` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PrShopBuy `774cfe4e` | S2C (LIKELY) | `+c:u32 elem:u8 +38:b15 +47:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 25B |
| PrShopRebuy `1691541b` | S2C (LIKELY) | `+c:u32 elem:u8 +38:b15 +47:u8 +310:u8 +314:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 30B |
| PrShopSell `6946770a` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8 +2e8:u8 +2ec:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 29B |
| PrShowChaInfo `2bd32c2b` | S2C (LIKELY) | `+c:u8 +10:wstr +14:u8 +18:b15 +27:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 26B |
| PrStarEmblemRanking `19748948` | S2C (LIKELY) | `+c:u32 elem:u8 elem:u8 +18:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 14B |
| PrSwapQuickSlot `0562e456` | S2C (LIKELY) | `+c:u8 +10:u32 elem:u8 +18:cnt +1c:u32 elem:u8 +24:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 23B |
| PrSyncDateTime `38c0acd8` | S2C (CONFIRMED) | `+c:u32` | CONFIRMED (관측 2회) | T2 캡처 len=8; 원본 readObject 디코딩 |
| PrSyncTick `496925da` | S2C (CONFIRMED) | `+c:u64` | CONFIRMED (관측 16회) | T2 캡처 len=12; 원본 readObject 디코딩 |
| PrUnbindItem `3145ec2b` | S2C (LIKELY) | `+c:u32 +10:b15 +1f:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PrUnlearnProfession `72886905` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PrUserPin2Change `21dfa01a` | S2C (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PrUserPin2Check `10215e5e` | S2C (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PrUserPin2Init `598a37da` | S2C (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PrUserPin2Register `6bec090d` | S2C (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PrUserPin2Unregister `6b652f46` | S2C (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PrWarpPointGetByCname `69372f87` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PrWayPoint `1349b843` | S2C (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PrWhoIs `0038b8a6` | S2C (LIKELY) | `+c:u8 +10:wstr +14:u8 +15:u8 +16:u16 +18:u8 +20:b16` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 30B |
| PrWorldLeave `6c391407` | S2C (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PrWorldList `4128264e` | S2C (CONFIRMED) | `elem:cnt elem:u16 elem:wstr elem:u16 elem:u8 elem:u8` | CONFIRMED (관측 1회) | T2 캡처 len=26; 원본 readObject 디코딩 |
| PrWorldMoveIn `3c0f16a6` | S2C (CONFIRMED) | `+c:u32` | CONFIRMED (관측 1회) | T2 캡처 len=8; 원본 readObject 디코딩 |
| PrWorldSelect `48b3870c` | S2C (CONFIRMED) | `+c:u32 +10:u64 elem:u8` | CONFIRMED (관측 1회) | T2 캡처 len=17; 원본 readObject 디코딩 |
| ProcedureItem `59497846` | S2C (LIKELY) | `+8:wstr elem:cnt elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PtiImage `77287336` | UNKNOWN | `(없음)` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PtiText `4bea4ad2` | UNKNOWN | `(없음)` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PuAchvActivateDuplicate `2cc16ae3` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuAchvCompleteStMission `56af25bd` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuChaBadReportChat `6800d2ba` | C2S (LIKELY) | `+c:wstr +10:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuChaDeleteComplete `621ad7fb` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuChaDeleteCompleteError `40e5d54d` | C2S (LIKELY) | `+c:u32 +10:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuChaEmotion `59811824` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuChaEnterServer `5b561ea4` | C2S (LIKELY) | `elem:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 5B |
| PuChaEsNotify `7162bd6e` | C2S (LIKELY) | `+c:b12 +18:u8 +1c:cnt elem:cnt elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 29B |
| PuChaMoveSceneProgress `1d0395f1` | C2S (LIKELY) | `+c:b16` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PuChaMoveZoneAck `2cd696d5` | C2S (CONFIRMED) | `+c:b16` | CONFIRMED (관측 1회) | T2 캡처 len=20; 원본 readObject 디코딩 |
| PuChaPosNotify `709f3826` | C2S (CONFIRMED) | `+c:u32 +10:u16 +12:u8 +14:u32 +18:u8 +20:u8 +22:u16 +24:u16 +26:u16 +28:u8 +29:u8 +2a:u8 +30:u64 +54:u8` | CONFIRMED (관측 35회, 레이아웃 2종=리스트/조건부) | T2 캡처 len=35,36; 원본 readObject 디코딩 |
| PuChaSay `071fd014` | C2S (LIKELY) | `+c:u32 +10:wstr +14:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PuChangeAutoSortInBag `4bc40981` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuChangeAutoTargetFix `1aa8a780` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuChangeChaOption `03786afc` | C2S (LIKELY) | `elem:cnt +14:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuChangeTitle `5ee97243` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuCharActivity_Cancel `466ef24f` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PuCharActivity_Directing `4a2d00c4` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuCharActivity_InteractWithReactor `44059e51` | C2S (LIKELY) | `+c:b24` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 28B |
| PuCharActivity_ProduceItem `26b8f45e` | C2S (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PuCharActivity_SkillPrecast `1a32e7a6` | C2S (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PuCharActivity_UseItem `501b99c5` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuCharDetachBuff `376acf61` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuCharRebirth `0fa3bdb1` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuCharUseSkill_AreaEvent `79b796d3` | C2S (LIKELY) | `+c:u64 +14:u32 +18:u32 +1c:u16 +1e:u16 +20:b12 +2c:u8` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 37B |
| PuCharUseSkill_Buff `1dc1662d` | C2S (LIKELY) | `+c:u64 +14:u32 +18:u32 elem:cnt +2c:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 25B |
| PuCharUseSkill_BuffDetach `221d3200` | C2S (LIKELY) | `+c:b16` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PuCharUseSkill_CreateItem `6948b2c9` | C2S (LIKELY) | `+c:b20` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PuCharUseSkill_Dd `720e139a` | C2S (CONFIRMED) | `+c:u64 +14:u32 +18:u32 +1c:u8 +1d:u8 +1e:u16 +20:u16 +24:b12 elem:cnt elem:b15 elem:u8 elem:cnt elem:cnt elem:cnt elem:u8 elem:vint elem:vint elem:u8 elem:u8 elem:u16 ele …` | CONFIRMED (관측 3회, 레이아웃 2종=리스트/조건부) | T2 캡처 len=91,92; 원본 readObject 디코딩 |
| PuCharUseSkill_Decoy `56bfab52` | C2S (LIKELY) | `+c:u64 +14:u32 +18:u32 +1c:u16 +1e:u16 +20:u8` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 25B |
| PuCharUseSkill_Drain `3296247e` | C2S (LIKELY) | `+c:u64 +14:u32 +18:u32 elem:cnt +2c:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 25B |
| PuCharUseSkill_ForceMove `4b732522` | C2S (LIKELY) | `+c:u64 +14:u32 +18:u8 +1a:u16 +1c:u16 elem:cnt +30:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 26B |
| PuCharUseSkill_Heal `2d045162` | C2S (LIKELY) | `+c:u64 +14:u32 +18:u32 elem:cnt +2c:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 25B |
| PuCharUseSkill_MinionCommand `76f8f89b` | C2S (LIKELY) | `+c:b20` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PuCharUseSkill_PlayWith `5e43ffb4` | C2S (LIKELY) | `+c:u64 +14:u32 +18:u8 +19:u8 +1a:u16 +1c:u16 +20:b12 +2c:u32 +30:u8 +38:b15 +47:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 55B |
| PuCharUseSkill_SimpleHandler `1efdb6de` | C2S (LIKELY) | `+c:u64 +14:u32 +18:u32 +1c:u32 +20:u16 +22:u16 +24:u8` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 29B |
| PuCharUseSkill_Teleport `42ebc205` | C2S (LIKELY) | `+c:u64 +14:u32 +18:u32 +1c:u16 +1e:u16 +20:u8 +24:b12 +30:u8` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 38B |
| PuCharUseSkill_Warp `650352c2` | C2S (LIKELY) | `+c:b20` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PuConfirmTrade `60479269` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PuCoupleFarewell `0b5cb681` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PuCoupleFarewellCancel `6bce221b` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PuCoupleFarewellOk `7c3699dd` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PuCouplePropose `7aee9d79` | C2S (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuCoupleProposeCancel `7dbe1513` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PuCoupleProposeOk `6f5484d5` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PuCoupleRecallMove `78d5e4e7` | C2S (LIKELY) | `+c:b20` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PuCsReadInventory `1d95a9f1` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuDeclineSharedQuest `236e1b4c` | C2S (LIKELY) | `+c:u32 +10:wstr +14:u8` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 13B |
| PuDevLog `1f31cad4` | C2S (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuDuel `0eb7711d` | C2S (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuDuelInvite `6ae033e6` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuEndTrade `3b2e04ee` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PuEnterDungeon `425a1707` | C2S (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PuEnterPortal `7242139f` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuEnterRoom `3c71060e` | C2S (LIKELY) | `+c:u32 +10:u32 +14:wstr +18:wstr +1c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PuEsaleRemoveCachedData `20f88937` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PuExitSpecialDungeon `65a09ec4` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PuExtendVehicle `4570410d` | C2S (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PuFeRecommendCheck `58d860d0` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PuFeRoseNpcSell `18f03a40` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuGemSynth `499894d2` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuGmCommand `2ccb45e0` | C2S (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuGmWarpPos `088cdc81` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuGmWarpZone `486a6a5f` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuGuildAcceptInvite `2c902bff` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuGuildApplyConfirm `48fda6c0` | C2S (LIKELY) | `+c:b12` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PuGuildBan `0ede7081` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuGuildChangeGrade `38c2a0b9` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuGuildChangeGradeName `6537dd04` | C2S (LIKELY) | `+c:wstr +10:wstr +14:wstr +18:wstr +1c:wstr +20:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 28B |
| PuGuildChangeIsHide `002e9a0a` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuGuildChangeIsPromote `7c8b5d98` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuGuildChangeMaster `68522be0` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuGuildChangeNotice `5e85e4d6` | C2S (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuGuildChangePromote `03197782` | C2S (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuGuildClose `2ad4c36a` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PuGuildCreate `0b3e16aa` | C2S (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuGuildCreateAgreement `1aab5360` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuGuildFightJoin `12cd57ec` | C2S (LIKELY) | `+c:b16` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PuGuildFighterCancel `3ed7fe69` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuGuildInvite `1b7b3ad7` | C2S (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuGuildLeave `41928ce9` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PuGuildRejectInvite `6a0fceb6` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuHsReport `70b27664` | C2S (LIKELY) | `+c:u32 +10:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuInvenUseFuncItem `03161be9` | C2S (LIKELY) | `+c:u32 +10:u32 +18:u64 +20:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PuInviteTrade2 `23d0fcdc` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuLeaveLog_LevelInfo `413fe8a5` | C2S (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuLeaveLog_Login `6750761c` | C2S (CONFIRMED) | `+c:b20` | CONFIRMED (관측 1회) | T2 캡처 len=24; 원본 readObject 디코딩 |
| PuLeaveLog_Position `314e90f6` | C2S (CONFIRMED) | `+c:b32` | CONFIRMED (관측 7회) | T2 캡처 len=36; 원본 readObject 디코딩 |
| PuLeaveLog_SkillStat `689a5498` | C2S (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuLeaveLog_Stat `13f14021` | C2S (LIKELY) | `+c:b48` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 52B |
| PuLeaveLog_Survey `1bd2b3a7` | C2S (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuLeaveLog_UserCustom `59e17609` | C2S (LIKELY) | `+10:u64 +18:u64 +20:u32 +24:u32 +28:u8 +29:u8 +2c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 34B |
| PuLeaveRoom `6747e6ed` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PuLockTrade `459e74b4` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PuMapOpen `1b6c0f61` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuNpcInteractAction `43d70b08` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuNpcInteractHello `0e516e20` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuNpcInteractQuery `56a16616` | C2S (LIKELY) | `+c:u32 +10:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuNpcInteractSelect `6493d88e` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuNpcInteractService `4a51bae3` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuNpcMapPosNotify `12634a7d` | C2S (CONFIRMED) | `+c:b0` | CONFIRMED (관측 1회) | T2 캡처 len=4; 원본 readObject 디코딩 |
| PuPartyAcceptInvite `16db08b2` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PuPartyAcceptJoinRequest `7732dc7c` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuPartyBanMember `503cc168` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuPartyInviteMember1 `1ee08ecd` | C2S (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuPartyJoinRequest `432eff24` | C2S (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuPartyLeave `3e3736f6` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PuPartyMemberRecall `339b78ec` | C2S (LIKELY) | `+c:b28` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 32B |
| PuPartyRejectInvite `545aab69` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuPartyRejectJoinRequest `27b73e85` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuPartySetLeader `22b8b24a` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuPartySetLootMethod `3554428a` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuPartySetType `6538473b` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuPetAutoFeedSet `001ad05b` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuPetSayOneself `3926f141` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuPetSkill `1290c357` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuPlanetAreaChange `10d61c7a` | C2S (LIKELY) | `elem:cnt` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuPlanetBoardBadReport `45a03d10` | C2S (LIKELY) | `+c:u32 +10:u32 +14:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 16B |
| PuPlanetEnter `680c417b` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuPlanetEnterByCname `6b9ce43c` | C2S (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuPlanetFurniAction `600453f7` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuPlanetFurniChange `6e67bed1` | C2S (LIKELY) | `+c:b20` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PuPlanetFurniLift `075d260c` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuPlanetGradeUp `267103f5` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PuReplyForHitchVehicle `58bd3b78` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuReplyForInviteSubRider `73c82427` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuReportDump `0479222d` | C2S (LIKELY) | `+10:u64 elem:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 13B |
| PuRequestMonsterCard `00f3c5c0` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuRoomBanPlayer `73258dd0` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuRoomChangeMapAck `2b5bdbdd` | C2S (LIKELY) | `+c:b20` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 24B |
| PuRoomInvite `5fe03f49` | C2S (LIKELY) | `+c:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuRoomInviteRejected `14dd0e67` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuRoomPlayerChange `764cb4b1` | C2S (LIKELY) | `+c:cnt +10:wstr +14:u8 +18:cnt +1c:u8 +1d:u8 +20:cnt +24:cnt` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 27B |
| PuRoomRecordScore `35e7d001` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PuRoomStart `07c41f42` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PuRoomTryChangeMap `7abc6991` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuSaveKeyActionMap `11e10c09` | C2S (LIKELY) | `elem:u8` | LIKELY 기본 경로만; 리스트/조건부 부분 UNKNOWN | 원본 팩토리→writeObject→readObject 왕복, 기본값 5B |
| PuSecTypeRaidReport `49523e24` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuStarEmblemRegister `71ef42f4` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PuStarEmblemTake `3829e7d8` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PuStuckOut `50779297` | C2S (LIKELY) | `+c:b16` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 20B |
| PuSubRiderDisembark `07e07d8f` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PuTickInverse `163ff6ce` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuTransferChannel `44103373` | C2S (LIKELY) | `+c:u32` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 8B |
| PuTryExpireItem `1de77508` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PuTryExpireTitle `43bcd283` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PuTryExpireVehicle `67612eb7` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PuTryUnlockItem `37fd844d` | C2S (LIKELY) | `+c:b0` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 4B |
| PuWarpPointRun `4240f868` | C2S (LIKELY) | `+c:u64` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
| PuWarpZone `20d166f9` | C2S (LIKELY) | `+c:b28` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 32B |
| PuWhisperBlocked `5bef630f` | C2S (LIKELY) | `+c:wstr +10:wstr` | LIKELY 기본 경로만 | 원본 팩토리→writeObject→readObject 왕복, 기본값 12B |
