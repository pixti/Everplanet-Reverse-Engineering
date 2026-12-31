# A안 1단계 — 한국 GameClient ↔ nmcogame.dll 호출 구조 (2026-09-30)

범위: **정적 분석만** (GameClient_DP.exe = K 1842 언팩 덤프, nmcogame.dll 원본, T1 대체 DLL 은 reference).
원본 GameClient.exe / nmcogame.dll / HShield / Data 무수정. shim 미작성. 동적 관찰은 네트워크 차단 승인 후.
도구: `analysis/nmco/nmco_callsites.py` (→ `analysis/nmco/k_callsites.json`), `analysis/nmco/callers_up.py`, `tools/disasm.py`.

유지 사실 (이전 런타임, CONFIRMED): 한국 GameClient.exe 실행 / `-login` + `-loginserveraddr` 필요 / localhost TCP 연결 /
PcFirstMessage 수신 / country=118 통과 / Login 대화상자 진입 / 한국 nmcogame.dll 이 Nexon 인증 경로 호출 /
Use Custom Server 비활성 / T1 nmcogame.dll 은 한국판과 다른 대체 DLL / 실행 중 외부 연결 (211.39.128.249:80,
52.78.153.209:443, 20.194.34.243:80, 23.216.159.210:80 — 주체 UNKNOWN) / 서버 미실행 시 "접속 오류" 대화상자.

---
## 1. [한국 nmcogame.dll export]
파일: `F:\dev\EverPlanet\nmcogame.dll` 391,016 B, SHA256 847517a2…, TimeDateStamp 1340606423 (2012-06-25), T2 와 동일 파일.
**PDB 경로 `e:\Work\PlatformDev\_tag\Thailand\20120625_THEP_msg\...\nmcogame.pdb`** → 한국 전용이 아니라 Nexon 메신저 래퍼 **태국(THEP) 빌드** (CONFIRMED, 문자열).
import: WININET (HttpSendRequestW, InternetConnectW…), WS2_32 (WSASocketW, WSAConnect), CreateProcessW, 파일 매핑.
문자열: `MessengerModule/nmconew.dll`, `NMService.ini`, `\NMService.exe`, `NGM.exe`, `%s\nmcogame.log`, `http://<IP>/ajax/default.aspx` 다수.

| ord | RVA | 이름 | exe 가 사용? |
|---|---|---|---|
| 1 | 0x20d0 | NMCO_CallNMFunc | **사용** |
| 2 | 0x1560 | NMCO_MemoryFree | **사용** |
| 3 | 0x18a0 | NMCO_SetLocale | **사용** |
| 4 | 0x1950 | NMCO_SetLocaleAndRegion | **사용** |
| 5 | 0x11e0 | NMCO_SetPatchOption | **사용** |
| 6 | 0x1240 | NMCO_SetUseFriendModuleOption | exe 에 이름 없음 |
| 7 | 0x1210 | NMCO_SetUseNGMOption | exe 에 이름 없음 |
| 8 | 0x1b30 | NMCO_SetVersionFileUrl | exe 에 이름 없음 |
| 9 | 0x17a0 | NMCO_SetVersionFileUrlA | exe 에 이름 없음 |
| 10 | 0x1820 | NMCO_SetVersionFileUrlW | exe 에 이름 없음 |

## 2. [GameClient.exe import/call 관계]
- exe 는 nmcogame.dll 을 **정적 import 하지 않음**. 각 export 마다 `LoadLibraryA("nmcogame.dll")` + `GetProcAddress(이름)` 으로 지연 로드 (ordinal 사용 없음 → shim 은 **이름 export** 필요).

| export | exe 로더/호출부 | 함수 포인터 전역 | 호출 규약 근거 | 시그니처 (정적) |
|---|---|---|---|---|
| NMCO_CallNMFunc | 0x6722bd (헬퍼 0x657e50) → call 0x67232b | 0xe65a08 | push 4 + `add esp,0x10` | `BOOL __cdecl (UINT32 code, BYTE* in, BYTE** out, UINT32* outLen)` 반환 1 = 성공 |
| NMCO_MemoryFree | 0x672400 / 0x672368 | 0xe65a14 | push 1 + `add esp,4` | `void __cdecl (void* p)` — out 이 exe 버퍼와 다를 때만 호출 |
| NMCO_SetPatchOption | 0x672490 ← 0x6755e4 | 0xe65a20 | push 1 + `add esp,4` | `__cdecl (1 인자)` 반환 사용 안 함 (UNKNOWN) |
| NMCO_SetLocale | 0x672520 ← 0x672e61 | 0xe65a50 | push 1 + `add esp,4` | `BOOL __cdecl (UINT32 locale)` 0 이면 이후 생략 |
| NMCO_SetLocaleAndRegion | 0x6725b0 ← 0x672f02 | 0xe65a5c | push 2 + `add esp,8` | `BOOL __cdecl (UINT32 locale, UINT32 region)` |

