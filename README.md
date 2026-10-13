# EverPlanet Server (Java)

서비스가 끝난 온라인 게임 **에버플래닛**의 한국어 클라이언트와 통신하는 개인용 로컬 게임 서버를
Java 로 다시 구현하는 프로젝트입니다. 먼저 Python 으로 만든 분석·검증용 서버
(기준 구현, 별도 프로젝트 `EverPlanet`)가 있고, 이 저장소는 그 동작을 바이트 단위로 보존하면서
Java 로 독립적으로 재구현합니다.

> 개인 PC 에서의 보존·연구 목적입니다. 원본 게임 파일과 실서버 캡처 데이터는 이 저장소에 포함하지 않습니다.

## 목표
1. 기존 한국어 클라이언트와 호환되는 TCP 게임 서버
2. 네트워크 프로그래밍, 동시성, 예외 처리, 테스트 설계를 실제 프로토콜로 학습
3. 다른 개발자가 빌드·실행·테스트·검토할 수 있는 구조와 문서

## 현재 상태 (정직한 요약)
| 범위 | 상태 |
|---|---|
| TCP 서버, 프레이밍, 직렬화, 세션 | 자동 테스트 통과 |
| 로그인 → 캐릭터 선택 → 게임 서버 → 맵 진입 → 캐릭터 선택 복귀 | 실클라 캡처 재생 테스트 통과 (응답 일부는 캡처 원본 바이트) |
| 한국어 클라이언트 실접속 | **아직 확인 전** |
| 맵 내용(NPC·몬스터), 전투, 아이템, 퀘스트 등 | 미구현 (기준 Python 구현에는 있음) |

기능별 상세 상태와 계획: [WORK.md](WORK.md)

## 기술 스택
- Java 21 (바이트코드·API 수준, JDK 21 이상에서 실행), Gradle wrapper 9.7.1
- 네트워크: `java.net` 블로킹 소켓 + 연결당 가상 스레드 (Netty·Spring 미사용 — 이유는 WORK.md 1.5)
- Jackson (JSON 데이터), JUnit 5, `java.util.logging`

## 아키텍처
```
 GameClient.exe ──TCP──▶ GameServer (accept 스레드)
                           │  연결마다 가상 스레드 1개
                           ▼
                     ClientConnection ── Frames.read ──▶ u32 길이 + 본문 (평문, 키 0)
                           │  본문 앞 u32 = 클래스 해시
                           ▼
                     MessageDispatcher (해시 → 핸들러)
                           ▼
                     EntryFlow (로그인/월드/게임 진입 흐름) ── ServerContext (시계, 토큰, 마일스톤)
                           │                                └─ T1LoginProfile (요청 → 캡처 원본 응답)
                           ▼
                     ClientConnection.send (연결별 잠금) ── Frames.encode
```
- **포트 하나**: 원작 T1 서버처럼 login / world / game 연결이 모두 같은 포트로 오고, 역할은 첫 요청으로 정해집니다.
- **평문**: 서버가 첫 메시지에서 두 키를 같게 보내 클라이언트가 암호화를 끕니다.
- **오류 정책**: 잘못된 요청 하나는 로그만 남기고 연결 유지, 복구할 수 없는 스트림 오류(길이 초과, 중간 종료)는 그 연결만 닫습니다.

## 실행
필요: JDK 21 이상, 기준 프로젝트 `EverPlanet` 폴더 (캡처 fixture·카탈로그). 기본 위치는 이 폴더 옆 `..\EverPlanet`.

```bat
run-server.bat                       :: 빌드 후 127.0.0.1:3392 에서 시작 (한국어 클라 값 --country 118)
run-server.bat --port 3400           :: 추가 옵션은 그대로 서버에 전달
```
또는
```bat
gradlew installDist
build\install\everplanet-server\bin\everplanet-server.bat --reference-root ..\EverPlanet --country 118
```
옵션: `--host`, `--port`, `--public-host`, `--world-port`, `--game-port`, `--country`, `--pin2 registered|unregistered`,
`--timeout`, `--reference-root`. Ctrl+C 로 종료.

## 테스트
```bat
gradlew test
gradlew test -PreferenceRoot=D:\path\to\EverPlanet
```
- **단위**: 클래스 해시, 정수·문자열·가변 정수 직렬화, 프레이밍(1바이트씩 분할 수신, 여러 프레임 병합, 길이 상한), 설정
- **Python 기준 비교**: `src/test/resources/golden/python-messages.json` 은 Python 빌더 출력
  (`python tools/export_python_golden.py` 로 재생성). Java 빌더가 같은 입력에 같은 바이트를 내는지 검사
- **통합**: 실클라이언트 캡처(T1-1)의 요청을 실제 소켓으로 재생해 응답을 캡처 원본/Python 결과와 비교
- **견고성**: 빈 본문, 잘린 요청, 모르는 클래스, 비정상 길이, 프레임 중간 종료

캡처 데이터가 필요한 테스트는 기준 프로젝트가 없으면 skip 됩니다 (통과로 세지 않음).

## 검증 범위와 한계
- 자동 테스트는 "서버가 캡처된 클라이언트 요청에 원작과 같은 바이트로 답한다"까지를 보여 줍니다.
  실제 클라이언트 화면 동작은 실접속으로만 확인합니다.
- 캐릭터 목록/선택은 아직 캡처된 캐릭터 그대로입니다 (세이브 기반 생성은 다음 단계).

## 프로젝트 구조
```
src/main/java/dev/everplanet/server/
  ServerMain, config/, protocol/, network/, session/, fixture/, flow/
src/test/java/...            단위·통합·견고성 테스트
src/test/resources/golden/   Python 기준 출력
tools/export_python_golden.py
run-server.bat
```

## 향후 계획
세이브 기반 캐릭터 → 맵 데이터와 Appear 생성 → 이동·포탈 → 전투·아이템·퀘스트 순서 (WORK.md 1.7).
