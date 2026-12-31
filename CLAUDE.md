# CLAUDE.md — EverPlanet(에버플래닛) 보존·복원 프로젝트 영구 컨텍스트

> 세션이 초기화되면 **이 파일 → `docs/java-server/WORK.md` 1장(현황판) → 필요한 4.x 절** 순서로 읽는다.
> 이 파일은 "어디에 무엇이 있고, 무엇을 하면 안 되는가"만 담는다. 진행 상태의 정본은 언제나 `docs/java-server/WORK.md`다.
> 작성 2026-11-08 (WORK.md 4.109 / 서버 HEAD `aad7350` 기준). 숫자가 바뀌면 이 파일도 같이 고칠 것.

## 1. 한 줄 요약
서비스가 끝난 한국 MMORPG 에버플래닛을 **개인 PC localhost에서 보존·재현**하는 프로젝트다(공개 서버 아님).
현재 구성: **Java 21 로컬 서버(`F:\dev\EverPlanet_Server`)** + **K 클라(공식 한국 클라)를 `nmcogame.dll` 스텁으로 띄우는 `F:\dev\EverPlanet_KShim`**.
클라 요청 336종(Pq 185 + Pu 151)에 전부 핸들러가 있다. 싱글 플레이 완성도는 약 70–75 %, 원작 정확도는 약 50 %다(WORK.md 1.1 판단값).

## 2. 3중 폴더 구조
| 폴더 | 역할 | 버전 관리 | 주의 |
|---|---|---|---|
| `F:\dev\EverPlanet` (여기) | 역공학 워크스페이스. `analysis/`(20개 하위 폴더, 파일 1,143개), `tools/`(Python), `devdata/csv/`, `docs/`, `extracted/`, 원본 클라 자료 세트 | **git 없음** | 원본 파일과 문서가 섞여 있다. 실수로 지우면 복구할 수 없다 |
| `F:\dev\EverPlanet_Server` | **현행 서버**. Java 21 / Gradle 9.7.1. main 160파일(약 37k LOC), test 49파일(테스트 클래스 44개) | 로컬 git(원격 없음, **push 금지**) | 실행할 때 `..\EverPlanet` 데이터를 상대경로로 읽는다(아래 5절). 이 폴더에는 md 문서를 두지 않는다(문서는 EverPlanet 쪽) |
| `F:\dev\EverPlanet_KShim` | K 클라 격리 실행본. `GameClient.exe`, `Data/`, 스텁 `nmcogame.dll`(원본은 `nmcogame.orig.dll`), `nmco_shim.log` | 없음 | **내부 바이너리는 절대 수정·이동 금지.** 스텁 소스는 `tools/kshim/nmco_shim/nmco_shim.c` |

**레거시(과거에 멈춤 — 현재 상태로 착각 금지):**
- 루트 `README.md`(09-27): 원칙의 원천이지만 진행 서술은 낡았다. "PHASE 0~1" 같은 표현이 그 예다.
- 루트 `WORK.md`(10-11): 옛 Python 서버 시절의 기록이다.
- `tools/local_server/ep_server.py`: 옛 Python 서버다. 지금은 golden 생성 기준, `game_console.py`, `k_*` 도구로만 쓴다.
- 루트 `RunEverPlanetServer.bat`, `RunEverPlanetServer_boost.bat`, `RunEverPlanet.bat`: Python 서버나 원본 nmcogame용이다.

## 3. 절대 원칙 (README §8–§10 + AI 원칙 요약 — 위반 금지)
1. **원본 보존**: `Data/`, `GameClient.exe`, `GameClient_DP.exe`, `GameClient.pin`, `EverPlanet_Free_Server*/`, `*.dll/*.dat/*.pk/*.rho`, `EverPlanet_KShim/` 내부 바이너리는 수정·이동·삭제하지 않는다. 실험은 복사본으로만 한다.
2. **자료 세트를 섞지 않는다**: 이름이 같아도 SHA-256이 같을 때만 같은 파일로 본다. 태국 자료를 한국 원본으로 간주하지 않는다.
   - **[A] K** = 루트 `GameClient.exe` (공식 한국 1842 빌드, **패킹됨**)
   - **[B] DP** = `GameClient_DP.exe` (K의 메모리 덤프로 CONFIRMED. **정적 분석·디스어셈블은 이것으로**)
   - **[C]** = `EverPlanet_Free_Server`(T1, 태국 1828, 언팩), `_2`(T2, 태국), `_3`(T3, K 1842 기반 커뮤니티 패치본)
   - 근거 우선순위: **K 실기 > K 정적 > K 데이터 > K 캡처 > T1/T2 > T3 > 일반 관행**. 프리서버(T3) 동작은 정답이 아니다.
