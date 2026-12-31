# CLAUDE.md — EverPlanet(에버플래닛) 보존·복원 프로젝트 영구 컨텍스트

> 새 세션은 **이 파일 → `docs/STATUS.md`(상태와 할 일) → 필요한 문서만**(`docs/README.md` 가 안내) 순서로 읽는다.
> 이 파일은 "어디에 무엇이 있고, 무엇을 하면 안 되는가"만 담는다. **진행 상태와 숫자는 적지 않는다** (정본은 `docs/STATUS.md`).

## 1. 한 줄 요약
서비스가 끝난 한국 MMORPG 에버플래닛을 **개인 PC localhost에서 보존·재현**하는 프로젝트다(공개 서버 아님).
구성: **Java 21 로컬 서버(`F:\dev\EverPlanet_Server`)** + **K 클라(공식 한국 클라)를 `nmcogame.dll` 스텁으로 띄우는 `F:\dev\EverPlanet_KShim`**.

## 2. 폴더 구조
| 폴더 | 역할 | 버전 관리 |
|---|---|---|
| `F:\dev\EverPlanet` (여기) | 문서, 분석 보고서, Python 도구, 원본 클라 자료 세트, 추출 데이터 | git `main`. **화이트리스트 방식**: 직접 쓴 문서와 코드만 들어간다. 원본 · 추출 데이터 · 캡처 · 맵 도감은 git 밖이라 **지우면 복구할 수 없다** |
| `F:\dev\EverPlanet_Server` | **현행 서버**. Java 21 / Gradle | 별도 로컬 git. 실행할 때 `..\EverPlanet` 데이터를 읽는다(5절). md 문서를 두지 않는다 |
| `F:\dev\EverPlanet_Server_wt-*` | 서버 저장소의 워크트리 | 상태는 `docs/STATUS.md` 3.1 |
| `F:\dev\EverPlanet_KShim` | K 클라 격리 실행본 | 없음. **내부 바이너리 수정·이동 금지.** 스텁 소스는 `tools/kshim/nmco_shim/nmco_shim.c` |

**GitHub 백업**: `https://github.com/pixti/Everplanet-Reverse-Engineering` (**공개 저장소**). 방법과 금지 항목은 `docs/backup.md`.
- 반드시 `tools/backup.sh` 로 올린다. 서버 저장소를 직접 push 하지 않는다 (옛 커밋에 AI 공동 작성자 표시가 있어 스크립트가 걸러 낸다).
- **커밋 · PR 에 `Co-Authored-By` 나 AI 작성자 표시를 절대 넣지 않는다** (사용자 지시, 두 저장소 모두).
- 게임 데이터, 캡처, 타인의 닉네임 · 대화, 서버 주소, 계정 정보를 커밋하지 않는다. 로컬 메모는 `local/` 에 둔다.

**레거시 (현재 상태로 착각 금지):** `docs/archive/`, `**[지난 기록]**` 배너가 붙은 문서, 옛 Python 서버 `tools/local_server/ep_server.py` (golden 생성 기준과 `game_console.py` · `k_*` 도구로만 사용), 루트의 `RunEverPlanetServer*.bat` · `RunEverPlanet.bat` · `RunT1*.bat`.

## 3. 절대 원칙 (전체는 `docs/PRINCIPLES.md` — 위반 금지)
1. **원본 보존**: `Data/`, `GameClient.exe`, `GameClient_DP.exe`, `GameClient.pin`, `EverPlanet_Free_Server*/`, `*.dll/*.dat/*.pk/*.rho`, `EverPlanet_KShim/` 내부 바이너리는 수정·이동·삭제하지 않는다. 실험은 복사본으로만 한다.
2. **자료 세트를 섞지 않는다**: 이름이 같아도 SHA-256이 같을 때만 같은 파일로 본다. 태국 자료를 한국 원본으로 간주하지 않는다.
   - **[A] K** = 루트 `GameClient.exe` (공식 한국 1842 빌드, **패킹됨**)
   - **[B] DP** = `GameClient_DP.exe` (K의 메모리 덤프로 CONFIRMED. **정적 분석·디스어셈블은 이것으로**)
   - **[C]** = `EverPlanet_Free_Server`(T1, 태국 1828, 언팩), `_2`(T2, 태국), `_3`(T3, K 1842 기반 커뮤니티 패치본)
   - 근거 우선순위: **K 실기 > K 정적 > K 데이터 > K 캡처 > T1/T2 > T3 > 일반 관행**. 프리서버(T3) 동작은 정답이 아니다.
