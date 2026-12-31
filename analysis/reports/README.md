# 분석 보고서 색인

파일 위치는 도구와 다른 문서가 참조하므로 옮기지 않는다. 새 보고서를 쓰면 여기 한 줄을 넣는다.

- **참조**: 지금도 근거로 쓴다 · **기록**: 그 시점의 조사 결과 · **지난 기록**: 전제가 바뀌었다 · **생성물**: 손으로 고치지 않는다 (도구를 다시 실행)
- 주소는 대부분 **T1 exe VA** 다. K 주소는 `korean-client-message-compare` · `korean-client-static-flow` 참고.
- 주제별 관찰(마이플래닛, 던전, 피해 공식 …)은 [../world/features/](../world/features/), 어그로는 [../world/aggro/](../world/aggro/README.md).

## 프로토콜 · 네트워크

| 문서 | 내용 | 종류 |
|---|---|---|
| [net-protocol](net-protocol.md) | 프레임, 해시, 암호, 핸드셰이크 | 참조 |
| [net-message-schema](net-message-schema.md) | 메시지 862종 필드와 StatArchive 비트표 (T1 정적) | 참조 · 09-28 기준 |
| [net-messages](net-messages.md) | 메시지 카탈로그 | 생성물 `proto_catalog.py` |
| [t2-live-protocol](t2-live-protocol.md) | T2 실서버 세션 분석 | 참조 |
| [T2-login-worldentry](T2-login-worldentry.md) | 로그인 → 월드 진입 순서 | 참조 |
| [t2-action-mapping](t2-action-mapping.md) | 행동 ↔ 패킷 대응 (T2) | 참조 |
| [t1-coverage](t1-coverage.md) | T1 기능별 패킷 확인 범위 | 기록 |
| [compare-T1-1-vs-T2-A](compare-T1-1-vs-T2-A.md) | T1 · T2 세션 비교 | 기록 |
| [pin2-gate](pin2-gate.md) | 2차 비밀번호 분기 | 참조 |
| [t1-2-portal-chat](t1-2-portal-chat.md) | 포털 이동과 채팅 | 참조 |
| [t1-3-chat-commands](t1-3-chat-commands.md) | `/` 명령어 전송 방식 | 참조 |

## 한국 클라 (K)

| 문서 | 내용 | 종류 |
|---|---|---|
| [korean-client-message-compare](korean-client-message-compare.md) | K ↔ T1 메시지 리더 비교 (859/862 동일) | 참조 |
| [korean-client-static-flow](korean-client-static-flow.md) | 로그인 → 게임 진입 흐름과 주소 | 참조 |
| [korean-client-launch](korean-client-launch.md) | 실행 조건 | 참조 |
| [k-nmco-callmap](k-nmco-callmap.md) | `nmcogame.dll` 호출 구조 (shim 근거) | 참조 |
| [k-client-full-inventory](k-client-full-inventory.md) | K 파일 전수 점검 | 참조 |
| [korean-client-analysis](korean-client-analysis.md) | K 를 근거로 쓸 수 있는지 조사 | 기록 |
| [sets-comparison](sets-comparison.md) | K · DP · T1 · T2 정의와 해시 | 참조 |
| [ct-analysis](ct-analysis.md) | Cheat Engine 표 분석 | 기록 |
| [t3-static-verification](t3-static-verification.md) | T3 패치노트 주장을 K 정적 분석으로 검증 | 참조 |
| [unknown-fields](unknown-fields.md) | 의미를 모르는 필드 전수 목록 | 생성물 `field_inventory.py` |

## 게임 데이터 (DTTB · 카탈로그)

