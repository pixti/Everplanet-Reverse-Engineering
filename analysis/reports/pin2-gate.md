# PIN2(2차 비밀번호) 분기 정적 분석 — 왜 T1 로컬은 PqUserPin2Check, T2 는 PqChaSelect 인가 (2026-09-29)

정적 분석만 (실행 없음). 대상 = T1 `EverPlanet_Free_Server\GameClient.exe` (언패킹본). 원본 무수정.
도구: `tools/disasm.py` (capstone), `tools/dttb_emu.py` (원본 reader Unicorn), `tools/local_server/messages.py`.

## 1. "게임 시작" → 두 갈래 (T1 코드, CONFIRMED)
`0x583340(this, arg)` — 캐릭터 선택 스테이지의 게임 시작 함수 (PqChaSelect 생성자 헬퍼 0x5834f0 호출, 호출처 0x584ae7 / 0x584d49 / 콜백 0x583520):
```
if [this+0x5a8] != 0            -> return               (이미 요청 보냄)
if [this+0x48] < 0              -> return               (선택된 슬롯 없음)
if 0x8c7e30(char) != 0          -> return               (캐릭터 상태 검사, 의미 UNKNOWN)
if arg != 0 && 0x659500(session+0x20) != 0:
      콜백 0x583520 등록, 0x587940 호출 -> PIN2 입력창
      (입력 콜백 0x587a50 -> PqUserPin2Check 생성 0x587ad2~0x587b42, vtable 0xd8368c, [this+0x5a8]=1)
      (0x583520 -> 0x583340(arg=0) -> PqChaSelect: PIN2 확인 뒤 재진입 경로, LIKELY)
else:
      PqChaSelect 생성·전송 (vtable 0xd38a48), [this+0x5a8]=1
```
→ 갈림길 = **`0x659500` 이 읽는 값 = 세션 객체(`[0xea4614]`) +0x20 의 1바이트** (보호 저장 형식: 0xaf5c30 읽기 / 0xaf5b30·0xaf5bb0 쓰기, 검사값 +4, 데이터 +6).

## 2. 세션 +0x20 (PIN2 플래그) 을 쓰는 곳 (CONFIRMED, 보호쓰기 0xaf5bb0 호출 80곳 전수)
| 쓰는 곳 | 값 | 호출 문맥 |
|---|---|---|
| `0x6570c0` (+0x657185) | 로그인 응답 필드 | 호출처 **0x43d93b = PrLogin 처리** (0x43d060 로그인 흐름) |
| `0x657490` (+0x6574b1) | al 인자 | 호출처 0x5871fc / 0x5874ec / 0x5877dc / 0x587bec / 0x587e83 — PrUserPin2* 응답 처리들 (LIKELY) |
| `0x586edf` | 1 | `0x586d60` = PrUserPin2Register 응답 처리 ('Pin2.registerPin2Done', 호출처 0x57e408) |
→ PIN2 응답이 오기 전 최초 값은 **PrLogin 처리에서만** 설정됨.

## 3. PrLogin → 세션 매핑 (CONFIRMED, 0x43d8ce~0x43d93b, `0x6570c0` = ret 0x1c, 7 인자)
| PrLogin 필드 (객체 오프셋) | 변환 | 세션 |
|---|---|---|
| +0x1c u32 | 0x43ecf0 (표 0xe7b180 로 4바이트 복호) | +0x00 |
| +0x20 wstr | – | +0x0c |
| +0x24 u8 | – | +0x10 |
| +0x26 u16 | 0x43ed40 (2바이트 복호) | +0x18 |
| **+0x28 u8** | **표 0xe7b180[raw]** | **+0x20 = PIN2 플래그** |
| +0x2c u32 | 0x43ecf0 (4바이트 복호) | +0x28 |
| +0x30 u8 | – | +0x5a |
| +0x32 u32 | – | +0x5c |
(인자 순서는 push 순서·callee 사용 오프셋으로 대응. 복호 함수 2개는 스택 인자 없음(plain ret) 확인.)

## 4. 값 비교 (CONFIRMED — 원본 reader 로 두 PrLogin 디코드)
| PrLogin | 길이 | +0x28 raw | 표[raw] = 플래그 | 결과 |
|---|---|---|---|---|
| T2 캡처 (실서버) | 159 B | 186 | **0** | 게임 시작 → PqChaSelect (캡처와 일치) |
| 로컬 login_server (클라 기본 객체) | 151 B | 0 | **79 (≠0)** | 게임 시작 → PIN2 입력창 → PqUserPin2Check (T1 실행과 일치) |
표 0xe7b180: 플래그 0 이 되는 raw 값은 186 하나뿐, 1 이 되는 값은 124.

## 5. 판정
- [CONFIRMED] T1 코드: 게임 시작 시 PIN2 입력창 여부는 세션+0x20 플래그로 결정되고, 최초 값은 PrLogin +0x28 (표 복호) 에서 온다.
- [CONFIRMED] 로컬 PrLogin(+0x28=0) → 플래그 79 → PIN2 경로. T2 PrLogin(+0x28=186) → 플래그 0 → PqChaSelect 경로.
- [LIKELY] 이것이 "같은 PrChaList 후 T1/T2 가 다른 단계로 가는" 원인. (두 관측 결과와 코드 경로가 모두 일치. 단 0x8c7e30 등 다른 조건은 두 경우 모두 통과한 것으로 가정)
- [LIKELY] T2 GameClient 도 같은 분기: 패킹본이라 정적 대조 불가. 근거 = 같은 빌드 타임스탬프 + 런타임 코드 바이트 6곳 T1 과 일치(09-28) + T2 캡처 결과가 코드 예측(플래그 0 → PqChaSelect)과 일치. 해당 주소 자체의 T2 대조는 UNKNOWN.
- [CONFIRMED] 이 경로가 참조하는 값은 서버 메시지(PrLogin, 이후 PrUserPin2*)뿐. GameDb·Profile·설정 파일·실행 인자(-noshield 등)는 이 분기 코드에서 참조되지 않음 (위 함수들 범위 기준; 전역 전체 영향 배제는 아님).
- [UNKNOWN] PrLogin +0x28 의 서버측 의미 이름 (PIN2 등록/요구 여부로 보이나 명칭 미확정), 0x8c7e30 검사 의미, 0x659500 의 +4 검사값 불일치 시 경로(0xeb282c 콜백).

## 6. 다음 단계 제안 (미실행)
로그인 서버 PrLogin 의 +0x28 raw 바이트만 **T2 캡처 값(186)** 으로 치환 → 플래그 0 → PIN2 없이 PqChaSelect 기대.
(임의 값이 아니라 실서버 캡처값 재사용. PrUserPin2Check 응답은 여전히 만들지 않음.) 적용·실행은 승인 후.
