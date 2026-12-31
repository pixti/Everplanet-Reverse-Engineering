# 파일 정리 분류 (2026-10-11 조사, 삭제는 아직 안 함)

목적: 루트/ tools / analysis 의 bat·md·로그·중간 산출물을 "필수 / 보관 / 정리 후보 / 확인 필요"로 나눈 기록.
**이 문서는 기록만 함. 실제 삭제·이동은 사용자 결정 후 별도로 진행.**

분류 기준
- **필수**: 지금 서버·클라 실행이나 selftest 에 쓰임. 지우면 안 됨.
- **보관**: 실행엔 안 쓰지만 분석 근거(캡처, 보고서, 카탈로그). WORK.md 가 경로로 참조함. 지우지 말 것.
- **정리 후보**: 대체되었거나 일회성 실험 산출물, 재생성 가능한 것. 지워도 됨 (불안하면 `_archive/` 로 이동).
- **확인 필요**: 내가 판단하기 어려움 → 사용자 확인.

원본 게임 폴더(루트의 클라 파일, `Data/`, `HShield/`, `EverPlanet_Free_Server*`)는 **원본 보존 대상이므로 분류 대상에서 제외**. 건드리지 않음.

---

## 1. bat / ps1 (8 + 4개)

| 파일 | 분류 | 이유 |
|---|---|---|
| `RunEverPlanetServer.bat` | **필수** | localhost 서버 실행. 이식형(%~dp0), Python 자동탐색. 현재 표준 |
| `RunKShimClient.bat` | **필수** | 현재 주 테스트 경로 (KShim 한국 클라 → 127.0.0.1:3392) |
| `RunGameConsole.bat` | **필수** | 개발 GUI (game_console.py) |
| `RunT1Capture.bat` | 보관 | T1 추가 캡처 시 사용 (관리자 실행). 캡처 계획이 끝났으면 후보로 내려도 됨 |
| `RunT1Client.bat` | 정리 후보 | 2026-10-03 충돌 K vs T1 비교용 일회성. 경로 하드코딩. 비교 끝남 (collision-k-vs-t1.md) |
| `RunEverPlanetServer_boost.bat` | 정리 후보 | 10-01 테스트용 EXP/마블 값-매칭 오버라이드. EXP 335 하드코딩, 경로 하드코딩. GameConsole 이 대체. (ep_server 의 `--exp-find` 옵션은 아직 남아 있음 — bat 만 지워도 무방) |
| `RunEverPlanet.bat` | 정리 후보 | 원본 K 클라(HShield 포함)를 직접 실행하는 첫 시도용. KShim 으로 대체됨. **UTF-8 한글 rem 줄이 cmd 에서 깨져 루트에 `설정하지` 빈 파일을 만든 원인** (아래 3절) |
| `EverPlanet_Free_Server_3/run-public-client.bat` | 제외 | T3 배포물 원본. 건드리지 않음 |
| `tools/kshim/fw_apply.ps1`, `fw_remove.ps1`, `fw_status.ps1` | 보관 | KShim 방화벽 규칙 적용/해제. 규칙이 걸려 있으면 해제용으로 필요 |
| `tools/kshim/netwatch.ps1` | 보관 | KShim 초기 검증용 네트워크 감시. 재검증 시에만 |

→ 남길 최소 세트: `RunEverPlanetServer.bat`, `RunKShimClient.bat`, `RunGameConsole.bat` (+ 필요시 `RunT1Capture.bat`).

## 2. 루트 기타 파일

| 파일 | 분류 | 이유 |
|---|---|---|
| `설정하지` (0 byte, 10-06) | **정리 후보 (쓰레기)** | `RunEverPlanet.bat` 의 `... -> 설정하지 않음` rem 줄이 chcp 65001 상태에서 깨져 `>` 리다이렉트로 생긴 빈 파일 |
| `EverPlanet-전체-아이템코드-20261008.txt` (1.9MB) | **삭제됨 (2026-10-11)** | 사용자: T3 패치노트 일부. 같은 내용이 `T3_패치노트.xlsx` 아이템 시트에 있음. 비교 결과는 `analysis/catalog/t3-itemcode-compare.md` |
| (옛 판단) | 10-10 생성한 아이템 코드 목록. `analysis/catalog/item-catalog.csv` 에서 재생성 가능하면 후보, 사용자가 직접 보는 용도면 유지 (`analysis/` 아래로 옮기는 것도 방법) |
| `README.md`, `WORK.md` | **필수** | 프로젝트 개요 / 진행 기록 (WORK.md 3036줄, 세션 재개 기준) |
| `GameClient.exe`, `*.dll`, `GameClient.pin/.bmp`, `Gsxs.dat`, `wt.*`, `Poll.exe`, `WtPlay.exe` | 제외 | 원본 한국 클라 구성 |
| `GameClient.CT` (2020) | **삭제됨 (2026-10-11)** | 사용자: 커뮤니티에서 받은 클라 접속 참고 파일 (원본 아님). 원문 전체는 `analysis/reports/ct-analysis.md` 부록에 보존 |
| (옛 판단) | Cheat Engine 테이블. 날짜상 원본 클라와 함께 받은 것으로 보임 → 원본으로 취급해 유지 권장 |
| `GameClient_DP.exe` (2025-05, 13MB) | **필수 (유지)** | 사용자: 커뮤니티에서 받은 언패킹 참고 파일 (원본 아님). 단 K 클라는 패킹돼 있어 **K 주소 정적 분석은 전부 이 덤프 기준** — tools/k_flow_map.py, k_message_compare.py, c2s_inventory.py, collision/collision_probe_*.py (훅이 코드 바이트를 이 파일과 대조), k_esc_probe.py 등 15개 이상이 읽음. 지우면 K 분석·프로브가 깨짐 |
| (옛 판단) | 언팩/덤프본으로 추정. 정적 분석에 쓴 적 있으면 유지 |
| `Download/` (빈 폴더) | 정리 후보 | 비어 있음 (클라가 쓰는 폴더일 수 있으니 지워도 다시 생길 수 있음) |

