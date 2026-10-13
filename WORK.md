# WORK — EverPlanet Java Server 진행 기록

이 파일 하나에 초기 조사 결과, 전환 계획, 기능별 상태, 검증 결과, 다음 작업을 기록한다.
갱신할 때는 바뀐 사실만 고친다. 근거 수준 표기는 기준 프로젝트와 같다:
`CONFIRMED`(패킷·테스트·클라 동작으로 확인) / `LIKELY` / `UNKNOWN` / `DISPROVEN`.

---

## 1. 초기 조사 결과 (2026-10-13)

### 1.1 기준 구현 (Python) 의 실제 구성 — `F:\dev\EverPlanet\tools\local_server`

| 구성 | 파일 (줄 수) | 역할 |
|---|---|---|
| 서버 본체 | `ep_server.py` (3,959) | 포트 하나(3392)에서 login / world / game 연결 모두 처리. 연결 역할은 첫 요청으로 결정. 핸들러 `on_<클래스명>` 약 150개 |
| 와이어 | `wire.py` (64), `messages.py` (636) | 클래스 해시, LE 정수, wstr, vint, 평문 프레이밍(키 0), 메시지 빌더 |
| 캡처 데이터 | `profile_t1.py` (680), `fixture_set.py`, `fixtures/*.json` (1.8 MB) | T1 실서버 캡처 원본 바이트로 응답하는 표 |
| 월드 상태 | `world_state.py` (1,418) | 맵·NPC·포탈·리액터·몬스터 Appear 생성, 스폰, 피해 공식 |
| 캐릭터 | `char_store.py`, `account_store.py`, `inventory.py`, `progression.py` | 세이브 JSON, 캐릭터 생성/삭제, 인벤토리·상점, 레벨/EXP·HP/MP 공식 |
| 게임 시스템 | `reactor_engine.py`, `reactor_machine.py`, `npc_dialog.py`, `dungeon.py`, `planet.py`, `transport.py` | 리액터 상태머신, NPC 대화, 인스턴스 던전, 마이플래닛, 열기구 |
| 관리 도구 | `admin_service.py`, `admin_server.py`(127.0.0.1:3399), `game_console.py`(GUI) | 테스트용 명령 (실서버 기능 아님) |
| 충돌 | `tools/collision/world.py` 등 | 맵 지형·벽·프랍 메시 (numpy 필요) |
| 피해 판정 | `tools/combat_emu.py` | **원본 클라이언트 함수(T1 0xa030f0)를 Unicorn 에뮬레이터로 실행** |
| 검증 | `ep_selftest.py` (3,153, part 1~40) | 모든 S2C 를 원본 클라 리더(Unicorn)로 디코드 + loopback 캡처 재생 + 기능별 검사 |

프로토콜 핵심 (기준 프로젝트 `analysis/reports/net-protocol.md`, CONFIRMED):
- 프레임 = `u32 길이(LE) + 본문`. 서버가 PcFirstMessage 의 keyA == keyB 로 보내 연결 키 0 = 평문. 암호화 경로(K≠0)는 쓰지 않는다.
- 본문 = `u32 클래스 해시 + 필드`. 해시 = 이름 바이트(부호 있는 char)에 `h*0x1003f+c`, `&0x7fffffff`, 0→1. 클라 등록 클래스 862개.
- 문자열 wstr = u32 UTF-16 코드 단위 수 + UTF-16LE. 가변 정수 vint (상위 2비트 크기, 비트5 부호).

### 1.2 재사용하는 자료 (복사하지 않고 경로로 참조)

