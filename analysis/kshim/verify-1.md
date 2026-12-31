# KShim 네트워크 차단 검증 1 (2026-09-30 23:08–23:13) — 원본 한국 nmcogame.dll, shim 없음

조건: 방화벽 규칙 `EverPlanet-KShim-Block-*` 5 개 적용 (fw_status.ps1 로 확인), localhost 서버 `ep_server.py --entry-batch zone --country 118`,
실험 클라 `F:\dev\EverPlanet_KShim\GameClient.exe -login -loginserveraddr:127.0.0.1:3392` (RunAsInvoker) 5 회.
증거: `netwatch-verify-1.log` (23:08:19–23:11:39), `early-exit-20260930-23*.log` (Frida 관찰 전용), 서버 로그 `tools/local_server/logs/kshim-verify-1`.

| 항목 | 결과 | 근거 |
|---|---|---|
| [1] GameClient → 127.0.0.1:3392 | **CONFIRMED 가능** | connect ret=0, netwatch LOOPBACK Established (GameClient.exe PID 28048), 서버 c1–c4 CONNECT + PcFirstMessage 송신 |
| [2] 외부 outbound 차단 | **CONFIRMED 차단** | nmcogame.dll `WSAConnect → 23.76.153.105:80` ret=-1 (1 ms 이내), WinINet `InternetOpenUrlW` (everplanet.nexon.com/wiselog/initHackStart·initHackComplete·GameOver.aspx) ret=NULL (1 ms 이내), netwatch 에 GameClient 외부 TCP 0 건. (WSAGetLastError 값은 후킹 방식 때문에 0 으로 읽힘 — 10013 직접 확인은 못 함) |
| [3] 연결 주체 | GameClient.exe 프로세스 자체 (in-process): 게임 코드 → localhost connect + WinINet 비콘, **nmcogame.dll → WSAConnect** (Nexon 메신저 서버). 자식 프로세스 생성 없음 (CreateProcessW 0 건, netwatch PSTART 없음) | Frida backtrace, netwatch |
| [4] 다른 Nexon 프로세스 | NexonPlug.exe (C:\Nexon\NexonPlug, 실험 전부터 상주) 외부 연결 3 건 = 실험 전 baseline 과 동일, 실험 중 새 연결 없음. NexonLauncher64 연결 없음 | netwatch |
| [5] HShield 별도 프로세스/서비스 | 이번 실행에서는 **없음** — EhSvc.dll 로드·HSUpdate 등 실행 전 단계에서 클라이언트 종료. HShield 단계는 아직 미도달 → shim 실행 때 netwatch 로 재검증 | Frida 모듈 목록, netwatch |

## 동적으로 확인된 NMCO 호출 (원본 DLL, 방화벽 하)
```
NMCO_SetPatchOption(1)                 -> 1
NMCO_SetLocale(1)                      -> 1     # 한국 클라 = SetLocale 경로, locale 값 1 (CONFIRMED)
NMCO_CallNMFunc(0x2104 SetLocaleFunc)  in = 01016f66 0c000000 | 00000000 01000000 00000000
   nmcogame: WSAConnect 23.76.153.105:80 -> -1 (차단)
                                       -> 0 (실패), 응답 버퍼 미작성
connect 127.0.0.1:3392 -> recv PcFirstMessage -> (~120 ms) GameOver.aspx 비콘 -> closesocket -> ExitProcess(1)
```
- 해석: NMCO 초기화 실패 (SetLocaleFunc 0x2104 반환 0) → Initialize(0x1111) 미호출 → PcFirstMessage 후 조용히 종료. 방화벽 없는 원본 경로는 여기를 통과해 LoginAuth 에서 막힘 (이전 런타임).
- 요청 직렬화 헤더 `0x666f0101` (u16 0x666f + 0x01 + 0x01) + 길이 0x0c 확인 → 정적 분석의 CNMFunc 헤더와 일치.
- 클라이언트는 이 밖에 `GameClient.xml`, `profile.xml`, `profile944~999.xml`, `C:\ProgramData\Nexon\Common\nmcogame.log`, `HKLM\SOFTWARE\Nexon\Shared` 를 연다 (없어도 진행).

결론: 외부 연결은 차단되고 localhost:3392 는 통신 가능. **shim 단계로 진행 가능**. HShield 단계는 shim 실행 중 계속 감시.