3. **추측 구현 금지**: 분석보다 구현을 먼저 하지 않는다. 바이트 레이아웃 주장에는 반드시 근거(K 리더 주소, 캡처, CONFIRMED 문서)가 있어야 한다. 근거 없이 정한 값은 코드 주석과 WORK.md에 `GUESS`로 표기하고, 클라 레이아웃을 모르면 거절 응답처럼 **안전하게 실패**하게 만든다.
4. **상태 표기**: 모든 중요한 결과에 `CONFIRMED` / `LIKELY` / `SUSPECTED` / `UNKNOWN` / `DISPROVEN`을 붙인다. 서버 코드 주석에서는 `GUESS`/`LIKELY`/`UNKNOWN`을 쓴다.
5. **테스트하지 않은 기능을 성공이라고 보고하지 않는다.** "컴파일만"과 "실기 미검증"을 그대로 적는다. WORK.md 1.3-5에 따르면 정적 분석만으로 정한 필드는 실기에서 자주 틀린다.
6. 작업은 작게 나누고 결과를 문서로 남긴다. 기존 분석과 충돌하면 충돌 사실을 기록한다. 공개·다인원 서비스는 목표가 아니다.

## 4. 빌드 · 테스트 · 실행
**환경 (2026-11-08 기준)**
- JDK는 `C:\Program Files\Java\jdk-27.0.1.0.3`(PATH의 `java`) 하나뿐이다. `build.gradle`이 `options.release = 21`로 컴파일하고, Gradle 9.7.1이 JDK 27에서 정상 동작한다.
- 컴파일 옵션이 `-Xlint:all -Werror`라서 **경고 하나로도 빌드가 실패한다**(미사용 import, raw type, deprecation 등).
- git은 저장소 소유자 SID가 달라 `dubious ownership`이 난다. **전역 설정을 바꾸지 말고** 매번 `git -c safe.directory=F:/dev/EverPlanet_Server …`로 실행한다.
- 커밋 신원은 전역에 설정돼 있지 않다. 기존 이력은 `Park Jae Hyeong <pixelarttia@gmail.com>`이므로 `-c user.name=… -c user.email=…`로 지정한다.
- Python: `C:\Users\User\AppData\Local\Programs\Python\Python315\python.exe`(3.15)만 있고 **RE 패키지(capstone/unicorn/pefile/numpy/frida)는 없다.** 도구와 bat는 `py -3.13`을 전제로 하므로, 디스어셈블·에뮬레이션 도구를 쓰려면 venv(scratchpad)에 패키지를 설치해야 한다. 옛 `C:\Python315`는 사라졌다.

**명령 (CWD = `F:\dev\EverPlanet_Server`)**
```powershell
.\gradlew.bat test --console=plain --no-daemon            # 전체 테스트(약 100 s, 2026-11-08 기준 171개 통과)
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
- 예외가 아닌 쪽: autosave 스케줄러(`GameServer`, 5 s), 셧다운 훅, Admin 스레드. **REVIEW §26.1** 참조.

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
- **WORK.md 갱신 절차** (1.6):
  1. 4장에 `### 4.N 제목 (근거 종류, 날짜)` 절을 추가한다(사실/추측/근거/동작/검증/영향).
  2. 1.2 표와 1.1 숫자, 날짜를 갱신한다.
  3. 7장을 정리한다.
  - 커밋 메시지 끝에는 `Co-Authored-By`를 붙인다.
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
1. `docs/java-server/WORK.md`(정본 로그), `docs/java-server/README.md`, `CHANGELOG.md`(10-21 이후는 미반영).
2. `REVIEW.md`: Part I–III은 설계 철학과 방법론이고, **Part IV–V는 현행 코드 감사와 작업 지시서(§29 지시서 1–5)**다.
3. 패킷 명세:
   - `analysis/reports/net-message-schema.md`: 와이어 기본형, 핸드셰이크, 관측 메시지, **§5 StatArchive 비트표**(T1 리더 0x975ab0), 862 전체 표.
   - 보조 문서: `net-protocol.md`, `net-messages.md`.
   - 기계 판독용: `analysis/net/proto-catalog.json`, `msg-schema.json`(기본 경로만), `analysis/net/k-result-codes.txt`.
4. K 대응:
   - `analysis/reports/korean-client-message-compare.md`, `korean-client-static-flow.md`
   - `analysis/reports/sets-comparison.md`(자료 세트 정의와 해시)
