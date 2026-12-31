# K 정적 실행 흐름 (로그인 → 게임 진입) — T1 과 대조 (2026-09-30, 실행 없음)

도구: `python tools/k_flow_map.py` → `analysis/catalog/korean-client-flow.json`. K 는 실행하지 않음.
표기: **K_STATIC** = K 덤프 (DP) 코드에서 확인 / **T1_STATIC** = T1 exe 코드 / **T1_CAPTURE** = T1 실행·캡처에서 관측 (기존 보고서 인용) / **INFERENCE** = 위 근거로부터의 추론.
방법: 기존 T1 분석에서 이름 붙인 함수 35 개를 K 에서 명령어 서명 (앞 24 개) 으로 유일 탐색 → 전체 비교 (피호출 깊이 1). K 의 CT 시작 검사 함수 6 개 (ct-analysis.md, K 주소) 는 반대로 T1 에서 탐색.

## 1. 단계별
| 단계 | T1 함수 (근거) | K 대응 | K_STATIC 판정 | T1_CAPTURE (T1 에서 실제 관측) |
|---|---|---|---|---|
| 시작 | MainAppShell::[2] (T1: nmcogame 검사 경로 0x6c68e0) | K 0x750300 | T1 에 같은 코드 없음 — 시작 셸은 세트마다 다름 | T1 직접 실행 시 수정 nmcogame 이 MessageBox 후 종료, 런처 경유 시 진행 |
| 시작 검사 | StartupChecks T1 0x43b7e0 | K 0x755280 | 앞부분 같음, 하위 ServerConnect 에서 차이 (아래) | – |
| 실행 인자 / 웹 런칭 | T1 0x43ba40 | K 0x7554e0 | **같은 코드** — `-profile:`, `-passport:`, `-login`, `Nmco::login-passport`, 런처 모드 코드 0xbb9–0xbbb 가 아니면 `GameErr.webLaunching` (CT 분석) | T1 은 런처 (PlayEverPlanet + EP_LAUNCH + 수정 nmcogame) 로 통과 |
| PIN 로딩 | File_OpenForRead 0xae4c80 → SmartInStream 0xae5a50 → SContainer_Parse 0xae5af0 → Chi_Checksum/Decrypt/Qlz | K 0xaeb2f0 / 0xaee410 / 0xaee4b0 / 0xaec540 / 0xaec930 / 0xae0e20 | 같은 코드 (SContainer_Parse·ChiFs_OpenArchive 는 C 런타임 하위 함수 1 곳 차이) | T1 라이브 추적으로 순서 CONFIRMED (chi-live-trace.md) |
| 서버 접속 + 패치 검사 | T1 0x43ca00 (Connect…, Patch…, invalidCountryCode) | K 0x7564a0 | **차이 1곳 (중요)** — §2 | T1 localhost·실서버에서 통과 |
| PcFirstMessage 대기 + 암호 키 설정 | T1 0x657aa0 | K 0x759840 | 같은 코드 | CONFIRMED (T1 localhost K=0 평문) |
| SyncTick | T1 0x657d40 | K 0x759ae0 | 같은 코드 | CONFIRMED (8 회) |
| 로그인 (PqLogin / PrLogin / PcKeyAuthRequest) | T1 0x43d060 | K 0x756b00 | **같은 코드** (CT Entry2 가 생략하던 함수) | CONFIRMED (T1-1, localhost) |
| Nexon ID/비밀번호 대화상자 | T1 0x4b6830 | K 0x75b920 | 같은 코드 (CT Entry1 이 우회하던 함수) | T1 은 런처 경유라 관측 안 됨 |
| PcKeyAuthRequest 대화상자 | T1 0x929070 | K 0x74f4a0 | 같은 코드 | T1 관측 없음 |
| PrLogin → 세션 (PIN2 플래그 +0x28) | T1 0x6570c0 | K 0x758e60 | 같은 코드 | CONFIRMED (186/124 값, pin2-gate.md) |
| 월드 서버 접속 (PrWorldSelect, 0-주소 경로) | T1 0x7af310 | K 0x7c31c0 | 본문 같음, **하위 함수 1 곳이 K 에서 패커 보호 영역으로 점프** — §2 | CONFIRMED (T1) |
| PrAuthLogin +c=1 / +c=0 경로 | T1 0x5839e0 / 0x58ada0 | K 0x773810 / 0x77abd0 | 같은 코드 | +c=1 CONFIRMED |
| 캐릭터 목록 | T1 0x583bc0 | K 0x7739f0 | 같은 코드 | CONFIRMED |
| 게임 시작 / PIN2 분기 | T1 0x583340, 입력창 0x587940, PqUserPin2Check 0x587a50, 플래그 읽기 0x659500, PrUserPin2Register 0x586d60 | K 0x773200 / 0x777770 / 0x777880 / 0x75aeb0 / 0x776b90 | 같은 코드 (PqChaSelect 헬퍼 0x5834f0 은 K 에서 유일 탐색 실패 — UNKNOWN) | CONFIRMED (T1) |
| PrChaSelect → GameStage | T1 0x584090 | K 0x773ec0 | 같은 코드 | CONFIRMED |
| 게임 서버 접속 | T1 0xaa6b90 | K 0x7a0210 | 월드 접속과 같은 하위 함수 차이 — §2 | CONFIRMED (T1) |
| 네트워크 코어 (connect, 이벤트, SendPacket, Send 큐, 송수신 프레이밍, writeObject, readObject, 암·복호) | 0xbe7750 … 0xaf3700 | K 0xbe6570 … 0xaec750 | 전부 같은 코드 | CONFIRMED |
| HShield 초기화 | T1 0x7e4240 (문자열 `HShield\EhSvc.dll`, `HackShield Initialize/StartService Failure`) | **없음** | K 덤프에 HShield 관련 문자열 0 (T1 은 UTF-16 10 개). 서명 검색이 K 0xad25f0 을 찾았으나 앞 38 개 범용 명령만 같은 **거짓 일치** (그 뒤 완전히 다른 함수) → UNKNOWN | T2 는 hsbypass/EhSvc.stub 로 대체 (LIKELY), T1 은 HShield 폴더 없음 |

