# EverPlanet QA Oracles (`tools/qa_oracles/`)

한국 원본 클라이언트 데이터(`extracted/official/GameDb/@kr/`, `analysis/dttb-json/`, `devdata/csv/`, `analysis/net/proto-catalog.json`)와 Java 21 서버(`F:\dev\EverPlanet_Server`) 소스 코드를 **비파괴·결정론적(Deterministic)으로 교차 검증**하는 5대 정밀 오라클 도구 모음입니다.

> **AI 에이전트(Claude Code / Antigravity / Gemini) 활용 안내**
> - 모든 스크립트는 원본 클라이언트와 `EverPlanet_Server`에 대해 **100% 읽기 전용(Read-Only)** 으로 동작합니다.
> - 구현(Implement) 턴이나 QA 턴에서 수동으로 수백 개 CSV/XML을 grep 하는 대신, 아래 단일 명령으로 10초 이내에 정합성을 검증하세요.

---

## 1. 빠른 실행 명령어 (Quick Commands)

```powershell
# 1) 5대 오라클 전체 병렬 실행 + ORACLE_REPORT.md 및 results/combined_report.json 갱신
python F:\dev\EverPlanet\tools\qa_oracles\run_all_oracles.py

# 2) 특정 오라클만 빠르게 실행 (ORACLE_REPORT.md 덮어쓰기 생략 — QA/구현 턴 부분 검증용)
python F:\dev\EverPlanet\tools\qa_oracles\run_all_oracles.py --only kr_data_parity --no-write-md
python F:\dev\EverPlanet\tools\qa_oracles\run_all_oracles.py --only boss_lua,skill_buff_coverage --no-write-md

# 3) 특정 클래스/키워드 관련 항목만 필터링
python F:\dev\EverPlanet\tools\qa_oracles\run_all_oracles.py --filter MonsterBrains --no-write-md

# 4) 개별 오라클 단독 실행
python F:\dev\EverPlanet\tools\qa_oracles\oracle_kr_data_parity.py
python F:\dev\EverPlanet\tools\qa_oracles\oracle_boss_lua.py
python F:\dev\EverPlanet\tools\qa_oracles\oracle_quest_npc_chains.py
python F:\dev\EverPlanet\tools\qa_oracles\oracle_skill_buff_coverage.py
python F:\dev\EverPlanet\tools\qa_oracles\oracle_packet_opcodes.py
```

---

## 2. 디렉터리 및 파일 구조

```text
F:\dev\EverPlanet\tools\qa_oracles\
├── README.md                       # 본 안내서 (인간 및 Claude Code / Antigravity 공용)
├── ORACLE_REPORT.md                # 5대 오라클 전수 실행 결과 마크다운 리포트 (최우선 해결 색인 포함)
├── RunOracles.bat                  # Windows 원클릭 실행 배치 파일
├── run_all_oracles.py              # 5대 오라클 병렬 실행기 + 리포트/큐 초안 생성기
├── oracle_kr_data_parity.py        # [Oracle 1] 한국(@kr) 원본 DB ↔ 서버 데이터 로더/T1 잔재 정합성 검증
├── oracle_boss_lua.py              # [Oracle 2] 38+종 보스 Lua 스크립트 ↔ MonsterBrains API/전역 오염 검증
├── oracle_quest_npc_chains.py      # [Oracle 3] 전체 퀘스트·전직·NPC 스크립트·리액터·스폰 체인 무결성 검증
├── oracle_skill_buff_coverage.py   # [Oracle 4] 전 직업 스킬(398+종)·버프·소환수 ↔ 서버 핸들러 정합성 검증
├── oracle_packet_opcodes.py        # [Oracle 5] 패킷 ClassHash·커버리지·가짜 거절(모달 락)·비동기 변이 검증
└── results/
    ├── combined_report.json        # 5대 오라클 통합 기계 판독용 JSON
    ├── kr_data_parity.json
    ├── boss_lua.json
    ├── quest_npc_chains.json
    ├── skill_buff_coverage.json
    └── packet_opcodes.json
```

---

## 3. 표준 JSON 출력 스키마 (`results/*.json`)

모든 개별 오라클 JSON은 동일한 스키마를 따르므로 스크립트나 AI가 일관되게 파싱할 수 있습니다:

```json
{
  "oracle_id": "boss_lua",
  "title": "보스·특수 몬스터 Lua AI 스크립트 ↔ MonsterBrains 정합성 오라클",
  "generated_at": "2026-11-08T15:45:00+09:00",
  "stats": {
    "checked_entities": 38,
    "critical_count": 1,
    "high_count": 3,
    "medium_count": 2,
    "low_count": 0
  },
  "summary": "핵심 검증 요약",
  "findings": [
    {
      "id": "LUA-001",
      "severity": "CRITICAL | HIGH | MEDIUM | LOW",
      "category": "카테고리 식별자",
      "title": "간결한 문제 요약",
      "server_location": "src/main/java/dev/everplanet/server/...:줄번호",
      "data_source": "원본 데이터 파일 경로 (@kr XML / DTTB JSON / CSV)",
      "evidence": "실제 ID·수치·오프셋 근거 (CONFIRMED)",
      "suggested_fix": "구체적인 서버 코드 수정 방법"
    }
  ]
}
```

---

## 4. 무인 자동화 파이프라인(`automation/`) 연동 가이드

1. **사전 조사(`BRIEF`) / 백로그 계획(`PLAN`) 턴**:
   - `ORACLE_REPORT.md`의 **2절(최우선 해결 대상 색인)** 과 **4절(`QUEUE.md` 등록용 태스크 초안)** 에서 `CRITICAL` / `HIGH` 항목을 우선 태스크로 채택합니다.
2. **구현(`IMPLEMENT`) 턴 (Claude Code)**:
   - 관련 도메인 코드를 수정한 뒤 `.\gradlew.bat test`와 함께 해당 도메인 오라클(`--only <id> --no-write-md`)을 실행하여 지적 사항(`id`)이 실제로 사라졌는지 자가 검증합니다.
3. **검수(`QA`) 턴 (Antigravity / Gemini)**:
   - `python F:\dev\EverPlanet\tools\qa_oracles\run_all_oracles.py --no-write-md`를 실행하여 새 회귀(Regression)가 발생하지 않았는지, 태스크 대상 결함이 해소되었는지 확인합니다.