로드 실패 시: CallNMFunc/MemoryFree 포인터가 없으면 래퍼 0x672220 는 즉시 0 반환 (0x6723a1).

### CallNMFunc 버퍼 형식 (exe 쪽, CONFIRMED)
- 요청: `[u32 0x001fca34][u32 len][len 바이트 = 직렬화된 CNMFunc][u32 0x008a119e]`, `*outLen` 초기값 0x100000, `*out` = exe 버퍼.
- CNMFunc 공통 필드: `+0 vtable`, `+4 u16 0x666f`, `+6 u16 0x0101`, `+8 u32 기능코드`, `+0xc bReply`(요청 직렬화 때 1, 역직렬화 때 0), `+0x20/+0x24 결과`, `+0x28…` 클래스별.
- 응답 본문 헤더 (0x6587a0): 첫 u32 의 상위 16비트 == 0x666f 여야 유효, 하위 바이트 = 버전 (2 이면 별도 경로), 두 번째 u32 = 길이.
  유효하면 **첫 int → CNMFunc+0x24** (=래퍼 반환값). 헤더 불일치면 +0x24 는 생성자 초기값 0 유지.
- 공통 래퍼 `0x672220 = int __stdcall CallFunc(NMCOClientObj*, CNMFunc*)` (ret 8): CriticalSection → vtable+8 직렬화 → CallNMFunc → 성공 시 vtable+0x14 역직렬화 → `+0x24` 반환, 실패 시 0.

### 래퍼 호출 지점 54 개 → CNMFunc 클래스 (RTTI, CONFIRMED)
| 분류 | 클래스 (코드) | exe 메서드 |
|---|---|---|
| 초기화 | CNMSetLocaleFunc (0x2104) | 0x672e40, 0x672ee0 |
| 초기화 | CNMInitializeFunc (0x1111) | 0x672f80 |
| 초기화 | CNMRegisterCallbackFunc (0x1002), CNMResetCallbackFunc (0x1003) | 0x673000, 0x673090 |
| **인증** | **CNMLoginAuthFunc (0x110f)** — ctor 2종 | 0x673100 (passport), 0x673160 (ID/PW) |
| **인증** | CNMGetNexonPassportFunc (0x2105) | 0x673240 |
| **인증** | CNMGetNxHWIDFunc (0x2107) | 0x673330 |
| 인증 | CNMLogoutAuthFunc (0x1110) | 0x6731c0 (종료 시) |
| 부가 | CNMGetMyInfoFunc | 0x6737a0 (로그인 실패 경로 등) |
| 메신저/부가 | LoginMessenger 0x110d, LogoutMessenger 0x110e, LoginVirtual, GetMyVirtualUserList 0x1105, ChangeMyLevel, RemoveMyVirtualUser 0x1109 | 0x6733f0 … 0x673720 |
| 친구/쪽지 | GetFriendList 0x4001, ConfirmNewFriend 0x4004, Add/Delete/ChangeCategory, Block/Add/Delete/MoveFriend, SendNoteMsg, GetNoteBox2 0x6005, ProcessNote 0x6003, RequestNewFriendData | 0x673a40 … 0x674090, 0x92a580 |
| NGM | IsNGMInstalled 0x8017, GetSupportGameList 0x800c, GetGameShortName 0x800f, ExecuteNGMPatcher | 0x6741d0 … 0x674310, 0x757a50 |
| 게임 세션/채팅 | GSRegisterCallback 0xc001, GSWantClose 0xc002, GSInviteUserEx, GSGetMemberList 0xc005, GSGetInviteCandidateList 0xc007, CSSendChatMessage 0xc101, RequestChatSessionEx | 0x674770 … 0x674c40, 0x9256c0, 0x9262e0 |
| 게임 로그 | GameLogGetSessionID 0xf014, WriteStageLog, WriteErrorLog 0xf013, Finalize 0xf011 | 0x674cf0 … 0x675e30, 0x7539e0 |
(코드가 비어 있는 ctor 생성 클래스의 기능 코드는 LoginAuth 만 수동 확인. 나머지는 로그인 무관이라 미확인.)

### CNMLoginAuthFunc (0x110f) 인자 구조 (CONFIRMED, ctor 0x671110 / 0x6711b0)
| 오프셋 | 내용 | passport 모드 | ID/PW 모드 |
|---|---|---|---|
| +0x28 | 모드 | 1 | 2 |
| +0x2c | wchar[0x1000] passport | 인자 | 빈 문자열 |
| +0x202c | wchar[0x100] ID | 빈 | 인자 |
| +0x222c | wchar[0x40] password | 빈 | 인자 |
| +0x22ac/+0x22b0 | u32 0 | | |
| +0x22b4 | wchar[0x400] | 빈 | 빈 |
| +0x2ab4 | u32 | 0 | 호출자 인자 (0x6761c4 에서 0) |
| +0x2ab8 | u32 20000 (0x4e20) | | |
응답 파서 0x671530: 첫 int → +0x24 (결과 코드). bReply 경로에서 +0x28, 문자열들 재수신.