5. 월드: `analysis/world/README.md`, `INDEX.md`(맵 키 `n1:4` ↔ 번호), `localhost-status.md`, `k-client-request-audit.md`(C2S 336 감사), `t3-comparison.md`.
6. 캡처: `analysis/net/<SET>-<시각>/{events,decoded}.jsonl`(T1 11, T2 5, T3 2 세션, 평문·양방향). K 실서버 캡처는 없다.
7. 도구 (`docs/debug-tools.md`):
   - `tools/disasm.py <pe> func|dis|xref <va>`, `tools/kq.py fdis|msg|name`(K 덤프 질의), `tools/callgraph.py`
   - `tools/dttb_emu.py`(Unicorn으로 원본 readObject 실행 — 패킷 레이아웃 오라클), `tools/combat_emu.py`(원본 피해 함수)
   - `tools/ftrace.py`/`nettrace.py`(Frida)
8. 데이터 계층: `analysis/dttb-json`(원본 디코드: 루트 = K, `T1/`) → `analysis/dttb-csv` → `analysis/catalog`(T1 큐레이션 + K 이름) → `devdata/csv`(조인 뷰).

## 8. 현재 진행 상태와 남은 과제 (2026-11-08)
- WORK.md: 4.109까지 기록. 4.102–4.108(주문서 5종 / 이름 변경·2차 비번 / 순간이동 장치 / 금고 비번 / 상시 펀이벤트 NPC / 칭호 주문서 / 시련의 탑)은 **컴파일만 된 상태로 실기와 전용 테스트가 없다.**
- WORK.md 1.4 다음 할 일: 4.102–4.108 통합 테스트 → 화면 미확인분 K 실기 일괄 확인(목록은 WORK.md 1.4-1) → 잠재능력(636 거절, 레코드 꼴 미확정), 빙고, 펀이벤트 목록, 영웅 모드, 호드.
- **REVIEW Part V 기술부채** (작업 브랜치 `pre-auto/foundation`; `master`는 `aad7350`에서 깨끗하게 유지):

| 항목 | 내용 | 상태 |
|---|---|---|
| §26.1 | autosave ↔ `PlayerCharacter` 서브객체 레이스 | 작업 중 |
| §26.5 | `MonsterBrains` 단일 LuaJ `Globals` 공유 + `cur` 컨텍스트 덮어쓰기 | 작업 중 |
| §26.3 | `SkillHandlers.archives()` 14바이트 `indexOf` 휴리스틱 → StatArchive 정식 길이 파서 | 작업 중 |
| §26.4 | `ItemRecord.layout()`이 `sub & 0x20`이면 null, `expiryOffset()`이 `sub & 0x700`이면 -1 (상급 장비 편집 불가) | 작업 중 |
| §29 지시서 5-3 | 4.102–4.108 JUnit 바이트 레이아웃·경계 테스트 | 작업 중 |
| §26.2 | `ChaSelectSerializer` `raw_tail` 오프셋 수술 | 미착수 |
| §26.6 | `catch (RuntimeException)` 후 응답 누락 → 클라 소프트락 | 미착수 |
| §27.1 | 계정·월드 데이터가 캐릭터 세이브 안에 있음 | 미착수 |
| §27.2 | 아이템 hex 저장 | 미착수 |
| §27.3 | 저장 시 전체 JSON 비교 + Windows `ATOMIC_MOVE` 재시도 없음 | 미착수 |
| §27.4 | `version=1`이 사실상 쓰이지 않음 | 미착수 |
| 지시서 1 | `F:\dev\EverPlanet` git 도입, 루트 bat 정비 | 미착수 |
| 지시서 5-1/5-2 | 서버측 장비 스탯 합산, `MoveGrids` 추격·귀환 적용 | 미착수 |

  각 항목의 진행 결과는 서버 git log(`pre-auto/foundation`)와 WORK.md에 남긴다.

## 9. 함정 메모
- `docs/java-server/WORK.md`에 있던 NUL 바이트(오프셋 125,921)는 2026-11-07에 `\0` 두 글자로 바꿨다. 다시 바이너리로 인식되면 NUL 바이트부터 확인한다.
- 테스트 수를 확인하려면 `build/test-results/test/*.xml`을 집계한다. Gradle 콘솔은 실패와 skip만 출력한다.
- `GameSession.now()`/`wallNow()`가 static 시계이고, `Invasions`와 `Inventory` serial은 `ThreadLocalRandom`을 쓴다. 그래서 완전한 결정적 재현은 아직 안 된다.
- `tools/names.json`은 T1 VA 전용인데 callgraph가 K 출력에도 그 이름을 붙인다. K 쪽에 붙은 이름을 믿지 말 것. `callgraph.py … name`은 파일을 다시 쓰므로 읽기 작업에서는 쓰지 않는다.
- `nmco_shim.log`에는 NMCO API 호출만 남는다(패킷 없음, 날짜 없음).
