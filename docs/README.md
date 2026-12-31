# 문서 안내

## 처음 읽는 순서
1. [STATUS.md](STATUS.md) — 지금 상태와 할 일
2. [PRINCIPLES.md](PRINCIPLES.md) — 바뀌지 않는 규칙, 자료 세트(K / DP / T1 / T2 / T3), 근거 수준
3. 필요한 것만: 아래 표

| 알고 싶은 것 | 문서 |
|---|---|
| 기능 하나의 근거와 추측 | [java-server/WORK.md](java-server/WORK.md) — `4.N` 번호나 메시지 이름으로 grep |
| 서버 구조 · 빌드 · 테스트 | [java-server/README.md](java-server/README.md) |
| 실기 절차와 미확인 목록 | [live-test.md](live-test.md) · 한 줄 요약 [live-test-checklist.md](live-test-checklist.md) |
| 분석 보고서 찾기 | [../analysis/reports/README.md](../analysis/reports/README.md) |
| 맵 · 기능별 관찰 기록 | [../analysis/world/README.md](../analysis/world/README.md) |
| 분석 도구 쓰는 법 | [debug-tools.md](debug-tools.md) · 패키지 포맷 [chi-format.md](chi-format.md) |
| GitHub 백업 | [backup.md](backup.md) |
| 지난 기록 | [archive/](archive/README.md) |

## 문서는 세 종류다
| 종류 | 규칙 | 해당 문서 |
|---|---|---|
| **현재** | 항상 최신으로 덮어쓴다. 짧게 유지한다 | STATUS, live-test, PRINCIPLES, java-server/README, 이 문서, 루트 README · CLAUDE |
| **기록** | 덧붙이기만 한다. 지난 내용을 고치지 않는다 | java-server/WORK 4장, `analysis/` 의 보고서와 세션 |
| **보관** | 갱신하지 않는다 | `archive/` |

## 쓸 때 지킬 것
- **상태 숫자(테스트 수, 커밋, 완성도)와 할 일은 STATUS 에만** 쓴다. 다른 문서에는 링크를 건다.
- 기능을 만들었으면: WORK 4장에 `### 4.N 제목 (근거 종류, 날짜)` 절 추가 → STATUS 2 · 3장 갱신 → 화면으로 볼 것을 live-test 에 추가.
- 분석 보고서를 새로 쓰면 `analysis/reports/README.md` 색인에 한 줄 넣는다. 내용이 다른 문서로 대체되면 지우지 말고 맨 위에 배너를 단다.
- 새 이름을 `WORK.md` · `REVIEW.md` 로 짓지 않는다. `automation/board/` 의 같은 이름 파일은 무인 파이프라인이 매 턴 덮어쓰는 임시 파일이다.
- 이 저장소는 공개로 백업된다. 게임 데이터, 캡처, 다른 사람의 닉네임 · 대화, 서버 주소, 계정 정보를 쓰지 않는다. 로컬에만 둘 메모는 `local/` 에 쓴다.
