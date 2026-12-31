# automation — 무인 구현(Claude) ↔ QA(Antigravity/Gemini) 파이프라인

## 구성
| 파일 | 역할 |
|---|---|
| `eternal_watchdog.ps1` | 오케스트레이터 (상태머신). 에이전트를 1회성(`-p`)으로 번갈아 부르고, git·판정·재시도를 전담 |
| `config.psd1` | 경로 · 타임아웃 · 에이전트 명령줄 · QA 공급자 체인 |
| `ep-ctl.ps1` | `status` / `pause` / `resume` / `stop` / `skip` / `log` / `events` |
| `install-task.ps1` | 작업 스케줄러 등록 (로그온 시 시작 + 5분마다 생존 확인) |
| `prompts\*.md` | 역할별 지시문 템플릿 (implement / qa / plan / brief) |
| `board\QUEUE.md` | 태스크 대기열 (사람·계획 담당이 추가) |
| `board\WORK.md` · `REVIEW.md` | 이번 시도의 구현 보고서 / QA 판정 (매 턴 덮어씀, 작게 유지) |
| `board\DONE.md` · `BLOCKED.md` · `LIVE_TEST.md` | 완료 원장 / 차단 기록 / 실기 확인 대기 목록 |
| `state\state.json` | **유일한 제어 상태** (원자적 저장 + `.bak`). 사람은 직접 고치지 말 것 |
| `archive\<태스크>\attempt-N\` | 턴별 전체 출력 · diff · 게이트 로그 · 판정 사본 |
| `tests\selftest.ps1` | 가짜 에이전트로 상태머신 전체를 시험 (약 2분). watchdog 를 고친 뒤 반드시 실행 |

## 흐름
```
SELECT ─> PREP ─> BRIEF(선택) ─> IMPLEMENT ─> GATE ─> QA ─> MERGE ─> SELECT
                                    ^           │       │
                                    └─ FAILED <─┴───────┘ FAIL          FAIL x3 / CANNOT / QA BLOCKED ─> BLOCK ─> SELECT
대기열이 비면 PLAN ─> SELECT        사람이 필요하면 HALTED (ep-ctl resume 으로 해제)
```
- **git 은 watchdog 만 만진다.** 태스크마다 `wip/<id>` 브랜치 → PASS 시 master 로 squash 병합 + `task/<id>` 태그.
  master 에는 QA 통과 코드만 들어가므로 3회 FAIL 시 되돌릴 것이 없다. 실패한 작업은 `blocked/<id>` 브랜치와 `archive\<id>\final.patch` 로 보관.
- **GATE (결정적 검사, LLM 아님)**: 빌드 + 전체 JUnit, 테스트 수 감소·skipped 증가, 기존 테스트 파일 삭제, golden 수정, `@Disabled` 등 추가 → 즉시 FAIL (QA 할당량 절약).
- **QA 판정**은 `board\REVIEW.md` 첫 줄 `STATUS: PASS|FAIL|BLOCKED task=<id> turn=<이번 턴 ID>` 만 인정 (이전 판정 재사용·위조 방지). QA 가 저장소를 바꾸면 턴 후 원복.
- **할당량·네트워크·타임아웃은 FAIL 로 세지 않음.** 공급자별 쿨다운(리셋 시각 파싱, 실패 시 30→60→…→180분) 후 같은 단계를 재시도.
  QA 쪽은 `QaChain` 순서대로 할당량이 남은 첫 공급자를 사용. Claude 쿨다운 중에는 QA 쪽 할당량으로 다음 태스크 브리프를 미리 작성.
- **차단기(HALT)**: 연속 BLOCKED 3회 · 연속 알 수 없는 오류 6회 · 계획 2회 연속 무효 · Claude 인증 오류 · 병합 충돌 · 사람이 남긴 dirty 작업트리.

## 처음 켜기 전에
1. `gemini` 를 한 번 대화형으로 실행해 "Login with Google" 인증 (현재 미인증 상태)
2. `claude` / `agy` 헤드리스 스모크 테스트 (아래), 필요하면 `claude setup-token` 으로 장기 토큰 발급
3. 서버에서 `gradlew.bat test` 가 master 에서 통과하는지 확인 (실패 상태면 모든 태스크가 게이트에서 막힘)
4. `board\QUEUE.md` 의 초안 태스크 검토
5. `.\tests\selftest.ps1` → `SELFTEST PASS` 확인
6. 첫 태스크는 전면 실행으로 지켜보기: `powershell -ExecutionPolicy Bypass -File .\eternal_watchdog.ps1`
7. 문제없으면 `.\install-task.ps1` (자동 로그인 · 덮개 닫아도 동작 · 절전 해제 · 충전 한도 설정 권장)

```powershell
# 스모크 테스트 (각각 OK 한 줄 + exit 0 이 나와야 함)
cd F:\dev\EverPlanet_Server
claude -p "Reply with exactly OK" --output-format stream-json --verbose --dangerously-skip-permissions --no-session-persistence
cd F:\dev\EverPlanet
agy -p "Reply with exactly OK" --output-format json --dangerously-skip-permissions
gemini -p "Reply with exactly OK" -o json --approval-mode yolo --skip-trust
```

## 사람이 개입할 때
- 잠깐 멈춤: `.\ep-ctl.ps1 pause` (현재 턴이 끝나면 정지) → 손보기 → `.\ep-ctl.ps1 resume`
- 당장 멈춤: `.\ep-ctl.ps1 stop` (에이전트 즉시 종료, 미완성 변경은 남겨 두었다가 재개 시 이어서 함)
- 태스크 버리기: `.\ep-ctl.ps1 skip`
- 서버 저장소를 직접 고치려면 pause 후 master 에 **커밋까지** 하고 resume (커밋 안 된 변경이 있으면 watchdog 는 지우지 않고 HALT 함)
- 전원·인터넷이 끊겨도 별도 조치 불필요: 재부팅 후 로그온 → 스케줄러가 시작 → 마지막 단계부터 재개