| 자료 | 위치 (기준 프로젝트 기준) | Java 에서의 용도 |
|---|---|---|
| T1-1 실서버 캡처 | `tools/local_server/fixtures/T1-1.json` | 로그인~맵 진입 응답 원본 바이트, 통합 테스트 재생 입력 |
| 클래스 카탈로그 | `analysis/net/proto-catalog.json` | 해시→이름 (로그), 해시 함수 862건 검증 |
| 맵/NPC/몬스터/퀘스트 카탈로그 | `analysis/catalog/*.json`, `analysis/dttb-json/` | 3단계 이후 데이터 로딩 |
| 맵 캡처 스냅숏 | `fixtures/T1-*-zones.json` 등 | 3단계 Appear 생성 비교 기준 |
| Python 빌더 출력 | 이 저장소 `src/test/resources/golden/python-messages.json` | Java 빌더 바이트 비교 (생성: `tools/export_python_golden.py`) |

캡처 데이터는 실제 서버 트래픽(계정명·토큰 포함)이라 이 저장소에 넣지 않는다. 그 데이터가 필요한 테스트는
기준 프로젝트가 없으면 **skip** 된다 (통과로 세지 않음). 경로: Gradle 속성 `-PreferenceRoot=<path>`, 기본 `../EverPlanet`.

### 1.3 Java 로 새로 작성해야 하는 것
- 네트워크·프레이밍·세션 (완료, 아래 3장)
- `ep_server.py` 의 흐름 + 각 기능 모듈 (월드 상태, 캐릭터/세이브, 인벤토리, 전투, 리액터, 대화, 던전...)
- 데이터 로더 (기준 프로젝트의 추출 결과 JSON 을 읽는다. 원본 GameDb 파서를 Java 로 다시 만들 이유는 아직 없음)

Java 로 옮기지 않는 것: 분석·캡처 도구(`nettrace.py`, 프로브, 카탈로그 생성기), Unicorn 기반 원본 리더 검증
(`dttb_emu.py`) — Python 쪽에 남겨 두고 결과만 사용한다.

### 1.4 호환성 위험
| 위험 | 내용 | 대응 |
|---|---|---|
| 부호 없는 정수 | Java 에 unsigned 타입 없음. 인스턴스 id 0x7xxxxxxx/0xFxxxxxxx, tick 랩어라운드 | u32 는 `long` 으로 읽기, 쓰기는 하위 32비트 마스킹. 테스트로 확인 |
| 해시 부호 | 클라는 signed char 로 해시 | Java `byte` 가 signed → 그대로 일치 (862건 검증) |
| 시계값 | PrSyncTick 상위 dword 와 PdChaMoveZone field2 가 같은 서버 시계여야 함 (틀리면 K 클라 맵 프랍 충돌 사라짐) | `ServerClock` 하나로 통일, 테스트로 field2 ≤ tick 확인 |
| 피해 판정 | Python 은 원본 클라 함수를 Unicorn 으로 실행 | Java 는 공식(기준 `features/damage-formula.md`)을 직접 구현하고, Python 에뮬레이터 출력으로 만든 테스트 벡터로 비교 (4단계) |
| 충돌 | numpy + 맵 메시 해독(XDIC) | 3단계에서 기준 데이터 형식 재확인 후 결정. 그 전에는 충돌 없이 동작 |
| 캡처 의존 | 아직 많은 응답이 T1 캡처 바이트 재생 | 기능별로 "생성" 으로 바꿀 때마다 캡처 바이트와 비교 테스트 |
| 세이브 파일 | Python 세이브(`saves/character-*.json`)를 덮어쓰면 안 됨 | Java 는 자기 폴더(`saves/`, git 제외)를 쓴다. 기준 세이브는 읽기 전용 |
| 동시성 | 몬스터 AI·타이머가 다른 스레드에서 송신 | 송신은 연결별 `ReentrantLock`. 게임 상태 잠금 전략은 3단계에서 설계 |