### 결과 코드 의미 (CONFIRMED, 0x6764f0 표)
- **LoginAuth: 0 = 성공** (0x6760be / 0x6761ce `test eax,eax; jne 오류`). 오류 코드 = 20000+n:
  20000 serverFailed, 20002 serviceShutdown, 20003 notAllowedLocale, 20006 wrongID, 20007 blockedIP, 20008 tempBlockedByLoginFail,
  20009 tempBlockedByWarning, 20010 blockedByAdmin, 20015 invalidPassport, 20021 notAllowedServer, 20025 userNotExists,
  20026 wrongPassword, 20027 withdrawnUser, 20028 wrongOwner, 20036 deactivatedAccount, 그 외 unknown.
  (이전 런타임 "존재하지 않는 아이디입니다" = userNotExists/wrongID 계열과 일치, "패스포트가 맞지 않습니다" = invalidPassport)
- **Initialize: 0 이 아니면 성공** (0x6757c9 `test eax,eax; je 실패`). SetLocale 도 0 이 아니면 진행.

## 3. [로그인 시 호출 순서] (정적 제어 흐름, 실제 순서는 동적 확인 필요)
```
A. 초기화 (0x674e50, 직접 호출자 없음 — 간접 호출)
   NMCO_SetPatchOption(x)                      0x6755e4
   런처/지역 모드 0x3e9-3eb / 0x7d1-7d3 / 0xbb9-bbb 에 따라 locale 상수 선택 (0x1f011, 0x109f012 …)
   NMCO_SetLocale(loc) + CNMSetLocaleFunc      0x672e40   또는
   NMCO_SetLocaleAndRegion(loc,reg) + 0x2104   0x672ee0
   CNMInitializeFunc 0x1111                    0x6757c4  → 0 이면 실패
B. 콜백 등록 (0x675e30 ← 0x674db0) 'Nmco::initialize() (RegisterCallbackMessage)'
   ResetCallback 0x1003, RegisterCallback 0x1002
C. 로그인 (실행 인자 처리 0x7554e0)
   -passport:<p> → 0x676080 → LoginAuth(passport) 0x673100
   -login        → 로그인 창 0x75b920 → OK 처리 0x75b0d0 → 0x676180 → LoginAuth(ID,PW) 0x673160
                   실패 시 'Nmco::login Error=%s' (+ GetMyInfo)
   성공 → 로그인 모드 = 2 → GetNexonPassport 0x2105 (0x6763a0) → GetNxHWID 0x2107 (0x676490)
   → passport / HWID 문자열을 호출자에 반환 (이후 PqLogin 에 쓰이는지는 UNKNOWN — 동적 확인 대상)
D. 종료: LogoutAuth 0x1110, GameLogFinalize 0xf011
```

## 4. [각 호출의 역할]
- SetPatchOption / SetLocale(AndRegion) / Initialize / Register·ResetCallback: 모듈 초기화 — 로그인 전 필수 경로.
- LoginAuth: Nexon 계정 인증 — **현재 막힌 지점**.
- GetNexonPassport / GetNxHWID: 인증 후 세션 토큰·하드웨어 ID 획득 — 로그인 서버 전달값 후보.
- 나머지 (메신저, 친구, 쪽지, NGM, GS, 채팅, GameLog): 부가 기능.

## 5. [확실한 부분] CONFIRMED
- 1–2 절 표 전체 (export, 동적 로드, 호출 규약, 버퍼 틀, 54 호출 지점 클래스, LoginAuth 인자 구조, 결과 코드 표).
- 원본 nmcogame.dll = Nexon 메신저 래퍼 태국 빌드, NMService / nmconew.dll / HTTP 사용.

## 6. [LIKELY]
- 외부 연결 (20.194.34.243, 52.78.153.209 등) 의 주체는 nmcogame.dll 경로 (WININET/WS2 import + NMService 실행). HShield(HSUpdate.exe) 도 후보.
- GetNexonPassport 결과가 PqLogin 의 인증 문자열로 쓰임 (T1 PqLogin 23 자 문자열과 대응 후보).
- 초기화 함수 0x674e50 은 가상 호출 (vtable) 로 불림.