3. **추측 구현 금지**: 분석보다 구현을 먼저 하지 않는다. 바이트 레이아웃 주장에는 반드시 근거(K 리더 주소, 캡처, CONFIRMED 문서)가 있어야 한다. 근거 없이 정한 값은 코드 주석과 WORK에 `GUESS`로 표기하고, 클라 레이아웃을 모르면 거절 응답처럼 **안전하게 실패**하게 만든다.
4. **상태 표기**: 모든 중요한 결과에 `CONFIRMED` / `LIKELY` / `SUSPECTED` / `UNKNOWN` / `DISPROVEN`을 붙인다. 서버 코드 주석에서는 `GUESS`/`LIKELY`/`UNKNOWN`을 쓴다.
5. **테스트하지 않은 기능을 성공이라고 보고하지 않는다.** "컴파일만"과 "실기 미검증"을 그대로 적는다. 정적 분석만으로 정한 필드는 실기에서 자주 틀린다.
6. 작업은 작게 나누고 결과를 문서로 남긴다. 기존 분석과 충돌하면 충돌 사실을 기록한다. 공개·다인원 서비스는 목표가 아니다.

## 4. 빌드 · 테스트 · 실행
**환경 (2026-12-31 기준)**
- JDK는 `C:\Program Files\Java\jdk-27.0.1.1`(PATH의 `java`) 하나뿐이다. `build.gradle`이 `options.release = 21`로 컴파일하고, Gradle wrapper는 9.9.4다(JDK 27은 Gradle 9.8.0부터 지원, 9.7.1은 `Unsupported class file major version 71`로 실패).
- 컴파일 옵션이 `-Xlint:all -Werror`라서 **경고 하나로도 빌드가 실패한다**(미사용 import, raw type, deprecation 등).
- git은 저장소 소유자 SID가 달라 `dubious ownership`이 난다. **전역 설정을 바꾸지 말고** 매번 `git -c safe.directory=F:/dev/EverPlanet_Server …`로 실행한다.
- 커밋 신원은 전역 git 설정을 그대로 쓴다. `F:/dev/EverPlanet` 도 같은 소유자 문제가 있어 `-c safe.directory=F:/dev/EverPlanet`이 필요하다.
- Python: `C:\Users\User\AppData\Local\Programs\Python\Python315\python.exe`(3.15)만 있고 **RE 패키지(capstone/unicorn/pefile/numpy/frida)는 없다.** 도구와 bat는 `py -3.13`을 전제로 하므로, 디스어셈블·에뮬레이션 도구를 쓰려면 venv(scratchpad)에 패키지를 설치해야 한다. 옛 `C:\Python315`는 사라졌다.

**명령 (CWD = `F:\dev\EverPlanet_Server`)**
```powershell
.\gradlew.bat test --console=plain --no-daemon            # 전체 테스트(약 100 s)
.\gradlew.bat cleanTest test --console=plain --no-daemon  # UP-TO-DATE 무시하고 강제 재실행
.\gradlew.bat test --tests "dev.everplanet.server.network.AdminServerTest" --console=plain --no-daemon
.\gradlew.bat build                                       # 컴파일(-Werror) + 테스트
run-server.bat                                            # installDist → everplanet-server.bat --reference-root ..\EverPlanet --country 118
.\gradlew.bat run -PserverArgs="--country 118 --seed 1"   # 데이터 루트는 -PreferenceRoot=<path>로 교체
```
- 테스트 JVM 힙은 3 GB다. 테스트마다 전체 게임 데이터를 로드한다. 테스트는 `ep.referenceRoot` 시스템 프로퍼티(기본값 `../EverPlanet`)로 데이터를 찾는다.
- K 실기:
  1. Python 서버를 끈다.
  2. `run-server.bat`을 실행한다.
  3. `F:\dev\EverPlanet\RunKShimClient.bat`을 실행한다(`-loginserveraddr:127.0.0.1:3392`).
  - 서버를 끌 때는 3392 LISTEN 프로세스를 PID로 끈다(`taskkill /IM java.exe` 금지).
  - **사용자가 PC를 쓰는 중이면 Claude는 실기 조작(`k_login.py`/`k_drive.py`/`k_input.py`)을 하지 않는다.**
- golden 재생성은 `F:\dev\EverPlanet`에서 `py -3.13 tools/java_golden_export.py`로 한다. numpy와 unicorn이 필요하며, 결과를 서버 `src/test/resources/golden/`에 직접 쓴다.

