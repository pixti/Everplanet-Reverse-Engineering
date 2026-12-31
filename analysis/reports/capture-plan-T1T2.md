# 실서버 관찰 캡처 계획 — T1 / T2 (2026-09-29, 계획만, 실행·코드 수정 없음)

> **[지난 기록]** 끝난 캡처의 계획서다. 세션 목록은 [net/sessions.md](../net/sessions.md).

방향 전환: T1 localhost 복원(PIN2 / PrLogin +0x28 실험)은 중단. 실제 정상 서버 세션을 read-only 로 캡처해
"게임 행동 ↔ 패킷/서버 응답" 을 확정하고, 이후 localhost 복원에 사용한다.
금지: GameClient/Data/GameDb/T2 파일 수정, EP_INTEGRITY 변경, 패킷 주입·변조, localhost 서버, +0x28 실험, PIN2 우회, 기존 캡처 덮어쓰기.

## 1. 현재 도구 (확인 결과)
| 도구 | 기능 | 상태 |
|---|---|---|
| `tools/nettrace.py run --set T1\|T2 --launcher <exe>` | 런처를 띄우고 자식 GameClient 에 Frida 주입(child gating) | T1 에서 사용됨 (09-28, 3 세션) |
| `tools/nettrace.py run --set T1\|T2 --wait GameClient.exe` | 이미/나중에 뜨는 GameClient 에 attach | T2 에서 사용됨 (09-28) |
| 수집 항목 | pkt(평문, 방향, 클래스, 원본 hex, t), sock(connect/close), file, chi, lookup(테이블 조회), cmdline, proc, mark | 암호화 안쪽(writeObject 직후 / readObject 직전) 후킹 → 항상 평문 |
| 훅 안전장치 | 메모리 코드 바이트가 T1 참조 exe 와 일치(code-match)할 때만 게임 훅 설치 (T2 패킹 대비) | 09-28 추가 |
| `tools/nettrace.py mark "텍스트"` | 아무 터미널에서 현재 세션(analysis/net/CURRENT)의 marks.txt 에 추가 → 세션에 mark 이벤트(t) 기록 | 사용됨 |
| `tools/nettrace.py decode <세션>` | 원본 T1 readObject(Unicorn)로 전 패킷 디코드 → decoded.jsonl | PrChangeQuickSlot type2/7 만 실패(에뮬 한계) |
| `tools/net_analyze.py <세션>` | 한 세션 report.md/json: mark 구간별 시퀀스, 접두사 방향, 카탈로그 연결, DTTB id 교차참조, 민감값 마스킹 | 단일 세션만 |
| `analysis/net/proto-catalog.json` | 862 클래스 (hash, 팩토리, vtable, read/write fn, 스켈레톤) | decode/analyze 가 클래스명·구조 연결에 사용 |
| `tools/msg_schema.py`, `proto_catalog.py` | 카탈로그/스키마 생성 | – |
- 권한: GameClient·런처 모두 관리자 필요 → nettrace 는 관리자 터미널(또는 UAC 승인)에서 실행. Claude 셸은 비관리자.

## 2. 기존 캡처 형식
`analysis/net/<SET>-<YYYYMMDD-HHMMSS>/`: `events.jsonl`(원본, 로컬 전용), `marks.txt`, `decoded.jsonl`(decode 후), `report.md/json`(analyze 후). `CURRENT` = 마지막 세션 경로.
| 세션 | 방식 | 내용 |
|---|---|---|
| T1-20260928-203622 / -203916 | launcher | 패킷 0 (초기 시도) |
| T1-20260928-204328 | launcher | 86 pkt: 로그인 → WorldList → WorldSelect ×10 (정원초과 -1) — **ChaList 이후 없음**, lookup/code-match 기능 이전 버전 |
| T2-20260928-205605 | wait | 843 pkt: 로그인 → 월드 진입 → 전투 3회, mark 5개 (보존 대상, 덮어쓰기 금지) |
- 패킷 중복 여부 확인: T1 86 중 고유 84, T2 843 중 고유 842 (같은 ms 동일 메시지) → 이중 훅 문제 아님.

## 3. 가능 여부
- **T1 실서버 캡처: 가능** — 기존과 같은 `--launcher EverPlanet_Free_Server\PlayEverPlanet.exe` (런처가 EP_LAUNCH·서버 주소 설정, 환경 무변경). T1 exe = 참조 exe 라 훅 주소 그대로.
- **T2 실서버 캡처: 가능** — 기존과 같은 `--wait GameClient.exe` + 사용자가 T2 런처로 정상 로그인. code-match 후에만 훅 설치.
- 두 세트는 같은 `events.jsonl` 형식으로 저장됨 → 동일 decode/analyze 적용 가능.

## 4. 필요한 추가 작업 (승인 후)
1. **세션 비교 도구 신규 (`tools/net_compare.py`)** — 기존에 없음. 두 decoded 세션을 mark 구간별로 정렬해
   (dir, class) 시퀀스 정렬(diff), 한쪽에만 있는 패킷, 같은 클래스·다른 payload(필드 단위, 민감 클래스 마스킹), 상대 시각 비교를 report 로 출력.
2. `net_analyze.py` 의 DTTB id 교차참조 기준 데이터가 `analysis/dttb-csv/ids.tsv` = **K(한국 공식) 데이터** → 세트별(`extracted/T1`, `extracted/T2`) id 로 바꾸는 옵션 필요.
3. 실험 목록 파일 `analysis/net/sessions.md` (세션 폴더 ↔ 실험 A~E/T1 대응, 수동 기록) — 코드 아님.
4. (선택) mark 입력 편의: 이 Claude 세션에서 `! python tools/nettrace.py mark "..."` 로 사용자가 직접 입력 가능 (별도 코드 불필요).

## 5. 실험 절차 (세션마다 1개 행동)
공통: ① 관리자 터미널에서 nettrace 시작 → ② 사용자가 행동 직전 mark → 행동 → 결과 확인 후 mark → ③ 종료 후 Ctrl+C → ④ `decode` → `net_analyze` → 비교.
| 세션 | 명령 | mark 예 | 행동 |
|---|---|---|---|
| T2-A | `run --set T2 --wait GameClient.exe` + T2 런처 로그인 | "캐릭터 목록", "게임 시작 클릭", "월드 진입 완료" | 캐릭터 선택 → 월드 진입만 |
| T2-B | 동일 | "NPC 클릭 직전", "대화창 표시" | NPC 1명 클릭 |
| T2-C | 동일 | "퀘스트 수락 직전", "수락 완료" | 퀘스트 1개 수락 |
| T2-D | 동일 | "공격 시작", "처치/드롭" | 몬스터 1마리 처치 |
| T2-E | 동일 | "포털 진입 직전", "새 맵 도착" | 포털 이동 1회 |
| T1-1 | `run --set T1 --launcher EverPlanet_Free_Server\PlayEverPlanet.exe` | "캐릭터 목록", "슬롯 클릭", "게임 시작 클릭", "PIN2 버튼", "뒤로가기" | 행동마다 mark 후 10 s 대기 |
(B~E 도 로그인·월드 진입 구간은 매번 포함되지만 mark 로 행동 구간을 분리.)

## 6. 예상 출력
- `analysis/net/T2-<time>/` ×5, `analysis/net/T1-<time>/` ×1 : events.jsonl, marks.txt, decoded.jsonl, report.md/json
- `analysis/reports/compare-T1-T2-<time>.md` (net_compare), `analysis/net/sessions.md`
- 민감값(계정/비밀번호/토큰/캐릭터명/IP)은 events/decoded 에만(로컬), 보고서는 마스킹.
