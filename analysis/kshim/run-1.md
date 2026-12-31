# KShim shim 첫 실행 결과 (2026-09-30 23:38) — 관찰만, 코드 수정 없음

구성: `F:\dev\EverPlanet_KShim\nmcogame.dll` = shim (SHA256 84e555cb…), 서버 `ep_server.py --entry-batch zone --country 118`
(로그 `tools/local_server/logs/kshim-run-1`), netwatch `analysis/kshim/netwatch-run-1.log`, shim 로그 `EverPlanet_KShim/nmco_shim.log`.
클라 실행: `F:\dev\EverPlanet_KShim\GameClient.exe -login -loginserveraddr:127.0.0.1:3392` (RunAsInvoker). 원본 `F:\dev\EverPlanet\` 무수정.

## 결과 요약 — 목표(World Select) 초과, **맵 진입까지 도달**
클라이언트는 종료되지 않고 (원본 DLL 은 0.5 초 내 ExitProcess(1)) "EverPlanet Client" 창 + Direct3D 렌더링으로 실행 유지 (313 MB, 응답).

서버 마일스톤 (kshim-run-1):
```
conn1: LOGIN → WORLD_LIST → WORLD_SELECT
conn2: WORLD_CONNECT → WORLD_MOVEIN → AUTH → CHA_LIST → CHA_SELECT → MOVE_SERVER
conn3: GAME_CONNECT → ENTER_SERVER → MOVE_ZONE → ZONE_ACK  (map 257, PcMonsterAppear 다수, PdChangeLevel, 캐릭터 이동/PuLeaveLog_Position)
```

## nmco_shim.log — NMCO 호출 순서 (실측)
| 시각 | 호출 | 결과 |
|---|---|---|
| init | SetPatchOption(1) | TRUE |
| init | SetLocale(1) | TRUE |
| init | CallNMFunc **0x2104** SetLocaleFunc (in=…0100000000) | reply firstInt=1 |
| init | CallNMFunc **0x1111** InitializeFunc | reply firstInt=1 |
| init | CallNMFunc **0x800c** GetSupportGameList | **UNHANDLED → FALSE** (진행 막지 않음) |
| init | CallNMFunc **0xf010** (GameLog init, "EverPlanet http://…") | **UNHANDLED → FALSE** (진행 막지 않음) |
| init | CallNMFunc **0x1002** RegisterCallback | reply firstInt=1 |
| +11s | CallNMFunc **0x110f LoginAuth** (mode=2 ID/PW, 자격 빈값) | **reply firstInt=0 (성공)** |
| 직후 | CallNMFunc **0x2105 GetNexonPassport** | reply (passport 빈값) |
| 직후 | CallNMFunc **0x2107 GetNxHWID** | reply + HWID 문자열 (outLen=67) |
| 이후 | CallNMFunc **0x110d** LoginMessenger | UNHANDLED → FALSE (진행 막지 않음) |

사용자 확인 요청 항목:
- **LoginAuth(0x110f) 호출됨** ✓, function code 예상과 일치 ✓, mode=2 (ID/PW), **반환 0(성공) 후 진행** ✓
- **LoginAuth 이후 순서 = GetNexonPassport(0x2105) → GetNxHWID(0x2107)** ✓ (정적 분석 §3 예측과 정확히 일치)
- 클라이언트가 **PqLogin 을 localhost:3392 로 전송** ✓ (74 B), 서버 **PrLogin(1689 B) 응답 → 클라이언트 정상 수용** (이후 WorldList 요청)
- 초기화 실패 코드(0x800c GetSupportGameList, 0xf010 GameLog)는 FALSE 반환해도 로그인·진행을 막지 않음 → 최소 6 코드(0x2104,0x1111,0x1002,0x110f,0x2105,0x2107)만으로 충분.

## 네트워크 격리 (netwatch-run-1)
- **GameClient EXTERNAL TCP = 0** (외부 연결 전혀 없음), LOOPBACK TCP = 3 (모두 127.0.0.1:3392, conn1/2/3)
- 전체 외부 연결 1 건 = NexonPlug.exe(29108) → 3.34.73.107:443 = 실험 전부터 상주하던 baseline (게임과 무관)
- HShield/NMService/NGM/nmco 별도 프로세스 **생성 없음** (shim 이 in-process 로 대체, 외부 통신 제거)
- 방화벽 규칙 + shim 조합으로 "GameClient → localhost:3392 만 허용" 상태 확인

## 미해결/관찰 사항 (이번엔 수정 안 함)
- LoginAuth 가 init 후 11 초 뒤 호출됨(23:38:26→37). 로그인 창 자동 진행/타이머 경로 여부는 미확인 — 다음 실행에서 화면 캡처로 확인 가능.
- UNKNOWN(정적)이던 "T1 이 LoginAuth 응답 1 로도 통과하는 이유"는 이 경로와 무관 (K 는 0=성공이 정답으로 확인됨).
- Passport/HWID 문자열이 PqLogin 74 B 의 어느 필드로 들어갔는지는 PqLogin 바이트 분석으로 후속 확인 가능 (이번 shim 은 passport 빈값이어도 통과).

결론: **한국 GameClient → 로컬 nmcogame shim → LoginAuth 성공 → PqLogin → PrLogin → World Select** 달성, 나아가 캐릭터 선택·맵 진입까지 자동 도달. shim 일반화·수정은 사용자 지시 대기.
