# 한국 서비스판 (K) 클라이언트 — 추가 evidence source 가능성 조사 (2026-09-30)

범위: `F:\dev\EverPlanet` 루트 (K) 원본은 **읽기만** 했다. 실행·네트워크 연결·복사 실행 없음. localhost 코드·T1 fixture·카탈로그·baseline 무변경.
기계 판독용: `analysis/catalog/korean-client-comparison.json`. 기존 자료 재사용: `sets-comparison.md` (PIN 복호, exe 비교), `ct-analysis.md`, `dttb-schema.md` (K GameDb).

## 1. 파일 inventory · SHA256 (앞 16자리, 전체는 JSON)
| 파일 | K | T1 | T2 | 비고 |
|---|---|---|---|---|
| GameClient.exe | 82bbcf1082c9c7ca (5,139,192 B) | **7ce14cdb** | faf285ea | 세 세트 모두 다름 |
| GameClient_DP.exe | 0f10b53858317296 | – | – | K 빌드의 메모리 덤프 (기존 CONFIRMED) |
| GameClient.pin | 36d2850508036b0a | fa608e1f | b82910e1 | 서버 주소 다름 (§3) |
| GameClient.CT | bd042ed3… | – | – | K 빌드 주소용 치트 테이블 (ct-analysis.md) |
| nmcogame.dll | 847517a2… | 다름 (T1 수정본) | **K 와 동일** | |
| bdvid32 / d3dx9_31 / dbghelp / fmod_event / fmodex | | 동일 | 동일 | 공통 런타임 |
| WtPlay.exe, Poll.exe (Nextoric), Gsxs.dat, wt.game_seed_info, wt.games.run.cfg ("EverPlanet") | K 에만 | – | – | 런처류 — **2026-10-10 재점검으로 용도 확인** (`k-client-full-inventory.md` §2: Poll = 설문, WtPlay+wt.* = eastwt P2P 배포 런처, Gsxs.dat = PrGsxsData 출석 달력 캐시) |
| HShield/ | 113 파일 (AhnLab HackShield **5.6.0.0**, V3 구성요소, 로그 마지막 2015-12-10) | 없음 | 38 파일 (+ hsbypass.dll 등 우회 모듈) | |
| Data/ | 335 파일, 2.03 GB | 344 | 335 | §5 |
T1 전용: PlayEverPlanet.exe, patch.applied.json, nmcogame.dll.stub / .ep.dll, nmconew.dll 등 · T2 전용: EverPlanetLauncher, ep*.dll 주입 모듈, NGM* 등 (sets-comparison.md).

## 2. 빌드 정보
| | K | T1 | T2 |
|---|---|---|---|
| 빌드 시각 (PE) | **2015-11-26 06:23:42** | 2014-04-07 09:43:57 | 2014-04-07 09:43:57 |
| FileVersion | **1, 0, 0, 1842** | 1, 0, 0, 1828 | 1, 0, 0, 1828 |
| 패킹 | 예 (fshejews / bsvurumk) → 정적 분석은 DP 덤프로 | 언패킹·재구성 | 예 |
→ K 는 T1/T2 보다 **새 빌드** (1842 > 1828). "K 가 원본이므로 T1 과 같다" 고 가정할 수 없음.

**주의 (이번 조사 중 발견)**: T1 `GameClient.exe` 는 2026-09-29 22:43 T1 런처가 다시 패치함 (`patch.applied.json`: `client-2026-09-29-exe-friend-de-pets-v2`, `client-2026-09-29-buff-tooltip-…`, `client-2026-09-08-data-layer-0191be78` 등). 9/28 해시 62e567f8… → 현재 7ce14cdb…. 즉 **T1 exe·Data 는 런처 실행마다 바뀔 수 있는 소스**다. 오늘 사용한 T1 read 함수 주소 (proto-catalog, 9/28 exe 기준) 는 현재 exe 에서도 그대로 유효했음 (§4 대조가 성공). 카탈로그 baseline 에는 T1 exe 해시가 기록돼 있지 않음 → 다음 baseline 갱신 때 추가 제안 (이번엔 baseline 변경 안 함).

