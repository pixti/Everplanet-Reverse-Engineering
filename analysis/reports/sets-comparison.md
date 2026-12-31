# 클라이언트/서버 세트 비교

Date: 2026-09-28  (파일은 절대 섞지 않음, 원본 수정 없음)

| 세트 | 경로 | 실행 경로 | 상태 |
|---|---|---|---|
| K  | `F:\dev\EverPlanet` | (구 Nexon 한국, 서비스 종료) | 원본 보존 |
| DP | `F:\dev\EverPlanet\GameClient_DP.exe` | - | 분석용 |
| T1 | `EverPlanet_Free_Server` | `PlayEverPlanet.exe` | [USER_OBSERVED] 월드 선택까지 진입, 과거 접속 성공, 2026-09-28 현재 접속 실패 |
| T2 | `EverPlanet_Free_Server_2` | `EverPlanetLauncher.exe` | [USER_OBSERVED] 로그인 화면, "서버에 연결됨", 게임 진입 가능, 화면 표시상 약 14명 플레이 (2026-09-28) |

## GameClient.exe  (CONFIRMED, sha256/PE)

| 세트 | 크기 | sha256(앞 16) | 빌드 시각(UTC) | 섹션 |
|---|---|---|---|---|
| K  | 5,139,192 | 82bbcf1082c9c7ca | 2015-11-26 06:23:42 | 패킹 (`fshejews`, `bsvurumk`) |
| DP | 13,345,970 | 0f10b53858317296 | 2015-11-26 06:23:42 | K의 메모리 덤프 (`.Tut4you`, `PE_ADS`) |
| T1 | 11,268,608 | 62e567f8443cb014 | 2014-04-07 09:43:57 | `.text .rdata .data .rsrc .import .tls` (언패킹/재구성) |
| T2 | 5,389,240 | faf285ea5592a7de | 2014-04-07 09:43:57 | 패킹 (`cpsrebcn`, `aoaldzpb`) |

- DP = K와 같은 빌드 (타임스탬프 동일) → [COMMUNITY_REPORT] "언패킹 클라이언트"는 **K의 메모리 덤프**라는 점까지 CONFIRMED.
  어떤 보호가 제거됐는지(HShield 등)는 UNKNOWN. IAT가 복구되지 않은 상태 (import 호출이 이름 없이 남음).
- T1 exe와 T2 exe는 **같은 빌드** (타임스탬프 동일). T1 = T2 계열 클라이언트의 언패킹본일 가능성 LIKELY.
  T1 exe에는 `.import` 섹션이 추가돼 있음 (언패킹 후 재구성 흔적, SUSPECTED).
- T1 런처 `PlayEverPlanet.exe`(x64)는 원격 `patches.json`으로 GameClient.exe 등을 패치함 (문자열: "client derivation metadata", "patch.applied.json").
  → T1 exe 자체가 런처가 만든(파생시킨) 파일일 가능성 SUSPECTED.

## GameClient.pin  (복호 결과, CONFIRMED)

| 세트 | countryCode | szId | package/client ver | 서버 |
|---|---|---|---|---|
| K  | kr | 1003 | 680 / 1842 | 211.39.129.201~202:3431/3432 (Nexon) |
| T1 | kr (`.bak`은 th) | 3003 | 129 / 1828 | `127.0.0.1:3431` ×8 (로컬, 런처/프록시 경유로 보임 SUSPECTED) |
| T2 | th | 3003 | 129 / 1828 | 103.4.157.9~17:3431 (원 Asiasoft IP 그대로) |

- T2는 PIN의 서버 주소가 원래 값 그대로임 → 실제 접속처는 주입 모듈(`epredirect.dll`, `epwinredir.dll`)이 바꾸는 것으로 SUSPECTED.
- T1은 PIN 자체를 127.0.0.1로 바꿨고 countryCode를 th→kr로 변경 (`.bak`과 비교해 CONFIRMED).

## 공통/상이 파일 (sha256)
- `nmcogame.dll`: K == T2 (원본), **T1만 다름** (수정본; 직접 실행 시 MessageBox를 띄우고 종료시키는 모듈, CONFIRMED by trace)
- `nmconew.dll`: T1 == T2
- `17395724.dat`: T1 == T2
- `Data/aaa.pk`: 세 세트 모두 다름 (T1은 55,174B로 더 큼)

## T2 전용 구성 (정적 관찰)
`epinject.exe`(32bit 콘솔), `epredirect.dll`, `epwinredir.dll`, `epgatepatch.dll`, `hsbypass.dll`, `EhSvc.stub.dll`,
`AhnUpGS.patched.dll`, `eppktlog.dll`, `eplogintrace.dll`, `epd3dtrace.dll`, `epleveldb.dll`, `NGM*`, `NMService.exe`,
`EverPlanetLauncher.exe`(x64, 68MB), `EverPlanetLauncher.gates`(평문 설정).
- gates 파일 내용 (CONFIRMED, 평문): `EP_INTEGRITY=enforce` → 런처가 파일을 검증하고 **다르거나 낯선 파일을 격리**함.
  → T2 폴더에는 어떤 파일도 추가하거나 수정하면 안 됨.
- `EP_HIDEIP*` = 서버 주소 은닉, `EP_ADFEED_BLOCK` = asiasoft 광고 URL 차단 (epwinredir.dll).
- 이름으로 보면 eppktlog/eplogintrace가 패킷·로그인 추적 모듈이나 역할은 UNKNOWN (파일명만으로 확정하지 않음).

## 미확인
- T1/T2 런처가 GameClient.exe에 넘기는 명령줄, 환경변수, 주입 DLL (PHASE A 동적 추적 필요)
- T1 현재 접속 실패 원인 (서버 상태 / 인증 / 주소)
