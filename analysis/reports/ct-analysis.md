# GameClient.CT 분석

Date: 2026-09-28
File: `F:\dev\EverPlanet\GameClient.CT` (CheatEngineTableVersion 29, 파일 날짜 2020-12-02)

## 결론 요약

| 항목 | 상태 |
|---|---|
| CT 주소는 **한국 공식 2015-11-26 빌드**(`GameClient.exe` 패킹본 / `GameClient_DP.exe` 덤프)의 코드와 바이트 단위로 일치 | CONFIRMED (DP 덤프 정적 분석) |
| CT 주소는 태국 세트1 `EverPlanet_Free_Server/GameClient.exe`(2014-04-07 빌드)와 **불일치** (0x755481이 명령어 중간, 0x756328은 int3 패딩) | CONFIRMED → 세트1 exe용이라는 가설 DISPROVEN |
| 세트2 `GameClient.exe`(2014-04-07, 패킹)와의 일치 여부 | UNKNOWN (패킹돼 정적 확인 불가). 단 세트1과 같은 빌드이므로 불일치일 가능성 LIKELY |
| 사용자가 CT를 적용해 월드 선택 화면까지 간 exe가 어느 세트의 것인지 | UNKNOWN — 사용자 확인 필요 |

모든 주소는 ImageBase 0x400000 기준 VA (= RVA + 0x400000). CE 주석 `"GameClient.exe"+3566E0` = VA 0x7566E0.

## 시작 검사 시퀀스 (한국 2015 빌드)

```
MainAppShell::[2] (0x750300)
  └─ 0x755280  StartupChecks (이름은 분석자가 붙임)
       ├─ 0x7554e0  LaunchArgs_Profile      ret 0x14 (stdcall 5인자)
       │     문자열: -profile:, -passport:, -login, Profile\%s\%s.xml, Nmco::login-passport,
       │             GameErr.webLaunching, ShellExecuteW 사용
       ├─ 0x7564a0  ServerConnect_PatchCheck ret 0xc (3인자)
       │     문자열: Connect..., Patch..., GameErr.connectionErr, cannotConnection,
       │             invalidConnectionRespond, invalidCountryCode
       └─ 0x756b00  Login                    ret 0x14 (5인자)
             문자열: Login..., GameErr.loginErr, blockedUser, serverFull, alreadyConnected,
                     " - Maintenance", Gsxs.dat (DeleteFileW)
  어느 하나라도 al=0 이면 StartupChecks 는 0 반환 → 초기화 실패
```

## 패치별 검증

### Entry 0 "ServerChk pass"
| 주소 | 원래 코드 (원 바이트) | CT 변경 |
|---|---|---|
| 0x7565AE | `je 0x756682` (`0f 84 ce 00 00 00`) — `cmp [conn+0x1c], esi(=2)` 결과, 같으면 성공 경로, 다르면 바로 뒤 `GameErr.connectionErr` 처리 | `jmp 0x756682` (연결 상태와 무관하게 성공 경로) |
| 0x756682 | 성공 경로 시작: `mov eax,[ebp-0x2c]` … 이어서 `Patch...` 처리와 0x7566E0 `call 0x759840`(패치/버전 요청) | `jmp 0x7568BE` — 함수 에필로그(`pop edi/esi/ebx; ret 0xc`)로 직행 |

- 효과: 서버 연결 확인 + 패치 확인 단계를 통째로 건너뜀. CONFIRMED (코드).
- 주의: 0x7568BE로 점프 시 `al`을 설정하지 않음. 반환값은 직전 `eax = [[0xe89a28]+0x88]`(포인터)의 하위 바이트 → 보통 0이 아니어서 "성공"으로 처리됨. 설계된 반환이 아니라 **우연에 기대는 동작** (LIKELY).
- 이름 "ServerChk pass" = 실제 동작(서버 연결/패치 검사 생략)과 일치.
- CE 주석 0x7566E0 "Terminated at" = 패치/버전 요청 `call 0x759840` 지점. 서버 응답이 없을 때 여기서 종료되던 것을 관찰한 주석으로 보임 (LIKELY).