## 3. md 문서 (총 649개)

대부분 **보관**. 문서 자체가 분석 결과이고 WORK.md 가 경로로 링크하고 있음.

| 위치 | 개수 | 분류 | 비고 |
|---|---|---|---|
| `analysis/world/**` | 569 | **보관** | 행성/던전/맵 위키 + features/state/aggro. 개수는 많지만 의도된 구조 (`INDEX.md` 로 진입). 쓰레기 아님 |
| `analysis/world/experiments/_TEMPLATE.md`, `sessions/_TEMPLATE.md` | 2 | 보관 | 템플릿 |
| `analysis/reports/*.md` | 59 | **보관** | WORK.md 각 절의 근거 보고서 |
| `docs/chi-format.md`, `docs/debug-tools.md` | 2 | **필수** | 메모리에서 재개 기준으로 지정 |
| `analysis/localtest/*.md` | 4 | 보관(낮음) | 09-29 T1/T2 로컬 테스트 결과. 역사 기록 |
| `analysis/kshim/README.md`, `run-1.md`, `verify-1.md` | 3 | 보관 | KShim 성공 근거 |
| `analysis/nmco/PROGRESS.md` | 1 | 정리 후보 | 298 byte 짧은 메모. 내용이 `k-nmco-callmap.md` 에 흡수됨 |
| `analysis/catalog/t3-itemcode-compare.md` | 1 | 보관 | |
| `analysis/k-inventory/gamedb-schema.md` | 1 | 보관 | |

md 중 확실한 정리 후보는 거의 없음. 정리하려면 "삭제"보다 오래된 보고서를 `analysis/reports/_old/` 로 옮기는 정도가 적당.
오래된 계획서 성격(완료됨): `capture-plan-T1T2.md`, `capture-plan-T1-4.md`, `world-server-plan.md`, `t1-localhost-gap-analysis.md`, `localhost-catalog-readiness.md`, `localhost-play-test-20260930.md` → `_old/` 이동 후보.

## 4. 로그 / 중간 산출물 (용량 정리 효과 큼)

| 위치 | 크기 | 분류 | 이유 |
|---|---|---|---|
| `tools/local_server/logs/` (164개) | 24MB | 정리 후보 (부분) | `ep-*.log` 77, `client-*` 29, `login-*`/`world-*` 9씩, `claude-test*`, `live1~6`, `hp-test`, `boot-*` 등 일회성 테스트. **WORK.md 가 이름으로 참조하는 로그만 남기고** (예: `ep-20261002-012229.log`) 나머지 삭제 가능. `world-*`, `world-replay-*`, `login-*` 는 09-29 구 서버 시절 로그 |
| `tools/__pycache__`, `tools/*/__pycache__` | 2.6MB | 정리 후보 | 자동 재생성 |
| `analysis/catalog-archive/2026-09-30-pre-regen` | 83MB | 정리 후보 | 카탈로그 재생성 전 백업. 재생성 검증 끝남 (`catalog-regeneration-20260930.md`) |
| `analysis/catalog/catalog-baseline.json`, `catalog-baseline-v2.json` | 140KB | 정리 후보 | v3 가 최신 |
| `tools/catalog_baseline.py` | — | 정리 후보 | `catalog_baseline_update.py`/`_v3.py` 로 대체 (v3 만 쓰면 update 도 후보) |
| `analysis/localhost-a0/` | 1.6MB | 정리 후보 | 09-30 A0 리팩터 전후 패킷 회귀 비교 산출물 (p1~p5). 검증 완료 |
| `analysis/localtest/*.png`, `*-before/after*.json` | 26MB | 정리 후보 | 09-29 스크린샷·해시 스냅샷. md 결과만 있으면 충분 |
| `analysis/kshim/*.log` | 840KB | 정리 후보 | early-exit / netwatch 원시 로그. 결과는 run-1.md/verify-1.md 에 정리됨 |
| `analysis/trace/k-collision-*.jsonl` | ~1MB | 보관(낮음) | 충돌 프로브 원시 데이터. 보고서에 반영됨, 지워도 큰 문제 없음 |
| `analysis/net/T1-*`, `T2-*`, `T3-*` 캡처 | 172MB | **보관** | 원본 캡처. 재취득 불가 (T1/T2/T3 서버 상태가 바뀜). 절대 삭제 금지 |
| `analysis/net/.*.events.sha256` | — | 보관 | 캡처 무결성 해시 |
| `analysis/catalog/*`, `dttb-json`, `dttb-csv`, `extracted/` | 대용량 | 보관 | 서버가 직접 읽음 (catalog, extracted/official) 또는 도구로 재생성 가능하지만 시간 소요 |
| `tools/local_server/saves/character-899.before-level-revert.json` | — | 정리 후보 | 10-03 레벨 되돌리기 전 백업 |
| `tools/local_server/saves/backup/` | — | **삭제됨 (2026-10-11)** — character-900.before-start-fix.json 1개 (10-07 백업) |
| (옛 판단) | — | 확인 필요 | 세이브 백업. 현재 캐릭터가 정상이면 후보 |
| `devdata/csv` | 6.5MB | 보관 | GameConsole 용, `export_data_csv.py` 로 재생성 가능 |

