# EverPlanet 네트워크 프로토콜 — 정적 분석 (T1 기준)

Date: 2026-09-28
대상: T1 `EverPlanet_Free_Server\GameClient.exe` (언패킹, ImageBase 0x400000). T2 결과와 혼합 금지.
재현: 아래 주소는 `python tools/disasm.py EverPlanet_Free_Server/GameClient.exe func <VA>` 로 확인.

## 1. 계층 구조

```
게임 로직 (370곳)  ──SendPacket 0x657680(conn, msg)──▶  TcpCom::Send 0xbe7880  (큐 적재, conn+0x88 = TcpCom)
                                                          │
TcpCom 송신 0xbe7f90:  writer(vt 0xd8dbec).writeObject(msg) 0xae2ab0  → 평문 바이트
                       [로그] "LSEND packet=%S len=%d" (TcpCom+0x100b4 > 0 일 때)
                       키(TcpCom+0x10080) ≠ 0 이면 암호화 0xaf3610 + 헤더/트레일러
                       ws2_32!send

TcpCom 수신 0xbe7cb0:  ws2_32!recv → 헤더 길이 → 키 ≠ 0 이면 복호 0xaf3700 + 체크섬 검증
                       reader(vt 0xd8dbec) → readObject 래퍼 0xbe83b0 → 메시지 객체
                       [로그] "LRECV packet=%S len=%d" → 메인 스레드 큐 (TcpCom+0x60)
```
- [CONFIRMED] 소켓: `WSASocketW`/`connect` 0xbe7750, 이벤트 `WSAEventSelect`/`WSAWaitForMultipleEvents` 0xbe9200. RTTI `TcpCom@the`, `WseBase@the`.
- [CONFIRMED] 메시지는 **클래스 객체**이며 DTTB와 **동일한 직렬화기**를 사용: `writeObject` = `u32 클래스해시` + `obj->vtable[+0x14](writer)`,
  `readObject`(reader +0x38, 0xae2820) = `u32 클래스해시` → 레지스트리 팩토리 → `obj->vtable[+0xc](reader)`.
- [CONFIRMED] 메시지 클래스 862개 (Pq 185 / Pr 184 / Pd 243 / Pu 151 / Pi 85 / 기타) — 전부 원본 코드로 직렬화→역직렬화 왕복 성공
  (`tools/proto_catalog.py` → `analysis/reports/net-messages.md`, `analysis/net/proto-catalog.json`).

## 2. 프레이밍 / 암호화 (TcpCom 0xbe7f90, 0xbe7cb0)

키 `K` (송신 TcpCom+0x10080, 수신 +0x44) — 0이면 평문 모드.
```
K == 0 :  u32 len | body[len]
K != 0 :  u32 (len+4) ^ K ^ 0xf834a608 | enc(body) | u32 checksum ^ K ^ 0xc9f84a90
          enc/dec = 0xaf3610 / 0xaf3700 (Chi_Decrypt 0xaf38e0 와 같은 암호 모듈 영역)
          패킷마다 K += 0x1473f19 (0이 되면 1)
```
- [CONFIRMED] 위 구조 (정적). 초기 키 설정 지점(키 교환 메시지)은 **UNKNOWN** — 후보: `PqKeyAuthRequest`(ws) / `PrKeyAuthRequest`(u32), `PcKeyAuthRequest`.
- 캡처는 암호화 이전/이후 평문 지점에서 하므로 키를 몰라도 분석 가능.

## 3. 평문 캡처 지점 (tools/nettrace.py)

| 방향 | 훅 | 조건 | 바이트 |
|---|---|---|---|
| C2S | writeObject 0xae2ab0 | 반환주소 0xbe8066 (TcpCom 송신) | writer[+8] .. writer[+0xc] |
| S2C | readObject 래퍼 0xbe83b0 | 반환주소 0xbe7df1 (TcpCom 수신) | reader[+8] .. reader[+0x10] |

클래스명은 메시지 객체의 RTTI(vtable[-1] → TypeDescriptor)로 기록. 디코딩은 오프라인 (`nettrace.py decode`).

## 4. 로그인/월드 관련 후보 메시지 (정적, 기본 객체 골격)

| 클래스 | 해시 | 기본 골격 | 비고 |
|---|---|---|---|
| PqLogin | 40c38368 | u32 ws ws u64 u32 u32 | ws 2개 = 계정/비밀번호 또는 토큰 (SUSPECTED) |
| PrLogin | 56efe4a7 | u32 u32 u16 u32 u32 ws … (133B) | |
| PqKeyAuthRequest / PrKeyAuthRequest | 258008e9 / 7647b56a | ws / u32 | 키 교환 후보 |
| PqWorldList / PrWorldList | 0fd1640f / 4128264e | (없음) / n | |
| PqWorldSelect / PrWorldSelect | 3b97f44d / 48b3870c | u32 / u32 u64 u8 | |
| PqWorldMoveIn / PrWorldMoveIn | 2ef383e7 / 3c0f16a6 | u32 u8 / u32 | |
| PuChaEnterServer | 5b561ea4 | u8 | |
| PqChannelInfo / PrChannelInfo | 0ffc1e90 / 1d17b14f | u32 / u32 n | |

실제 순서·방향·값은 라이브 캡처로 확정 (아직 미관측 → 전부 SUSPECTED).

## 5. 알려진 한계
- T2 exe는 패킹본: 같은 빌드(2014-04-07)라 언패킹 후 주소 동일 가능성 LIKELY, **미검증**. T2 캡처 전 주소 바이트 대조 필요.
- 로그인 단계 이전 런처 인증(HTTP, wininet)이 있으면 GameClient 밖(런처 프로세스)에서 일어남 → 런처는 자식 추적만.
- GameClient 는 관리자 권한 매니페스트 → 캡처는 관리자 터미널에서만 가능 (Claude 셸은 비관리자).