## 3. 실행 가능 여부 (정적 판단, 실행 안 함)
| 항목 | 근거 | 판단 |
|---|---|---|
| 서버 주소 | 복호된 K PIN: `211.39.129.201~202:3431/3432` (Nexon, 서비스 종료) | 원래 서버 접속 불가 — 외부 IP 로 연결 시도가 일어남 |
| 로그인 방식 | exe 에 NexonLogin 대화상자·Nexon 결제 URL (`https://nxpay.nexon.com/...`, K 전용 https 판), `nmcogame.dll` (Nexon 게임 모듈), CT Entry1 "웹 런칭 조건 + 로그인 대화상자 생략" | Nexon 웹 런칭/인증 전제 — 그대로는 로그인 단계 진입 UNKNOWN |
| 보안 모듈 | HShield 5.6 전체 (EhSvc.dll, V3 드라이버 구성요소, HSUpdate) | 실행 시 **커널 드라이버 설치·업데이트 서버 접속** 가능성 — 시스템 영향 위험 |
| 런처 | WtPlay.exe + wt.* 설정 | 용도 UNKNOWN |
| 명령줄·환경변수 | T1 은 EP_LAUNCH 환경변수 (수정 nmcogame) — K nmcogame 은 T2 와 같은 원본 | K 필요 인자 UNKNOWN |
→ **K 는 "그대로 실행해서 관찰" 이 안전하지 않고 (HShield 드라이버·외부 IP), 서버도 없다.** 동적 관찰은 §9 의 통제된 실험 (승인 필요) 으로만 제안.

## 4. 프로토콜 비교 (정적, K = DP 덤프 기준)
| 항목 | 결과 | 상태 |
|---|---|---|
| 메시지 클래스 이름 (P*: Pq/Pr/Pd/Pu/Pc/Pi…) | DP 856 = T1 856, 한쪽 전용 0 | CONFIRMED (정적) |
| 클래스 해시 | 해시 = 이름의 함수 (`h*0x1003f+ch`, 기존 CONFIRMED) → 같은 이름 = 같은 해시; 상수 0x1003f 사용 위치 DP 14 = T1 14 | CONFIRMED (정적) |
| 프레이밍·암호 (netcrypto.py) | 암호 pad 상수 4개·헤더/트레일러 상수·K 증가 상수가 DP 에 같은 개수, 그 주변 코드 명령어 열이 T1 과 동일 (encrypt 140/140, decrypt 143/143, recv 121/121, send 95/95, K 증가 113/113, 100/104) | CONFIRMED (정적 코드 동일) |
| 필드 직렬화 (msg_schema) | T1 read 함수 29 개 (로그인 → 월드 → 캐릭터 목록·선택·PIN2 → 게임 서버 진입 → 존 이동·Ack, PcFirstMessage, NPC/몬스터 등장, NPC 대화, 퀘스트 수락/보고, 상점 구매, 채팅) 를 명령어 서명으로 DP 에서 찾음: **29/29 명령어 100 % 일치** (PrChaSelect 386/386, PdChaMoveZone 135/135, PrWorldList 내부 144/144 등) | CONFIRMED (29 클래스, 정적) / 나머지 ~830 클래스 미검사 |
| 실제 K 패킷 | 캡처 없음 | **NOT_OBSERVED** |
→ 정적으로는 **K 클라가 T1 과 같은 프레이밍·암호·메시지 구조 (최소 로그인~진입 경로)** 를 쓴다. 단 서버 흐름 (응답 순서·값, PIN2·인증 분기) 은 코드 동일만으로 확정 불가.

## 5. 정적 데이터 (Catalog 관점)
**GameDb (DTTB)**: 모든 테이블에서 T1 id ⊂ K id (T1 전용 id 0), dttb 파일은 전부 다름.
| 테이블 | K | T1 | K 전용 | 레코드 동일 (전체 / 최상위 텍스트 제외) |
|---|---|---|---|---|
| Item | 23,278 | 22,943 | 335 | 4,927 / 22,252 |
| Npc | 1,164 | 1,154 | 10 | 62 / 87 (대사가 중첩 목록 안에 있어 텍스트 차이가 남음) |
| Quest | 2,349 | 2,337 | 12 | 165 / 1,416 |
| Monster | 1,711 | 1,668 | 43 | 1,581 / 1,581 |
| Skill | 4,489 | 4,415 | 74 | 109 / 3,322 |
| Buff | 4,636 | 4,592 | 44 | 236 / 4,589 |
| Reactor / Region / Achv / ItemSet / EventSpace | 2,861 / 733 / 533 / 680 / 225 | 2,827 / 721 / 515 / 636 / 215 | 34 / 12 / 18 / 44 / 10 | 117 / 1,177 · 8 / 720 · 31 / 31 · 59 / 76 · 8 / 190 |
| Recipe / QuestGroup / ItemStatPreset / Breakable / Guardian / Couple | 같은 수 | | 0 | 텍스트 제외 대부분 동일 |
| GeneralScriptTable | id 가 해시형이라 비교 불가 (공통 id 1) | | | UNKNOWN |
**MapDb**: K 455 (cp949) / T1 = T2 452; K 전용 3 (i78 레이어).
**Data (CHI)**: 335 공통 파일 중 **263 동일 · 72 다름** (aaa.pk 포함), T1 에만 9 개. T1 vs T2 는 325 동일 · 10 다름 — T1 런처 패치 (`data-layer-0191be78` 등) 가 일부 차이의 원인 LIKELY.
**맵 파일**: 지금까지 Map/NPC/Monster Catalog 의 K_STATIC 오브젝트는 이미 **K 맵 파일** 이었고, T1 캡처와 instance·좌표가 맞았다 (NPC 50/50, 몬스터 109/109, 포털 19/19, 리액터 144/144). → K 맵 파일은 T1 과 모순 없는 evidence 로 이미 쓰이고 있다.

