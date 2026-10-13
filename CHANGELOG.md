# Changelog

## [Unreleased]

### Added (2026-10-14) — T3 기능
- 화살 소환 (`PuCharUseSkill_CreateItem`), 퀘스트 포기 (`PqQuestCancel`), 던전 초기화 (`PqResetIndun`): T3 응답 형식
- 채팅 채널 1·2·3·5 에코, 자기 이름 귓속말 (추측)
- 인벤 정렬 T3 쌍 목록 응답, 나누기 스택 상한 검사
- 필드 보스: MonsterTable b5 로 등급 4 (미니보스) / 5 (보스) 고정, Boss 배율
- 수리·속성 캡슐 실패 응답, 여행 거점 부활의 기절 후유증, 순간이동 스킬 버프 (T3)
- 테스트: `T3FormsTest`, `RulesGoldenTest`, `BuildersGoldenTest`, `CapturedRequestsSoakTest`

### Added (2026-10-13 ~ 14) — Python 기준 구현 전체 이식
- 데이터 계층, 캐릭터·세이브·계정 (생성/삭제/복구), 월드 (맵 400+ Appear 생성, 포탈, 도착 위치)
- 게임 세션: 몬스터 AI, 전투 (Dd·범위 스킬), 사망·부활, 버프·탈것·포션·음식, 지역 디버프, 아이템·상점·수리,
  퀘스트, NPC 대화, 리액터, 부서지는 구조물, 인스턴스 던전, 마이플래닛, 열기구·우주선, 여행 거점
- 연결당 단일 스케줄러 (요청·타이머 직렬 실행), 자동 저장, 첫 실행 세이브 가져오기
- 사용법에 게임 옵션 목록 출력, 모르는 옵션은 바로 오류

### Changed
- 핸들러의 모든 RuntimeException 을 잡아 연결 유지
- 테스트 JVM 힙 3 GB

### Removed
- `flow/EntryFlow` (캡처 캐릭터 고정 흐름) → 세이브 기반 핸들러로 대체

### Added (2026-10-13) — 기반
- 단일 포트 TCP 서버, 평문 프레이밍, 메시지 직렬화, `run-server.bat`
- 접속 흐름 (로그인 → 월드 → 캐릭터 → 게임 서버 → 맵 진입 → 복귀)
- 테스트: Python golden 비교, T1-1 실클라 캡처 재생, 잘못된 입력 처리