### 1.5 기술 선택
| 항목 | 결정 | 이유 |
|---|---|---|
| JDK | 설치된 JDK 26 으로 빌드, `options.release = 21` | 21 LTS 바이트코드/API 로 고정 → JDK 21 이상이면 어디서나 실행. 추가 JDK 설치 불필요 |
| 빌드 | Gradle 9.7.1 wrapper (Groovy DSL) | 저장소에 wrapper 포함 → Gradle 설치 없이 `gradlew` 로 재현 |
| 네트워크 | `java.net` 블로킹 소켓 + 연결당 가상 스레드 | 프로토콜이 단순한 길이-접두 스트림, 로컬 1인 서버. Python 과 같은 연결당 스레드 모델이라 흐름 대조가 쉽고, 코드가 순차적이라 학습·리뷰 용이. NIO 셀렉터는 상태머신 코드가 늘고, Netty 는 의존성·콜백 구조 대비 이득이 없음 |
| JSON | Jackson databind | 캡처·카탈로그·세이브가 모두 JSON |
| 테스트 | JUnit 5 | 추가 라이브러리 없음 |
| 로그 | `java.util.logging` (콘솔, 한 줄 형식) | 의존성 0. 파일 로그는 필요해질 때 개수 제한을 두고 추가 |
| Spring | 사용 안 함 | TCP 게임 서버가 핵심. 관리자 API 가 필요해지면 그때 검토 |

### 1.6 프로젝트 구조 (실제로 만든 패키지만)
```
src/main/java/dev/everplanet/server/
  ServerMain            명령행 진입점
  config/ServerConfig   옵션 (Python ep_server 와 같은 이름·기본값)
  protocol/             ClassHash, PacketReader/Writer, Frames, LoginMessages, MoveZone, MessageNames
  network/              GameServer(accept), ClientConnection(연결 스레드), MessageDispatcher, ConnectionRole
  session/              ServerContext(공유 상태), ServerClock, TokenRegistry, Milestone
  fixture/              CaptureFixture(캡처 JSON), T1LoginProfile(요청→원본 응답 표)
  flow/EntryFlow        로그인~맵 진입~캐릭터 선택 복귀 흐름
src/test/...            단위 + 통합(loopback 캡처 재생) 테스트, golden 값
tools/export_python_golden.py   Python 빌더 → golden JSON
```
`world/`, `character/`, `combat/` 등은 해당 단계에서 실제 코드가 생길 때 만든다.

### 1.7 단계별 구현 순서와 완료 조건
| 단계 | 내용 | 완료 조건 |
|---|---|---|
| 1 서버 기반 | 설정, 로그, TCP, 프레이밍, 직렬화, 세션 | 단위 테스트 + 잘못된 입력 테스트 통과 ✅ |
| 2a 접속 흐름 (캡처 응답) | 로그인→월드→캐릭터 선택→게임 서버→맵 진입→캐릭터 선택 복귀 | T1-1 캡처 재생 통합 테스트 통과 ✅, **한국 클라 실기 확인** ⏳ |
| 2b 접속 흐름 (세이브 기반) | account_store / char_store 이식: PrChaList·PrChaSelect 를 세이브에서 직렬화, 캐릭터 생성·삭제 | Python 과 같은 세이브 입력 → 같은 바이트 (golden), 실기 |
| 3 월드 | 맵 데이터 로딩, PdChaMoveZone 생성, NPC/포탈/리액터/몬스터 Appear, 포탈 이동, 위치 동기화 | 캡처 스냅숏과 바이트 비교 (Python selftest part 와 같은 기준), 실기 |
| 4 게임 시스템 | 전투·피해, 몬스터 AI, 사망/부활, 아이템·인벤토리·상점, 퀘스트, 스킬·MP, 버프·포션, 탈것, 저장/복구 | 기능마다 Python selftest 해당 part 의 입력·기대값 이식 + 실기 |

---

## 2. 기능별 상태

상태: `미구현` / `구현 중` / `자동 테스트 통과` / `한국어 클라이언트 검증 완료`

