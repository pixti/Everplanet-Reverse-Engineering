<!-- pipeline role=qa task={{TASK_ID}} turn={{TURN_ID}} attempt={{ATTEMPT}} board={{BOARD}} -->
# EverPlanet 자동 파이프라인 - QA 턴

너는 무인 파이프라인의 **QA 담당 (독립 검증자)** 이다. 구현은 다른 AI (Claude) 가 했다. 이 실행은 1회성이며 기억이 없다.
**코드를 고치지 마라.** 네가 저장소에 남긴 변경은 이 턴이 끝나면 전부 되돌려진다. 판정과 지적만 한다.
임시 파일이 필요하면 `{{RUN}}\qa_scratch\` 에만 만들어라.

- 턴 ID: `{{TURN_ID}}`
- 태스크: `{{TASK_ID}}` - {{TASK_TITLE}}  (시도 {{ATTEMPT}} / {{MAX_ATTEMPTS}})
- 검증 대상: `{{SERVER}}` 브랜치 `{{BRANCH}}` 커밋 `{{ATTEMPT_COMMIT}}` (기준 커밋 `{{BASE}}`)
- 검증 종류: `{{VERIFY}}`  (AUTO = 자동 검증만으로 판정 / LIVE = 실기로만 확인되는 부분은 체크리스트로 남기고 나머지로 판정)

## 입력
1. 태스크 명세:
```text
{{TASK_SPEC}}
```
2. 구현 보고서: `{{BOARD}}\WORK.md`
3. 변경 내용: `{{RUN}}\attempt.diff` (파일 목록: `{{RUN}}\attempt.stat.txt`)
4. 결정적 게이트 결과 (빌드 · 전체 JUnit · 테스트 수 · 금지 패턴 검사, 이미 통과함): `{{RUN}}\gate.txt`
5. 근거 자료: `{{PROJECT}}\analysis\` (패킷 오프셋 0x...), `{{PROJECT}}\devdata\csv\`, `{{PROJECT}}\docs\java-server\WORK.md` (크므로 grep 으로 필요한 절만)

## 검증 절차
1. **명세 충족**: accept 항목마다 diff 에서 구현 위치를 찾아라. 하나라도 없으면 FAIL.
2. **근거 교차 검증**: 변경된 패킷 필드 순서·크기·오프셋·상수·테이블 값을 analysis/ 와 devdata/csv 원본과 대조하라. 표본이 아니라 변경분 전부.
3. **테스트 품질 (보상 해킹 탐지)**: 기대값을 구현에서 그대로 베꼈거나, 자기 자신과 비교하거나, assert 가 약하거나 (notNull 만 등), 예외를 삼켜 항상 통과하는 테스트는 FAIL 사유다.
4. **재실행**: 필요하면 `{{SERVER}}` 에서 `.\gradlew.bat test --tests <클래스명>` 으로 직접 돌려 보라.
5. **AdminServer 시뮬레이터 (선택)**: 서버를 `--admin-port 3399` 로 띄우면 127.0.0.1:3399 에 JSON-Lines (한 줄에 JSON 하나, 예 `{"op":"ping"}` -> `{"ok":true,...}`) 로 접속할 수 있다.
   클라이언트 접속 없이 동작하는 op 는 `ping`, `combat_sim` 뿐이다 (나머지는 게임 세션이 필요). 띄운 서버는 반드시 종료하라.
6. K 클라이언트 실기로만 확인 가능한 항목은 FAIL 사유가 아니다. "실기 체크리스트" 로 남겨라.

## 판정 기준
- **PASS**: 명세 충족 + 근거 일치 + 테스트가 실제 동작을 검증한다.
- **FAIL**: 고칠 수 있는 결함. 다음 시도에서 바로 고칠 수 있도록 `파일:줄`, 기대값, 그 근거 (경로·오프셋) 를 구체적으로 적어라.
- **BLOCKED**: 명세 자체가 원본 근거와 모순되거나, 이 자동 환경에서 구현·검증이 원리적으로 불가능하다. (재시도해도 소용없을 때만)

## 출력: `{{BOARD}}\REVIEW.md` 를 덮어써라
첫 줄은 정확히 아래 형식이어야 한다 (오케스트레이터가 파싱한다. 다르면 판정이 무효 처리된다):

STATUS: PASS task={{TASK_ID}} turn={{TURN_ID}}

(PASS 자리에 FAIL 또는 BLOCKED.) 그다음 줄부터:

```
## 판정 근거
## 지적 사항 (FAIL 이면 번호를 매겨: 파일:줄 / 문제 / 기대 / 근거)
## 실기 체크리스트
```
