# T1 vs T2 — localhost 로그인 실험 비교 (2026-09-29)

상세: `T1-result.md`, `T2-result.md`. 각 1회 실행 기준, 두 클라이언트 동시 실행 없음.

| 항목 | T1 (EverPlanet_Free_Server, PlayEverPlanet.exe) | T2 (EverPlanet_Free_Server_2 / 설치본, EverPlanetLauncher.exe) |
|---|---|---|
| 런처가 설정하는 환경변수 | GameClient 에 `EP_LAUNCH=EPX1-…-launch-ok` | `.gates` 의 `EP_*` 를 **런처 자신의** 프로세스에 적재 (EP_HIDEIP*, EP_INTEGRITY 등). GameClient 용 EP_LAUNCH 없음 |
| GameClient 실행 인자 | `-noshield 1 -login -profile:ep -loginserveraddr:<T1 IP>:3392` | `-loginserveraddr:<T2 IP>:3431 -passport:<TOKEN>` |
| 로그인 서버 주소 전달 | 명령줄 `-loginserveraddr` (주소는 런처 exe 하드코딩) | 명령줄 `-loginserveraddr` (IP 비공개 정책 EP_HIDEIP, 포트 3431) + `-passport` 토큰 |
| EP_LAUNCH 검사 | 있음 (nmcogame.dll). 수동 설정으로 통과 | 없음 (nmcogame.dll 다른 빌드, 문자열 부재) |
| HShield | `-noshield 1` 로 비활성 (런처가 원래 주는 인자) | 활성. 실행 시 HShield 로그 2개 갱신 |
| EP_INTEGRITY | 없음 | 런처 기능(enforce). GameClient 직접 실행 경로에서는 동작하지 않음 — 우회한 것이 아니라 런처를 쓰지 않았기 때문 |
| localhost TCP 접속 | 성공 | 성공 |
| login_server.py 프로토콜 호환 | **호환** — PcFirstMessage→SyncTick×8→SyncDateTime→Login→WorldList→WorldSelect 전 구간, 월드 선택 화면 도달, 13393 접속 시도 | **로그인 전 중단** — PcFirstMessage 수신 후 C→S 0건, `Nmco::login-passport` 오류로 종료 |
| 파일 변화 | T1 폴더 변화 없음 | F: T2 폴더 변화 없음 / 설치본 HShield 로그 2개 |

결론 (이번 실험 범위)
- T1: 실행 인자 + EP_LAUNCH 환경변수만으로 로컬 로그인 서버 → 월드 선택까지 동작. 다음 병목은 월드 서버(13393, 서버 선발신 PcFirstMessage 필요).
- T2: 실행 인자만으로 localhost 연결까지는 되지만, passport 검증에서 막힘. 패치/우회 없이 진행하려면 유효한 passport 가 무엇인지(런처 발급 토큰) 확인이 필요하며, 이는 이번 범위 밖.