## 2. T1 과 다른 두 지점 (K_STATIC vs T1_STATIC)
1. **국가 코드 검사 (서버 접속 함수)** — K 0x7567a7: `mov al, [ebx+0x12]; cmp al, byte ptr [0xe97a78]; je 성공` → 다르면 `invalidCountryCode` 오류 경로. **T1 0x43cd07: `cmp al, al` + `nop` ×4** (항상 성공). → T1 exe 는 이 검사가 패치로 제거돼 있음 (T1_STATIC).
   INFERENCE: `[ebx+0x12]` 는 PcFirstMessage 리더의 `+0x12 u8` 필드 (net-message-schema: `+0xc u32, +0x10 u16, +0x12 u8 …`) 와 위치가 같음 → **K 는 첫 메시지의 한 바이트가 K 전역값 (국가 코드 LIKELY) 과 같아야 로그인 단계로 진행**. localhost ep_server 는 현재 T1 캡처 값 그대로 보내므로 K 에서는 통과 여부 UNKNOWN.
2. **월드·게임 서버 접속의 하위 함수** — K 0x75b000: `push ebp; mov ebp,esp; jmp 0xfb1c2a` (0xea2000–0xfc2000 의 이름 없는 섹션 = 패커 영역). T1 0x543d30: `jmp +0x10` 뒤 `nop` 들, 이어서 두 문자열을 전역 0xea08c8 (0x3ff) / 0xea07c8 (0x7f) 로 복사. → K 는 이 단계가 **패커 보호 (가상화 LIKELY) 코드**를 거치고, T1 은 그 부분이 제거·단순화돼 있음. 무엇을 하는지는 UNKNOWN (접속 주소·문자열 처리 후보, INFERENCE).

## 3. 종료 / 실패 분기 (K_STATIC, T1 과 같은 코드인 곳)
`GameErr.webLaunching` (런처 모드 코드 불일치), `GameErr.connectionErr` / `cannotConnection` / `invalidConnectionRespond` / `invalidCountryCode` (서버 접속·패치), `GameErr.loginErr` / blockedUser / serverFull / alreadyConnected / Maintenance / `Gsxs.dat` 삭제 (로그인), `doSyncTick fail!`, PrWorldSelect 결과 -1 (정원 초과) / -2, PrChaSelect 오류코드 (-6, -1 …). K 고유 추가 분기는 §2 의 두 곳 외에 발견 못함 (패커 영역 안은 분석 불가).

## 4. 요약 판단
- K_STATIC: 로그인 → 월드 → 캐릭터 → PIN2 → 게임 진입의 **클라이언트 쪽 코드는 T1 과 거의 같다** (35 중 28 같은 코드, 4 개는 C 런타임 또는 §2 차이, 1 개 탐색 실패, HShield 는 K 에서 위치 불명).
- K 가 T1 과 다르게 요구할 가능성이 있는 것 (INFERENCE): ① 실행 인자·웹 런칭 모드 (Nexon 런처 없이 통과 방법 UNKNOWN — T1 은 수정 nmcogame+런처), ② PcFirstMessage 국가 코드 바이트, ③ 패커 보호 하위 함수, ④ HShield 초기화 (위치 UNKNOWN).
- 위 4 가지는 **정적 분석만으로는 결과를 확정할 수 없음** → K 통제 실행 (3번 실험) 이 필요한지 판단하는 핵심 정보.

