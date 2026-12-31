# 태스크 대기열 (QUEUE)

오케스트레이터는 아래 `## <번호> | <제목>` 블록을 번호 순으로 하나씩 처리한다. 처리 상태는 state\state.json 에 기록되며
이 파일은 수정되지 않는다 (백로그 자동 생성 시 파일 끝에 블록이 덧붙기만 함). 사람은 언제든 블록을 추가·수정해도 된다
(진행 중인 태스크의 명세는 시작 시점에 복사되므로 바꿔도 현재 시도에는 반영되지 않음).

형식:
<!--
## 4.120 | 제목
- deps: 4.119                  (선행 태스크, 없으면 -)
- verify: AUTO                 (AUTO = 자동 검증으로 완료 / LIVE = 병합 후 board\LIVE_TEST.md 에 실기 확인 항목으로 남음)
- evidence: analysis/net/x.md, devdata/csv/ItemTable.csv
- accept:
  - 자동으로 판정 가능한 완료 조건
-->

아래는 docs/archive/REVIEW-2026-11-07.md 의 [지시서 5] 를 쪼갠 초안이다 - 실행 전에 검토할 것.
4.110 은 4.103~4.108 만 끝나 (WORK.md 4.110) 남은 4.102 를 4.117 로 옮겼다. 4.113~4.116 은 WORK.md 에서 이미 쓴 번호다.

## 4.111 | 몬스터 추격·귀환 목적지에 이동 격자(MoveGrids) 검사 적용
- deps: -
- verify: LIVE
- evidence: src/main/java/dev/everplanet/server/world/MoveGrids.java, src/main/java/dev/everplanet/server/game/MonsterAi.java, analysis/world/grids
- accept:
  - MonsterAi 의 추격(aggro)과 귀환(leash) 목적지 선정이 배회와 같은 방식으로 MoveGrids 의 이동 가능 셀만 고른다
  - 격자 덤프가 있는 맵에서 물/허공(255)·벽(1) 셀이 목적지로 선택되지 않음을 검증하는 JUnit 테스트가 있다
  - 격자 덤프가 없는 맵에서는 기존 동작을 유지한다 (테스트로 확인)

## 4.112 | 서버 측 장비·버프 합산 스탯 계산기
- deps: 4.111
- verify: AUTO
- evidence: src/main/java/dev/everplanet/server/game/SkillHandlers.java, src/main/java/dev/everplanet/server/game/Vitals.java, src/main/java/dev/everplanet/server/item/Equipment.java, devdata/csv
- accept:
  - 장착 무기·방어구, 강화 수치, 마석, 주문서 인챈트, 칭호, 버프의 공격력·주스탯을 합산하는 계산기 클래스가 있고, 각 요소별 JUnit 테스트의 기대값은 devdata/csv 의 실제 아이템 값에서 계산된다
  - 범위 스킬 · 주기 피해 · 미니언 · 가디언 · 반사 · 치유 계산이 baseAttr 대신 이 계산기를 사용한다

## 4.117 | 4.102 장비 주문서 5종의 JUnit 보강 (패킷 바이트 레이아웃 · 경계 조건)
- deps: -
- verify: LIVE
- evidence: docs/java-server/WORK.md, src/main/java/dev/everplanet/server/game/ScrollHandlers.java, src/main/java/dev/everplanet/server/game/CraftHandlers.java
- accept:
  - PqEnchantItem · PqEnhanceScroll · PqIncreaseSafety · PqGemSocketExtend · PqItemUnidentify 의 응답을 WORK.md 4.102 에 적힌 K 리더의 필드 순서·크기로 검증하는 JUnit 5 테스트가 있다
  - 잘못된 칸 · 다른 종류의 아이템 · 등급 상한 · 확률 실패에서 거절 또는 실패 응답이 나가고 주문서 소모가 4.102 와 같은지 테스트한다
  - 강화 실패 때 보호 횟수가 1 줄고 단계가 유지되는지 테스트한다