### Entry 1 "LaunchArg pass"
| 주소 | 원래 코드 | CT 변경 |
|---|---|---|
| 0x75629F | `je 0x7562cd` (`74 2c`) — `di`(런처 모드 코드)가 0xbb9/0xbba/0xbbb 중 하나가 아니면 `GameErr.webLaunching` 오류 | `db EB` → `jmp short` (항상 통과) |
| 0x756328 | `call 0x75b920` (`e8 f3 55 00 00`), 뒤에 `test al,al` | `call Hook` → `mov eax,1; ret 4` |

- 0x75b920 = `NexonLoginUserDlg` 창 클래스를 등록(WndProc 0x75bd90)하는 **ID/비밀번호 로그인 대화상자**. 원래 반환 `ret 8`(인자 2개).
- CT Hook은 `ret 4` → **스택 4바이트 불일치**. 호출 함수가 `mov esp, ebp` 에필로그를 쓰므로 문제없이 넘어가는 것으로 보임 (LIKELY).
- 효과: 웹 런칭 필수 조건을 무시하고, 로그인 대화상자를 띄우지 않고 "성공"으로 처리. 이름과 일치 (CONFIRMED, 코드).

### Entry 2 "Terminate (Serverchk)"
| 주소 | 원래 코드 | CT 변경 |
|---|---|---|
| 0x755481 | `call 0x756b00` (`e8 7a 16 00 00`) — Login 단계, 5인자 stdcall `ret 0x14` | `call Hook` → `mov eax,1; ret 0x14` (인자 정리 일치) |

- 효과: 로그인 절차(로그인 서버 통신, 차단/점검/인원초과 검사, Gsxs.dat 처리)를 성공으로 처리.
- 이름 "Terminate (Serverchk)"는 실제로는 **Login 단계 생략**이라 설명과 부분적으로만 일치 (CONFIRMED: 설명 ≠ 동작).

## Q3 / Q4 답변 (현재까지)
- Q3: 위 표 참조.
- Q4 (월드 선택 화면까지 진입하는 이유): 한국 2015 빌드 기준, CT는 시작 검사 3단계(실행 인자/웹 런칭, 서버 연결+패치, 로그인)를 모두 성공으로 만든다.
  그래서 서버 응답 없이 다음 화면(월드 선택)으로 진행할 수 있다. 다만 월드 목록/접속은 실제 서버가 필요하다 (LIKELY).
  어느 exe에 적용했는지는 사용자 확인 필요.

## 부록: GameClient.CT 원문 (2026-10-11, 원본 파일 삭제 전 보존)

커뮤니티에서 받은 Cheat Engine 테이블 (원본 클라 배포물 아님). 원본 파일은 사용자 지시로 삭제함.

```xml
<?xml version="1.0" encoding="utf-8"?>
<CheatTable CheatEngineTableVersion="29">
  <CheatEntries>
    <CheatEntry>
      <ID>0</ID>
      <Description>"ServerChk pass"</Description>
      <LastState Activated="1"/>
      <VariableType>Auto Assembler Script</VariableType>
      <AssemblerScript>[ENABLE]
007565AE: //Checking connection 1
jmp 00756682

00756682: //Force end
jmp 007568BE

[DISABLE]
//code from here till the end of the code will be used to disable the cheat
</AssemblerScript>
    </CheatEntry>
    <CheatEntry>
      <ID>1</ID>
      <Description>"LaunchArg pass"</Description>
      <LastState Activated="1"/>
      <VariableType>Auto Assembler Script</VariableType>
      <AssemblerScript>[ENABLE]
0075629F: //Pass webLaunching
db EB

Alloc(Hook,128)

00756328: //terminate
call Hook

Hook:
mov eax,1
ret 0004
 
[DISABLE]
//code from here till the end of the code will be used to disable the cheat
</AssemblerScript>
    </CheatEntry>
    <CheatEntry>
      <ID>2</ID>
      <Description>"Terminate (Serverchk)"</Description>
      <LastState Activated="1"/>
      <VariableType>Auto Assembler Script</VariableType>
      <AssemblerScript>[ENABLE]
Alloc(Hook,128)

00755481:
call Hook

Hook:
mov eax,1
ret 0014

[DISABLE]
//code from here till the end of the code will be used to disable the cheat
</AssemblerScript>
    </CheatEntry>
  </CheatEntries>
  <UserdefinedSymbols/>
  <DisassemblerComments>
    <DisassemblerComment>
      <Address>"GameClient.exe"+3566E0</Address>
      <Comment>Terminated at
</Comment>
    </DisassemblerComment>
  </DisassemblerComments>
</CheatTable>
```