| 기능 | 상태 | 비고 |
|---|---|---|
| 프레이밍 (평문, 분할/병합 수신, 길이 상한) | 자동 테스트 통과 | `FramesTest`, `ConnectionRobustnessTest` |
| 클래스 해시 / 메시지 이름 | 자동 테스트 통과 | 862 클래스 전부 카탈로그와 일치 |
| LE 정수·wstr·vint 직렬화 | 자동 테스트 통과 | vint 14개 값 Python 과 동일 |
| PcFirstMessage / PrSyncTick / PrWorldSelect / PdChaMoveServer 생성 | 자동 테스트 통과 | Python 빌더와 바이트 동일 |
| 로그인 → 월드 선택 → 캐릭터 목록 → 선택 → 게임 서버 → 맵 257 진입 | 자동 테스트 통과 | 캐릭터 목록/선택은 T1-1 캡처 캐릭터 (2b 에서 세이브 기반으로) |
| 캐릭터 선택 복귀 (PqChaOut) 후 재진입 | 자동 테스트 통과 | |
| 맵 진입 후 내용 (NPC·몬스터 등 Appear) | 미구현 | 3단계 |
| 그 외 게임 기능 전부 | 미구현 | Python 기준 구현에는 있음 (기준 `analysis/world/localhost-status.md`) |

---

## 3. 진행 기록

### 2026-10-13 — 1단계 + 2a단계
- 환경: JDK 26.0.1 (Oracle) 만 설치, Gradle 미설치 → wrapper 9.7.1 생성. Maven Central 접근 가능.
- 구현: 위 1.6 구조 전체. 응답은 Python `ep_server.py` 의 해당 핸들러와 같은 규칙
  (캡처 원본 바이트 재생 + 시계·주소·토큰·zone tick 만 생성).
- 검증 (`gradlew test`, 25 tests, 실패 0, skip 0):
  - Python golden 비교: 클래스 해시 27개, vint 14개, PcFirstMessage(209/118), PrSyncTick(T1 실캡처 바이트와도 동일), PrWorldSelect, PdChaMoveServer, 프레임.
  - 통합 `EntryFlowReplayTest`: T1-1 실클라 요청(c0 로그인, c3 월드, c4 게임, c5 복귀)을 순서대로 재생, 토큰만 교체.
    모든 캡처 응답은 T1-1 원본과 바이트 동일, PdChaMoveZone 은 field2(+24..27) 외 동일, 마일스톤 16개 순서 일치.
  - `ConnectionRobustnessTest`: 빈 본문·4바이트 미만·미지 클래스·잘린 요청 → 연결 유지, 길이 상한 초과·프레임 중간 종료 → 그 연결만 종료, 1바이트씩 분할 송신 정상.
- 실행 확인: `run-server.bat` 과 같은 경로(`installDist` 스크립트)로 기동 → 접속 시 PcFirstMessage(country 118)·PrSyncTick 응답 확인.
- **미검증**: 실제 한국어 클라이언트(KShim)로 접속. 자동 테스트 통과만으로 클라 호환을 확정하지 않는다.

---

## 4. 미해결 / 다음 우선순위
1. **한국어 클라 실기 확인 (사용자)**: Python 서버를 끈 상태에서 `run-server.bat` → `F:\dev\EverPlanet\RunKShimClient.bat`.
   기대: 로그인 → 월드 선택 → 캐릭터(T1-1 캡처 캐릭터) 선택 → 맵 257 진입 (NPC·몬스터 없는 빈 맵). 서버 로그의 마일스톤 줄로 어디까지 갔는지 확인.
2. 2b: `account_store.py` / `char_store.py` 이식 — 세이브 JSON → PrChaList / PrChaSelect 직렬화. Python 에서 같은 세이브로 만든 바이트를 golden 으로 추가해 비교.
3. 3단계 준비: 맵 데이터(`analysis/catalog/map-catalog.json`, MapDb) 로더와 PdChaMoveZone 생성(`profile_t1.build_move_zone`) 이식.
