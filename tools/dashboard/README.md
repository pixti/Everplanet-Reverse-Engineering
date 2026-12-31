# EverPlanet 자율 파이프라인 로컬 관제 대시보드 (`tools/dashboard`)

`automation\eternal_watchdog.ps1` 무인 구현(Claude) ↔ QA(Antigravity / Gemini) 파이프라인의 실시간 상태를 관찰하고, `ep-ctl.ps1` 과 100% 동일한 제어 파일 메커니즘으로 안전하게 조작하기 위한 **무의존성(Python 3 표준 라이브러리 전용) 로컬 웹 대시보드**입니다.

---

## 1. 빠른 실행 방법

### 더블 클릭 실행 (권장)
- `F:\dev\EverPlanet\tools\dashboard\RunDashboard.bat` 실행  
  → `http://127.0.0.1:3380` 바인딩 후 기본 웹 브라우저를 자동으로 엽니다.

### 명령줄(CLI) 실행
```powershell
# 기본 실행 (127.0.0.1:3380)
python F:\dev\EverPlanet\tools\dashboard\server.py --port 3380

# 경로 직접 지정 (선택)
python F:\dev\EverPlanet\tools\dashboard\server.py `
  --port 3380 `
  --automation-root F:\dev\EverPlanet\automation `
  --server-root F:\dev\EverPlanet_Server `
  --oracles-dir F:\dev\EverPlanet\tools\qa_oracles\results

# 자동 자체 검증 (임시 %TEMP% 모의 환경 + 실제 automation 읽기 전용 검증 후 즉시 종료)
python F:\dev\EverPlanet\tools\dashboard\server.py --self-test
```

---

## 2. 아키텍처 및 안전 설계 원칙 (Claude Code & 운영자 참고)

1. **로컬 루프백 전용 바인딩 (`127.0.0.1`)**
   - `ThreadingHTTPServer(("127.0.0.1", port))` 로만 바인딩되어 외부 네트워크에서 접근할 수 없습니다.
   - `index.html` 은 외부 CDN 스크립트·웹폰트 의존성이 전혀 없어, 인터넷이 끊긴 오프라인 상황에서도 즉시 렌더링됩니다.

2. **무경합 읽기 전용 텔레메트리 (Zero-Lock Read)**
   - 모든 `GET` 요청은 디스크에 디렉토리나 파일을 일절 생성·수정하지 않습니다 (`state\state.json` 이 아직 없는 첫 가동 전 상태에서도 `"대기 중 (아직 첫 가동 전)"` 배지와 함께 `QUEUE.md` 대기열 및 서버 Git 커밋을 즉시 표시).
   - `state.json` 원자적 교체(`File.Replace`) 순간의 일시적 잠금을 대비해 짧은 재시도 및 `state.json.bak` 자동 폴백(`Load-State` 동일 규격)을 수행합니다.
   - `F:\dev\EverPlanet_Server` 조회 시 `git --no-optional-locks -c safe.directory=F:/dev/EverPlanet_Server` 만 사용하여 `.git\index.lock` 경합을 원천 차단합니다.
   - 대용량 `logs\watchdog-*.log` 및 `state\events.jsonl` 은 파일 끝부분(Tail Seek)만 읽어 장기 무인 가동 후에도 수 밀리초 내에 응답합니다.

3. **CSRF / Origin 방어가 적용된 제어 파일 조작**
   - `POST /api/control` 은 브라우저 교차 출처 요청을 막기 위해 커스텀 헤더(`X-EP-Dashboard: 1`), `Sec-Fetch-Site`, `Origin`/`Referer` 포트 일치 여부를 모두 검증합니다.
   - 검증 통과 시 `automation\ep-ctl.ps1` 과 **완전히 동일한 제어 파일**을 `automation\control\` 에 기록합니다:
     - `pause` → `control\PAUSE` 생성 (현재 턴 종료 후 안전 정지)
     - `stop` → `control\PAUSE` + `control\STOP` 생성 (실행 중 에이전트 5초 내 종료 후 일시정지)
     - `resume` → `control\RESUME` 생성 (일시정지 및 `HALTED` 해제)
     - `skip` → `control\SKIP` 생성 (현재 태스크를 `blocked/<id>` 브랜치로 보관 후 다음 태스크 진행)

---

## 3. HTTP JSON API 명세

| 메서드 | 엔드포인트 | 설명 |
|---|---|---|
| `GET` | `/` | 다크 모드 관제 웹 UI (`index.html`) |
| `GET` | `/api/overview` | 워치독 생존 여부(`watchdog.pid`), 제어 플래그, `state.json` 전체 상태, 공급자(`claude`, `agy`, `gemini-cli`, `gemini-aistudio`) 상태·쿨다운 남은 초, `QUEUE.md` 파싱 결과 및 다음 1순위 예측, 최근 `events.jsonl`, 서버 Git 커밋·태그(`task/*`, `blocked/*`), `qa_oracles/results/*.json` 요약 |
| `GET` | `/api/board/<name>` | 보드 문서 조회 (`QUEUE.md`, `WORK.md`, `REVIEW.md`, `DONE.md`, `BLOCKED.md`, `LIVE_TEST.md`, `PLAN_PROPOSAL.md`). `LIVE_TEST.md` 는 체크리스트 완료율 메타데이터 포함 |
| `GET` | `/api/archive` | `archive\<task>\attempt-<N>` 및 `board\briefs\<task>.md` 보관 목록과 판정 요약 |
| `GET` | `/api/archive/<task>/<attempt>` | 지정 시도의 `attempt.diff`, `gate.txt`, 최신 `work-*.md`, 최신 `review-*.md`, 사전 브리프(`brief`), `final.patch` 반환 |
| `GET` | `/api/logs?lines=120` | 최신(또는 `file=watchdog-YYYYMMDD.log`) 워치독 로그 마지막 N줄 조회 (1~2000줄) |
| `GET` | `/api/oracles` / `/api/oracles/<file>` | `tools/qa_oracles/results/*.json` 요약 목록 및 개별 JSON 전체 데이터 조회 |
| `POST` | `/api/control` | JSON 본문 `{"action": "pause" \| "resume" \| "stop" \| "skip"}` (`X-EP-Dashboard: 1` 및 동일 출처 필수) |

---

## 4. 디렉토리 구성

```text
F:\dev\EverPlanet\tools\dashboard\
├── server.py         # 무의존성 Python 3 HTTP/JSON 백엔드 + --self-test 검증 스위트
├── index.html        # 다크 테마 단일 페이지 관제 UI (Diff 구문 강조 · 실시간 타이머 · 마크다운 뷰어)
├── RunDashboard.bat  # 원클릭 실행 스크립트 (포트 3380 + 브라우저 자동 실행)
└── README.md         # 아키텍처 및 사용 설명서
```