## 5. 서버 아키텍처 핵심 (`src/main/java/dev/everplanet/server/`)
**전체 구조**
- 진입: `ServerMain` → `network/GameServer.start` → `GameServices`(불변 데이터, 지연 로드) → `CharacterStore`/`ActiveCharacter` → 핸들러 19그룹 `register` 후 `freeze`.
- **포트 3392 하나**가 LOGIN/WORLD/GAME을 모두 처리한다(첫 요청으로 역할 결정: `PqLogin` / `PqWorldMoveIn` / `PuChaEnterServer`).
- **3399** = AdminServer. 127.0.0.1 전용, 인증 없음, JSON-lines `{"op":…,"args":{…}}` → `{"ok":…,"lines":[…],"data":…}`.
  - 세션 불필요 op 3개(`ping`, `combat_sim`, `log_tail`)와 게임 op 28개(`status`, `live`, `warp`, `item`, `spawn_monster`, `exp`, `heal`, `save` …)가 있다.
  - 게임 op는 해당 세션의 executor에 넘겨 실행된다. 구현은 `network/AdminServer.java`, `game/GameAdmin.java`.

**프로토콜**
- 프레임은 `[u32 LE 길이][body]`, body는 `[u32 클래스명 해시][필드…]`다. **숫자 opcode는 없다.**
  - 해시: `h = h*0x1003f + byte`, `& 0x7fffffff`, 결과가 0이면 1(`protocol/ClassHash`).
  - 이름표는 `analysis/net/proto-catalog.json`의 862개 클래스다.
- 접두사: `Pq`(요청) → `Pr`(응답), `Pu`(통지), `Pd`(푸시), `Pc`(엔티티), `Pi`(테이블 스크립트 — 패킷 아님).
- **암호 없음**: 첫 `PcFirstMessage`에서 keyA==keyB를 보내 평문으로 만든다.
- `protocol/PacketReader`: `u8 u16 i32 u32(long) u64 f32 wstr vint bytes`. `protocol/PacketWriter`: `PacketWriter.message("PrX").u32(..).toBytes()`.
- 핸들러: `MessageDispatcher.register("PuX", (conn, body) -> …)`. body는 해시를 포함한 전체다.

**스레딩**
- 연결마다 virtual 리더 스레드가 있고, **연결당 단일 스레드 `ScheduledExecutorService`(액터)**가 그 연결의 요청과 타이머를 직렬로 처리한다. `GameSession` 필드에는 락이 없다.
- `dafe367`(작업 브랜치)부터 모든 연결의 작업과 autosave 스냅숏은 **서버 전체 게임 락**(`ActiveCharacter`, `ServerContext.gameLock()`)을 잡고 실행된다. 파일 쓰기는 락 밖에서 한다.

**패키지 지도**
| 패키지 | 내용 |
|---|---|
| `game/` | 47%, 핸들러 `*Handlers`, 세션 컴포넌트 `Reactors MonsterAi MonsterBrains(LuaJ) Planets Dungeons Buffs Loot Vitals`, `SkillHandlers` 1,191줄 |
| `character/` | `PlayerCharacter`, `CharacterSave`/`CharacterStore`/`Account`, `ChaSelectSerializer` |
| `item/` | `Inventory`, `ItemRecord`(와이어 레코드 바이트 렌즈), `ItemData` |
| `protocol/` | `StatArchive`, `GameMessages`, `ResultCodes`(K 코드 674개) |
| `world/` | `MoveGrids`, `MapState` |
| `combat/` | `ClientHitFunction`(원본 0xa030f0 포팅) |

**데이터**
- 서버는 `<referenceRoot>`(= `F:\dev\EverPlanet`)에서 다음을 직접 읽는다: `analysis/dttb-json`(K), `analysis/dttb-json/T1`, `analysis/catalog/*`, `analysis/world/grids/*.bin`, `extracted/official/GameDb/@kr/*.bml.xml`, `tools/local_server/fixtures/T1-*.json`(필수), `tools/chi_keytab.bin`.
- **`devdata/csv`와 클라 `Data/`는 읽지 않는다**(`devdata/csv`는 사람·GameConsole용 조인 뷰이고 "Generated – never edit").

**세이브**
- `saves/character-<id>.json`, `saves/account-local.json`(Jackson, 정렬 키, `.tmp` → `ATOMIC_MOVE`). git에서는 제외된다.
- 아이템은 `records{slot: hex}` 원시 와이어 바이트로 저장된다.
- 실기용 세이브는 scratchpad에 사본을 만들어 쓴다.

**테스트 seam**
- `src/test/java/.../TestServers.config()`: port 0, save off, seed 1, admin off.
- `TestClient`: 실제 loopback 소켓을 쓴다. `exchange()`가 요청 뒤 `PqSyncTick` 에코까지 받은 프레임을 응답으로 모은다.
- `ClientConnection`은 `Socket`을 받는 final 클래스라서 in-process 가짜 세션은 없다.