| 문서 | 내용 | 종류 |
|---|---|---|
| [dttb-schema](dttb-schema.md) | 테이블 포맷과 역직렬화 | 참조 |
| [dttb-fields](dttb-fields.md) | 필드 프로파일 | 생성물 `dttb_profile.py` |
| [item-table-structure](item-table-structure.md) | ItemTable 필드 의미 | 참조 |
| [item-catalog](item-catalog.md) | 아이템 | 참조 |
| [npc-catalog](npc-catalog.md) | NPC | 참조 |
| [quest-catalog](quest-catalog.md) | 퀘스트 | 참조 |
| [monster-catalog](monster-catalog.md) | 몬스터 | 참조 |
| [skill-catalog](skill-catalog.md) | 스킬 | 참조 |
| [map-catalog](map-catalog.md) | 맵 | 참조 |
| [drop-table-analysis](drop-table-analysis.md) | 드랍 구조 | 참조 |
| [world-drop-catalog](world-drop-catalog.md) | 월드 드랍 | 참조 |
| [cross-catalog-validation](cross-catalog-validation.md) | 카탈로그 사이 교차 검증 | 기록 |
| [catalog-baseline](catalog-baseline.md) | 카탈로그 기준점 | 기록 |
| [catalog-provenance](catalog-provenance.md) | 카탈로그 출처와 K 관계 | 참조 |
| [catalog-regeneration-20260930](catalog-regeneration-20260930.md) | 재생성 기록 | 기록 |
| [chi-live-trace](chi-live-trace.md) | CHI 접근 동적 추적 | 기록 |

## 월드 · 전투 · 캐릭터

| 문서 | 내용 | 종류 |
|---|---|---|
| [collision-analysis](collision-analysis.md) | 구조물 충돌 원리 | 참조 |
| [collision-k-vs-t1](collision-k-vs-t1.md) | 플레이어 건물 충돌: K 와 T1 차이 | 참조 |
| [appear-generation](appear-generation.md) | 맵 진입 상태 생성 | 참조 |
| [monster-move-analysis](monster-move-analysis.md) | 몬스터 이동 | 기록 |
| [monster-spawn-ai-check](monster-spawn-ai-check.md) | 개체 수 · 어그로 검증 | 기록 |
| [durability-repair](durability-repair.md) | 내구도와 수리 | 참조 |
| [equipment-move](equipment-move.md) | 장비 착용 · 해제 | 참조 |
| [server-character-state](server-character-state.md) | 캐릭터 상태 직렬화 | 참조 |
| [t1-npc-dialog](t1-npc-dialog.md) | NPC 대화 | 참조 |
| [t1-quest-shop](t1-quest-shop.md) | 퀘스트 수락 · 보고, 상점 | 참조 |
| [t1-4-shop-npc](t1-4-shop-npc.md) | 되사기 · 판매 · NPC 서비스 | 참조 |

## 커뮤니티 자료

| 문서 | 내용 | 종류 |
|---|---|---|
| [community-evidence](community-evidence.md) | 제보 등록과 검증 | 기록 |
| [community-reference-day3-4](community-reference-day3-4.md) | 커뮤니티 구현 기록 대조 | 기록 |
| [t1-launcher-patch-timeline](t1-launcher-patch-timeline.md) | T1 런처 패치 시점 | 기록 |

## 지난 계획 · Python 서버 시절

| 문서 | 내용 | 종류 |
|---|---|---|
| [t1-server-state-machine](t1-server-state-machine.md) | 서버 상태 머신 설계 | 지난 기록 |
| [world-server-plan](world-server-plan.md) | 월드 서버 계획 | 지난 기록 |
| [t1-localhost-gap-analysis](t1-localhost-gap-analysis.md) | 누락 기능 원인 | 지난 기록 |
| [localhost-catalog-integration](localhost-catalog-integration.md) | 카탈로그 연결 조사 | 지난 기록 |
| [localhost-catalog-readiness](localhost-catalog-readiness.md) | 카탈로그 준비 상태 | 지난 기록 |
| [localhost-a0-catalog-validation](localhost-a0-catalog-validation.md) | 카탈로그 읽기 검증 | 지난 기록 |
| [localhost-play-test-20260930](localhost-play-test-20260930.md) | 플레이 시험 | 지난 기록 |
| [capture-plan-T1T2](capture-plan-T1T2.md) | 캡처 계획 | 지난 기록 |
| [capture-plan-T1-4](capture-plan-T1-4.md) | 캡처 계획 | 지난 기록 |
