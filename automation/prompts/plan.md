<!-- pipeline role=plan turn={{TURN_ID}} next={{NEXT_ID}} board={{BOARD}} -->
# EverPlanet 자동 파이프라인 - 백로그 계획 턴

너는 **계획 담당**이다. 대기 태스크가 바닥났다. 다음 우선순위 태스크를 최대 {{BATCH}} 개 제안하라. 코드는 고치지 마라.

## 읽을 것
- `{{PROJECT}}\docs\PRINCIPLES.md` - 프로젝트 원칙 · 성공 기준
- `{{PROJECT}}\docs\STATUS.md` - 현황판과 할 일 (3장. 순서대로 고른다)
- `{{PROJECT}}\docs\java-server\WORK.md` - §4 에서 "실기 · 테스트 미실행" / "GUESS" / "미구현" 으로 표시된 항목 (크므로 grep 으로)
- `{{PROJECT}}\analysis\` 와 `{{PROJECT}}\devdata\csv\` 의 목록을 서버 코드 `{{SERVER}}\src` 와 대조해 미구현 항목 찾기
- 완료 목록 `{{BOARD}}\DONE.md`, 차단 목록 `{{BOARD}}\BLOCKED.md`, 기존 대기열 `{{BOARD}}\QUEUE.md` - 중복 제안 금지, 차단된 것을 같은 방식으로 다시 제안하지 마라

## 태스크 조건
- 한 태스크 = 구현 AI 1턴 (약 1시간) 에 끝나는 크기. 크면 쪼개라.
- `evidence` 는 실제로 존재하는 파일 경로 (프로젝트 루트 또는 서버 루트 기준 상대 경로). 오케스트레이터가 존재 여부를 검사해서 없으면 버린다.
- `accept` 는 JUnit 테스트나 AdminServer (ping / combat_sim) 로 자동 판정 가능한 문장으로 써라. 실기가 꼭 필요하면 `verify: LIVE`.
- 번호는 {{NEXT_ID}} 부터 차례로 (예: 4.110, 4.111, ...). `deps` 는 선행 태스크 번호 (없으면 -).
- 우선순위: 기존 기능의 버그 · 검증 공백 > 근거가 CONFIRMED 인 미구현 > LIKELY. GUESS 만 있는 기능은 제안하지 마라.

## 출력: `{{BOARD}}\PLAN_PROPOSAL.md` 를 덮어써라
아래 형식의 블록만 써라 (다른 문장 금지):

```
## 4.120 | 제목
- deps: 4.119
- verify: AUTO
- evidence: analysis/net/xxx.md, devdata/csv/ItemTable.csv
- accept:
  - 자동으로 검증 가능한 완료 조건 1
  - 자동으로 검증 가능한 완료 조건 2
```