## 6. 근거 · 문서 규칙
문서 종류와 쓰는 규칙은 `docs/README.md`. 요점:
1. 기능을 만들었으면 `docs/java-server/WORK.md` 4장에 `### 4.N 제목 (근거 종류, 날짜)` 절을 **추가**한다(사실/추측/근거/동작/검증/영향). 지난 절과 **절 번호는 바꾸지 않는다** (코드 주석이 참조한다).
2. `docs/STATUS.md` 의 기능 표와 할 일을 고친다. 상태 숫자는 여기에만 쓴다.
3. 화면으로 확인할 것은 `docs/live-test.md` 에 추가한다.
- 근거 어휘:

| 표기 | 뜻 |
|---|---|
| `K 정적 분석` | DP/K exe 디스어셈블 |
| `K 실기` | Java 서버 + K 클라 화면 확인 |
| `T1`·`T2` | 태국 공식 서버 캡처 |
| `T3` | 커뮤니티 서버 캡처. 근거로서 최하위 |
| `T3 #N` | 패치노트/커뮤니티 항목 |
| `컴파일만` / `실기·테스트 미실행` | 미검증 |
| `Frida` | 실행 중인 K에 훅을 걸어 측정 |

- 주소 규약: `analysis/` 리더 주소(`read_fn 0x…`)의 대부분은 **T1 exe VA**다(ImageBase 0x400000). K(DP)는 862개 클래스 중 859개가 명령어 단위로 같다. K 주소는 `analysis/catalog/korean-client-message-compare.json`(`k_read`/`k_write`)과 `analysis/catalog/korean-client-flow.json`에 있다. WORK.md의 "K 리더 0x…"는 K VA다.

## 7. 어디에 무엇이 있나 (먼저 열 문서)
1. `docs/README.md`(문서 안내), `docs/STATUS.md`(상태 · 할 일), `docs/java-server/WORK.md`(구현 기록, grep 으로), `docs/java-server/README.md`(서버 구조).
2. `analysis/reports/README.md`: 분석 보고서 색인. 코드 감사는 `docs/archive/REVIEW-2026-11-07.md` Part IV–V (§19–§29).
3. 패킷 명세:
   - `analysis/reports/net-message-schema.md`(T1, 09-28 기준. K 에서 바로잡은 것은 WORK 4장에서 메시지 이름으로 grep): 와이어 기본형, 핸드셰이크, 관측 메시지, **§5 StatArchive 비트표**(T1 리더 0x975ab0), 862 전체 표.
   - 보조 문서: `net-protocol.md`, `net-messages.md`.
   - 기계 판독용: `analysis/net/proto-catalog.json`, `msg-schema.json`(기본 경로만), `analysis/net/k-result-codes.txt`.
4. K 대응:
   - `analysis/reports/korean-client-message-compare.md`, `korean-client-static-flow.md`
   - `analysis/reports/sets-comparison.md`(자료 세트 정의와 해시)
5. 월드: `analysis/world/README.md`, `INDEX.md`(맵 키 `n1:4` ↔ 번호, 로컬에만 있음), `features/`(주제별 관찰), `t3-comparison.md`.
6. 캡처: `analysis/net/<SET>-<시각>/{events,decoded}.jsonl`(T1 11, T2 5, T3 2 세션, 평문·양방향). K 실서버 캡처는 없다.
7. 도구 (`docs/debug-tools.md`):
   - `tools/disasm.py <pe> func|dis|xref <va>`, `tools/kq.py fdis|msg|name`(K 덤프 질의), `tools/callgraph.py`
   - `tools/dttb_emu.py`(Unicorn으로 원본 readObject 실행 — 패킷 레이아웃 오라클), `tools/combat_emu.py`(원본 피해 함수)
   - `tools/ftrace.py`/`nettrace.py`(Frida)
8. 데이터 계층: `analysis/dttb-json`(원본 디코드: 루트 = K, `T1/`) → `analysis/dttb-csv` → `analysis/catalog`(T1 큐레이션 + K 이름) → `devdata/csv`(조인 뷰).

## 8. 함정 메모
- `docs/java-server/WORK.md`에 있던 NUL 바이트(오프셋 125,921)는 2026-11-07에 `\0` 두 글자로 바꿨다. 다시 바이너리로 인식되면 NUL 바이트부터 확인한다.
- 테스트 수를 확인하려면 `build/test-results/test/*.xml`을 집계한다. Gradle 콘솔은 실패와 skip만 출력한다.
- `GameSession.now()`/`wallNow()`가 static 시계이고, `Invasions`와 `Inventory` serial은 `ThreadLocalRandom`을 쓴다. 그래서 완전한 결정적 재현은 아직 안 된다.
- `tools/names.json`은 T1 VA 전용인데 callgraph가 K 출력에도 그 이름을 붙인다. K 쪽에 붙은 이름을 믿지 말 것. `callgraph.py … name`은 파일을 다시 쓰므로 읽기 작업에서는 쓰지 않는다.
- `nmco_shim.log`에는 NMCO API 호출만 남는다(패킷 없음, 날짜 없음).