## 5. tools 스크립트

tools 의 .py 는 대부분 보고서/카탈로그 재현용이라 **보관**. 실행 핵심은 `tools/local_server/` (ep_server, ep_selftest, world_state, inventory, char_store, messages, wire, login_server, reactor_engine, progression, account_store, admin_*, game_console 등).

| 파일 | 분류 | 이유 |
|---|---|---|
| `tools/local_server/selftest.py`, `world_selftest.py`, `loopback_test.py`, `world_replay_test.py`, `offline_check.py`, `port_listen.py` | 정리 후보(낮음) | 09-28~29 초기 T1 login/world 서버 단계 테스트. 현재 검증 기준은 `ep_selftest.py` |
| `tools/local_server/k_login.py` | 확인 필요 | 다른 곳에서 참조 0건. KShim 자동 로그인 헬퍼 (k_drive.py 와 짝) — 자동 테스트를 다시 할 거면 유지 |
| `tools/k_esc_probe.py`, `k_teleport_probe.py`, `k_zonefx_probe.py` | 보관(낮음) | 10-07 일회성 프로브. 결과는 문서에 있음 |
| `tools/collision/collision_probe_*.py` (7개) | 보관(낮음) | 충돌 역추적 프로브. 충돌 작업 재개 시 필요 |
| `analysis/nmco/*.py`, `analysis/localhost-a0/packet_regression.py` | 정리 후보 | analysis 폴더에 섞인 일회성 스크립트 |

---

## 요약: 지워도 되는 것 (우선순위 순)

1. `설정하지` (빈 쓰레기 파일)
2. `__pycache__` 전부
3. `analysis/catalog-archive/` (83MB)
4. `analysis/localtest/` 의 png·json 스냅샷 (26MB, md 4개는 유지)
5. `tools/local_server/logs/` 중 WORK.md 미참조 로그 (≈24MB)
6. bat 3개: `RunEverPlanet.bat`, `RunEverPlanetServer_boost.bat`, `RunT1Client.bat`
7. `analysis/localhost-a0/`, `analysis/kshim/*.log`, catalog-baseline v1/v2
8. 구 서버 테스트 스크립트 (selftest.py 등 6개)

## 절대 지우면 안 되는 것

- `analysis/net/` 캡처 전체 (재취득 불가)
- `extracted/official/`, `analysis/catalog/` (서버 실행에 필요)
- `tools/local_server/` 핵심 모듈, `saves/` 의 현재 캐릭터·계정
- `WORK.md`, `README.md`, `docs/`, `analysis/reports/`, `analysis/world/`
- 원본 게임 폴더 전체

---

## 2026-10-11 처리 결과 (사용자 확인)
- 삭제: `EverPlanet-전체-아이템코드-20261008.txt`, `GameClient.CT` (원문은 ct-analysis.md 부록), `tools/local_server/saves/backup/`.
- 유지: `GameClient_DP.exe` — 원본 배포물은 아니지만 K 정적 분석의 유일한 언패킹본 (위 표).
- 새 파일: `T3_패치노트.xlsx` (T3 패치노트 전체판) → 검토 `analysis/world/t3-patch-notes.md` 2026-10-11 절, 서술형 시트 TSV `analysis/t3-patchnotes/`.
- `tools/local_server/k_login.py`: 사용자에게 용도 설명함 (KShim 자동 로그인 + 2차 비밀번호 키패드 클릭 헬퍼, 2026-10-05 Claude 가 직접 실기 조작할 때 사용). 현재는 사용자가 직접 조작하므로 안 쓰임. **2026-10-11 사용자 결정: 미사용 상태로 보관** (향후 자동화 테스트용, 삭제는 저장소 정리가 실제로 필요할 때 판단).