## 6. A / B / C / D 구분
**A. K 에서 실제 관측 가능한 것 (지금까지 관측된 것)**: 없음. K 는 이 프로젝트에서 한 번도 실행·캡처되지 않음 (T1 CT 실험은 적용 exe 가 어느 세트인지 UNKNOWN 으로 기록됨).
**B. K 정적 데이터에서 확인 가능한 것**: 빌드 1842 (2015-11-26), 패킹, Nexon 서버 주소 (PIN), HShield 5.6, Nexon 로그인/결제 문자열, 메시지 클래스 856 개 이름·해시, 암호·프레이밍 코드, 29 개 메시지 read 함수, GameDb 전 테이블 (T1 상위 집합), MapDb 455, K 맵 파일 (오브젝트 배치), Data 335 파일.
**C. T1 에서만 확인되고 K 에서는 아직 확인되지 않은 것**: 모든 실제 서버 흐름과 값 (로그인·월드·PIN2·캐릭터·게임 진입·존 이동·NPC 대화/서비스·퀘스트·상점·되사기·아이템 사용·전투·드롭·포털), instance id 규칙의 실제 동작, 캡처 참조맵, T1 런처 (EP_LAUNCH, 127.0.0.1 PIN, 패치 시스템), localhost 에서의 클라 동작.
**D. K 에서 확인되지만 T1 에는 없는 것**: K 전용 레코드 (Item 335, Npc 10, Quest 12, Monster 43, Skill 74, Buff 44, Reactor 34 …), MapDb i78 3 맵, 더 새 빌드 (1842), HShield 전체 + 업데이트 구성, WtPlay/wt.* 런처 파일, https 결제 URL (T1 은 http), 한국어 텍스트.

## 7. T1 과의 공통점 / 차이 요약
- 공통 (정적 CONFIRMED): 메시지 이름·해시, 프레이밍·암호, 로그인~진입 주요 메시지 직렬화, T1 id 전부 K 에 존재, 텍스트 외 값 대부분 동일, 공통 런타임 DLL, 맵 파일 배치가 T1 서버 동작과 맞음.
- 차이: 빌드 (1842 vs 1828), 서버 주소·인증 (Nexon vs 127.0.0.1/런처), 보안 모듈, 데이터 추가분 (K 상위 집합), Data 72 파일, 텍스트 언어.

## 8. UNKNOWN
K 실행 흐름 (HShield·nmcogame·WtPlay 동작, 필요한 인자), K 가 T1 형식 로그인 서버 (ep_server) 에 붙을 수 있는지, 830 여 개 미검사 메시지의 직렬화, K 서버 응답 순서·값, K-only 데이터가 요구하는 서버 기능.

## 9. 다음 실험 제안 (전부 승인 필요, 원본 무수정)
1. **(정적, 위험 없음)** DP 에 read 함수 서명 대조를 전체 862 클래스로 확대 → 직렬화 동일/상이 목록.
2. **(정적)** DP 에서 PIN 로딩·NexonLogin·HShield 초기화 분기 위치 찾기 (T1 의 EP_LAUNCH/nmcogame 분석과 같은 방식) → 실행 전 흐름 예측.
3. **(동적, 통제)** K 폴더의 **복사본** (별도 디렉터리, 원본 무수정) 에서 GameClient 를 Frida 계측 (tools/nettrace.py 와 같은 방식) 으로 실행, **외부 네트워크 차단** 상태에서 초기화·HShield·첫 connect 시도까지만 관찰. HShield 가 드라이버를 설치하려 하면 중단. — 시스템 영향 가능성 있음, 사용자 판단 필요.
4. **(동적, 3 이후)** 복사본의 PIN 만 127.0.0.1 로 바꾼 사본으로 ep_server (T1 흐름) 에 접속 시도 → 로그인 → 캐릭터 선택 → 게임 진입까지 K 가 T1 과 같은 흐름인지 비교. 결과는 T1 fixture 와 섞지 않고 `analysis/net/K-*` 로 분리.