## 7. [UNKNOWN]
- **T1 과의 모순**: T1 대체 DLL 은 LoginAuth 에도 범용 응답 (헤더 0x666f0101 + int 1) 을 돌려줌. K 파서 기준으로는 +0x24 = 1 → 오류 (unknown) 여야 하는데 T1 은 PqLogin 까지 진행됨. T1 클라이언트(1828) 의 판정 차이, 또는 T1 경로에서 LoginAuth 가 호출되지 않을 가능성 → **동적 관찰로만 판정 가능**.
- K 가 실제로 쓰는 런처/지역 모드 값과 SetPatchOption 인자.
- Passport / HWID 문자열이 PqLogin 의 어느 필드로 가는지, 서버가 그 값을 검사해야 하는지.
- 각 CNMFunc 의 직렬화 필드 전체 (응답 bReply 경로), 부가 기능 코드들의 기능 코드 값 일부.

## 8. [T1과의 차이] (T1 DLL = reference 만, 한국 클라이언트 적용 안 함)
| 항목 | K (원본, 391 KB) | T1 대체 (135 KB) |
|---|---|---|
| export | 10 개, 각자 구현 | 같은 10 개 이름, ord 3–10 은 전부 한 함수 0x12a0 (no-op) |
| CallNMFunc | NMService/HTTP/소켓으로 실제 처리 | 0x10004c50 (EP_LAUNCH 검사 후보) 후 코드별 분기: 0x1002, 0x110d, 0x110e, 0x4001, 0x4003–0x4008, 0x800f(→"EverPlanet") 만 특수, **나머지 (0x110f LoginAuth, 0x1111, 0x2105, 0x2107 포함) 는 범용 응답** |
| 응답 | — | `*outLen = 0x18` 고정, 반환 1 |
| 외부 통신 | WININET + WS2 + CreateProcess | WS2 connect (대상 미확인) |
| 환경 검사 | 없음 | EP_LAUNCH |

## 9. [shim에 필요한 최소 함수] (제안 — 아직 작성 안 함)
- 이름 export 5 개 필수: NMCO_CallNMFunc, NMCO_MemoryFree, NMCO_SetPatchOption, NMCO_SetLocale, NMCO_SetLocaleAndRegion (모두 __cdecl). 나머지 5 개는 exe 가 요청하지 않음 — 호환용으로 무동작 export 만 둘지 결정 필요.
- CallNMFunc 에서 실제 의미 있는 응답이 필요한 코드 (최소 후보): 0x2104 SetLocale, 0x1111 Initialize (≠0), 0x1002/0x1003 콜백, **0x110f LoginAuth (=0)**, 0x2105 Passport, 0x2107 HWID. 그 외 코드는 "실패/빈 응답" 으로 두고 클라이언트 반응을 관찰.
- 외부 통신 없음, 모든 호출/인자/응답을 로그 파일로 기록 (관찰용).
- 확정 전 필요한 동적 관찰: 실제 호출 순서·코드·요청 버퍼 (특히 LoginAuth 직렬화 바이트) 와 PqLogin 필드 대응.

---
## 10. 실험 디렉터리 (제안 — 아직 만들지 않음)
위치 제안: `F:\dev\EverPlanet_KShim\` (원본 트리 밖).
- 복사: GameClient.exe, GameClient.pin, bdvid32.dll, d3dx9_31.dll, dbghelp.dll, fmod_event.dll, fmodex.dll, Data\ (1.9 GB, 복사 — 정션은 원본 Data 에 쓰기가 갈 수 있어 제외), HShield\ (31 MB).
- 교체: nmcogame.dll → shim (2단계).
- exe 가 참조하는 기타 이름: BankPin.ini, Pin2.ini/Pin2.pin, Profile\%s\%s.xml (클라이언트가 생성), Patcher.exe, NGM.exe, NMService.exe, nmconew.dll (shim 사용 시 불필요 후보).
- F: 여유 1.6 TB.

## 11. 외부 통신 차단 방식 (제안 — 적용 안 함, 관리자 권한 필요)
1순위: Windows Defender 방화벽 **프로그램 경로 한정 outbound 차단 규칙**.
- 대상: `F:\dev\EverPlanet_KShim\GameClient.exe` (in-process 로드되는 nmcogame/EhSvc 포함) + 같은 폴더의 `HShield\HSUpdate.exe`.
- RemoteAddress = 127.0.0.0/8 을 뺀 전 범위 (`0.0.0.0-126.255.255.255`, `128.0.0.0-255.255.255.255`) + IPv6 전체 차단 → 차단 규칙은 허용보다 우선하므로 규칙 하나로 충분. 루프백 트래픽은 방화벽 필터 대상이 아니어서 localhost:3392 에 영향 없음 (적용 후 실측 확인).
- 한계: 다른 경로의 exe (예: 이미 떠 있는 NexonPlug, 원본 폴더 NMService) 는 규칙 밖 → 실험 중 `Get-NetTCPConnection` 으로 GameClient 트리 프로세스의 원격 연결을 계속 기록해 검증.
- hosts 방식은 IP 직접 연결 (관찰된 4 개 모두 IP) 을 못 막아 제외.
