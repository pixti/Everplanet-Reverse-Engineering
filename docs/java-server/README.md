# EverPlanet Server (Java)

원본 한국어 클라이언트가 접속하는 개인용 로컬 게임 서버다. 구조 · 실행 · 테스트를 설명한다.
상태와 할 일은 [../STATUS.md](../STATUS.md), 기능별 근거는 [WORK.md](WORK.md).

처음에는 Python 서버(`tools/local_server/ep_server.py`)를 바이트 단위로 이식했다. 지금 기준은 Python 이 아니라 K 클라이고, Python 출력은 이식한 부분의 golden 테스트에만 남아 있다. 의도적으로 다르게 만든 곳은 WORK 3.2.

## 기술 스택
- Java 21 (바이트코드·API 수준, JDK 21 이상에서 실행), Gradle wrapper 9.9.4
- 네트워크: `java.net` 블로킹 소켓 + 연결당 가상 스레드 (Netty·Spring 미사용)
- Jackson (JSON 데이터), LuaJ (보스 AI 스크립트), JUnit 5, `java.util.logging`

## 아키텍처
```
 GameClient.exe ──TCP──▶ GameServer (accept)
                           │ 연결마다: 읽기용 가상 스레드 + 단일 스레드 스케줄러 (액터)
                           ▼
                     ClientConnection ── Frames ──▶ u32 길이 + 본문 (평문, 키 0)
                           │ 본문 앞 u32 = 클래스 해시 → MessageDispatcher
                           ▼
        Entry / Movement / Npc / Item / SkillHandlers   (요청 종류별 핸들러 묶음)
                           │
                     GameSession ── Vitals · Buffs · Regions · MonsterAi · Loot · Reactors · Dungeons · Planets
                           │
        GameServices (불변 게임 데이터: 아이템·스킬·월드·NPC·퀘스트·리액터…, 지연 로딩)
        ServerContext (서버 시계, 토큰, 인스턴스 번호, 현재 캐릭터·세이브)
```
- **포트 하나**: 원작 T1 서버처럼 login / world / game 연결이 모두 같은 포트로 오고, 역할은 첫 요청으로 정해집니다.
- **평문**: 서버가 첫 메시지에서 두 키를 같게 보내 클라이언트가 암호화를 끕니다.
- **동시성**: 한 연결의 요청과 타이머(몬스터 AI, 회복 틱, 리스폰)는 그 연결의 스케줄러 한 스레드에서만 실행됩니다.
  `dafe367` 부터는 모든 연결의 작업과 저장 스냅숏이 **서버 전체 게임 락 하나**를 잡고 돕니다 (WORLD 와 GAME 연결이 같은 캐릭터를 쓰기 때문). 송신은 연결별 잠금.
- **오류 정책**: 잘못된 요청 하나는 로그만 남기고 연결 유지, 복구할 수 없는 스트림 오류(길이 초과, 중간 종료)는 그 연결만 닫습니다.
- **데이터**: 기준 프로젝트의 추출 결과(DTTB JSON, 카탈로그, GameDb XML, 맵 파일)를 경로로 읽습니다. 복사하지 않습니다.

## 실행
필요: JDK 21 이상, 기준 프로젝트 `EverPlanet` 폴더 (게임 데이터·캡처). 기본 위치는 서버 폴더 옆 `..\EverPlanet`.

```bat
run-server.bat                       :: 빌드 후 127.0.0.1:3392 에서 시작 (한국어 클라 값 --country 118)
run-server.bat --start-map 263       :: 추가 옵션은 그대로 서버에 전달
```
또는
```bat
gradlew installDist
build\install\everplanet-server\bin\everplanet-server.bat --reference-root ..\EverPlanet --country 118
```
- 세이브: `saves\` (git 제외). 처음 실행할 때 비어 있으면 기준 프로젝트의 Python 세이브를 **복사**해 옵니다 (원본은 그대로).
  `--save-dir`, `--import-saves`, `--no-save` 로 바꿀 수 있습니다.
- 옵션 목록: 잘못된 옵션을 주면 전체 사용법이 출력됩니다. 게임 옵션은 Python `ep_server.py` 와 이름·기본값이 같습니다.
- Ctrl+C 로 종료 (종료 시 저장).
- 테스트 도구: 기준 프로젝트의 GameConsole GUI(`py -3.13 ..\EverPlanet\tools\local_server\game_console.py`)가
  관리자 채널(127.0.0.1:3399, `--admin-port 0` 이면 꺼짐)로 이동·아이템·EXP·회복·몬스터 생성 명령을 보냅니다.

## 테스트
```bat
gradlew test
gradlew test -PreferenceRoot=D:\path\to\EverPlanet
```
- **단위**: 클래스 해시, 직렬화, 프레이밍, 설정
- **Python 기준 비교 (golden)**: `EverPlanet` 에서 `py -3.13 tools/java_golden_export.py` (numpy · unicorn 필요) 가 Python 기준 구현의 함수를 직접 불러
  `src/test/resources/golden/*.json` 을 만듭니다. Java 가 같은 입력에 같은 바이트·값을 내는지 비교합니다
  (메시지 빌더 80여 개, 캐릭터 직렬화, 맵 400여 개, 스킬·버프·리액터·NPC·퀘스트·몬스터 규칙).
- **T3 형식**: T3 캡처의 응답 바이트를 Java 빌더로 다시 만들어 비교
- **통합**: 실클라이언트 캡처(T1-1)의 요청을 실제 소켓으로 재생해 응답을 캡처 원본/Python 결과와 비교
- **소크**: T1 캡처 11개 세션의 게임 요청 ~760개를 실제 세이브 캐릭터에 재생 — 핸들러·타이머 오류 0 확인
- **견고성**: 빈 본문, 잘린 요청, 모르는 클래스, 비정상 길이, 프레임 중간 종료

게임 데이터·캡처가 필요한 테스트는 기준 프로젝트가 없으면 skip 됩니다 (통과로 세지 않음).

## 검증 범위와 한계
자동 테스트는 "캡처된 요청에 같은 바이트로 답한다" 까지만 보여 준다. 화면 동작은 실기로만 확인한다 → [../live-test.md](../live-test.md).

## 프로젝트 구조
```
src/main/java/dev/everplanet/server/
  ServerMain             명령행 진입점
  config/                서버·게임 옵션
  protocol/              해시, 직렬화, 프레이밍, 메시지 빌더 (GameMessages, StatArchive …)
  network/               GameServer, ClientConnection (연결 액터), MessageDispatcher
  session/               ServerContext, ServerClock, TokenRegistry, Milestone
  data/                  데이터 로더 (DTTB JSON, GameDb XML, 지연 로딩)
  character/ item/ skill/ combat/ monster/ world/ npc/ quest/ reactor/ dungeon/ planet/   게임 규칙·데이터
  fixture/               T1 캡처 (진입 응답, 재생 짝, 맵 스냅숏)
  game/                  GameSession 과 구성 요소, 요청 핸들러 묶음
src/test/java/...        단위·golden·통합·소크·견고성 테스트
src/test/resources/golden/   Python 기준 출력
run-server.bat
```