## 5. 추가 정적 조사 (2026-09-30, 실행 없음) — K 실행 여부 판단용 4 항목
### 5-0. 정정 (이전 §1 의 HShield 행)
- 이전에 "T1 HShield 초기화 = 0x7e4240" 으로 적은 것은 **잘못된 기준점**. 0x7e4240 은 참조 카운트 배열 대입 헬퍼 (38 명령) 이고, K 0xad25f0 과는 **실제로 같은 코드** (거짓 일치가 아니었음, 다만 HShield 와 무관).
- 실제 T1 HShield 코드: 문자열 `HackShield … Failure`, `HShield\EhSvc.dll` 참조 0x7e42bb–0x7e476a. **T1 의 HShield 초기화 진입 0x7e4340 = `mov eax, 1; ret`** (뒤에 원래 코드 잔해) → **T1 exe 는 HShield 초기화를 패치로 무력화** (T1_STATIC). 호출 위치 = T1 시작 함수 0x830780 내부 0x830c69.
### 5-1. K 실행 인자 / 웹 런칭 검사
- K 0x756281: `di = word [[0xe899e8] + 8]` (전역 설정 객체의 모드 코드) 가 0xbb9/0xbba/0xbbb 가 아니면 `GameErr.webLaunching`. 0x3e9 이면 다른 분기 (0x755f87, ShellExecuteW 사용 경로). 코드는 T1 과 같음 (K_STATIC = T1_STATIC).
- DP 덤프의 전역값은 0 (런타임 채움). 모드 코드를 채우는 코드 위치는 plain 코드에서 못 찾음 → **UNKNOWN** (T1 은 런처 경유로 통과 — T1_CAPTURE).
### 5-2. 국가 코드 바이트와 기대값
- K 전역 0xe97a78 에 쓰는 곳은 **setter 0xaddfc0 하나** (T1 대응 0xae7710, 같은 코드). setter 는 값을 저장하고 상수표와 비교해 코드페이지를 정함: 상수표 (K 0xe6570c / T1 0xe7f1f0, **두 exe 바이트 동일**) = `f1 | 76 6e 2f db e0 d1` → 0x76→949 (한국어), 0x6e→932 (일본어), 0x2f→936, 0xdb→950, 0xe0→437, 0xd1→874 (태국어), 그 외 GetOEMCP.
- 호출: 정적 초기화에서 기본값 0xf1 (K 0xaf5c6b, T1 0xae7eeb). T1 은 시작 함수 0x830b98 에서 설정 객체 값으로 **한 번 더** 설정 ("Clear Config" 경로). K 에는 이 두 번째 호출이 plain 코드에 없고, "Configuration information was successfully initialized." 문자열을 참조하는 코드도 plain 영역에 없음 → **K 의 해당 시작 코드는 가상화 영역 안** (INFERENCE).
- T2 실서버 PcFirstMessage +0x12 = **209 = 0xd1 = 태국 항목** (T2 캡처, 기존 기록) → 서버가 보내는 국가 코드 = 클라이언트 국가 값 (INFERENCE).
- K 기대값 후보: **0x76 (kr, 949)** — LIKELY (상수표·코드페이지·T2 대응). 기본값 0xf1 이 그대로 남을 가능성도 배제 못함 → 확정 UNKNOWN.
### 5-3. 패커 보호 (가상화) 코드
- K 0x75b000: `push ebp; mov ebp, esp; jmp 0xfb1c2a` → 0xfb1c2a = `push 0xb03c95c; jmp 0xeac236` = **코드 가상화 VM 진입 스텁** (섹션 0xea2000–0xfc2000 에 같은 형태 254 개).
- plain 코드에서 VM 스텁으로 점프하는 곳 9 개: **MainAppShell::[2] 0x750300 안 6 곳**, 0x753890, **0x75b000 (월드/게임 접속 하위 함수)**, 0x75b070. 점프 뒤 원래 바이트는 쓰레기 → 원 코드가 VM 바이트코드로 대체됨.
- T1 대응 0x543d30 은 plain 코드 (문자열 두 개를 0xea08c8 / 0xea07c8 로 복사). K VM 부분의 실제 동작 = **UNKNOWN** (정적으로는 VM 해석 없이는 불가).
### 5-4. HShield (K)
- K plain 이미지에 HShield 관련 문자열 0 → K 의 HShield 호출·초기화는 가상화된 시작 셸 (MainAppShell) 또는 암호화된 영역 안에 있을 것 (INFERENCE). 위치·동작 **UNKNOWN**.
- K 폴더 `HShield/` = 전체 AhnLab 패키지 (EhSvc.dll 4.1 MB, HSInst.dll, HSUpdate.exe, ahnrpt.exe, V3 모듈, 3n.mhe, 2015 로그) — 실행 시 서비스/드라이버 설치·업데이트 시도 가능성 (INFERENCE, 파일 목록 기준). T1 은 초기화 스텁, T2 는 hsbypass / EhSvc.stub (LIKELY).
