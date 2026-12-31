# T1-3 실서버 캡처: `/` 명령어 전송 방식 조사 (2026-09-29 22:44) — 분석만, 구현 없음

세션 **T1-3** = `analysis/net/T1-20260929-224433` (T1 = EverPlanet_Free_Server, 런처 경유, read-only, 주입·변조 없음).
- 808 pkt (C2S 142 / S2C 666), 정상 end, decode 808/808. events sha256 = `analysis/net/.T1-20260929-224433.events.sha256`, decode 전후 동일.
- 직전 시도 `T1-20260929-224219` = 런처만 실행되고 GameClient attach 없음 (pkt 0, end 기록 없음) — 보존, 분석 대상 아님.
- mark 없음 → 패킷 순서로 판단. 캐릭터: T1-2 에서 만든 캐릭터 (id 1509). 다른 플레이어 1명 등장 (이름 기록 안 함).

사용자 행동 (사용자 보고): 일반 채팅 `hello` → `/test` (클라가 "올바른 명령어가 아님" 표시) → `/?` (명령어 목록 표시) → `/누구 <닉네임>` (명령 동작 확인).

## 1. 관측된 채팅·명령 관련 패킷 (세션 전체)
| t (ms) | 방향 | 클래스 | hash | 길이 | 값 (마스킹) |
|---|---|---|---|---|---|
| 54024 | C | PuChaSay | 071fd014 | 26 | [0, "", "hello"] |
| 54243 | S | PdChaSay | 4e45f983 | 46 | [1509, 0, <이름 6자>, 0, "hello"] |
| 73999 | C | **PqWhoIs** | 6a0c5767 | 20 | [wstr <닉네임 6자>] — 정적 레이아웃 `+c:wstr` 일치 |
| 74251 | S | **PrWhoIs** | 0038b8a6 | 42 | [1, <닉네임 6자>, 3, 0, 2, 0, b16] — 정적 레이아웃 `+c:u8 +10:wstr +14:u8 +15:u8 +16:u16 +18:u8 +20:b16` 일치, 필드 의미 UNKNOWN |
- 세션 전체의 채팅 계열 C2S: PuChaSay 1건(hello), PqWhoIs 1건. **PuGmCommand / PuGmWarpZone / PuGmWarpPos / PdGmCommandMsg: 0건.**
- hello(54243) 와 PqWhoIs(73999) 사이 C2S: PuLeaveLog_Position 2건(keepalive)뿐.

## 2. 판정
| 질문 | 결과 | 판정 |
|---|---|---|
| 1. `/test` 가 PuChaSay 로 전송되는가 | **아니오** — 세션의 PuChaSay 는 "hello" 1건뿐. `/test` 에 해당하는 패킷 없음 | CONFIRMED |
| 2. 별도 GM command 패킷이 발생하는가 | `/test`·`/?` 에서는 어떤 패킷도 없음. GM 계열 클래스 0건 | CONFIRMED (이번 입력 범위) |
| 3. 클라가 `/` 를 로컬에서 처리하는가 | **예** — 잘못된 명령(`/test`)은 클라가 오류 표시만 하고 미전송, `/?` 는 목록을 클라가 표시하고 미전송, `/누구` 는 클라가 해석해 **전용 패킷 PqWhoIs[인자]** 로 변환 (명령어 문자열 자체는 전송되지 않음) | CONFIRMED |
| 4. 서버가 PuChaSay 문자열을 명령으로 해석하는 흔적 | 없음 (`/` 로 시작하는 PuChaSay 자체가 관측되지 않음) | UNKNOWN |
| 5. PuGmWarpZone / PuGmWarpPos 실제 사용 | 관측 없음 (클래스는 정적 카탈로그에 존재만) | UNKNOWN |
| 6. 일반 계정에서 해당 패킷 발생 | 일반 계정에서 PqWhoIs 는 발생, GM 계열은 발생하지 않음 | CONFIRMED (관측 범위) |
- 정적 확인 (읽기만): T1 exe 평문(ASCII/UTF-16/UTF-8/CP949) 과 T1 GameDb XML 에서 `/누구`·`누구` 문자열 없음. exe 의 `/?` 일치 1건은 서식 문자열 `[?/?]` 의 일부로 무관.
  → 명령어 이름·목록의 저장 위치 UNKNOWN (다른 리소스(.chi 등) 가능성, 미확인).

## 3. 일반 채팅과의 차이
- 일반 채팅: 입력 문자열이 그대로 PuChaSay[2] 로 전송 → 서버가 PdChaSay 로 같은 문자열 반송 (T1-2 5건 + T1-3 1건).
- `/` 입력: 클라가 먼저 가로챔. 알려진 명령 → 전용 요청 클래스(관측: `/누구` → PqWhoIs), 모르는 명령 → 로컬 오류, 서버로 아무것도 안 감.

## 4. 기타 관측 (범위 밖, 기록만)
PdChaSnapshots, PdNpcIdlePathMove (259 의 이동 NPC 4010022), PuMapOpen, PuChaEsNotify, PdChaAppear (다른 플레이어) — 이번 조사와 무관.
