# localhost 실제 플레이 시험 기록 (2026-09-30, T1 reference 클라이언트)

> **[지난 기록]** Python 서버 시절의 계획 · 조사 문서다. "localhost" 는 옛 Python 서버를 뜻한다. 지금 상태는 [docs/STATUS.md](../../docs/STATUS.md).

구분: **reference / regression 시험** — 클라이언트 = `EverPlanet_Free_Server\GameClient.exe` (T1 Thai, build 1828). 최종 대상 아님.
서버 로그: `tools/local_server/logs/ep-play-1.log`. 결과 판정은 사용자 보고 + 서버 로그.

## 1. 사용자 보고
| 기능 | 결과 |
|---|---|
| 맵 이동 (257–263 포털) | 정상 |
| 몬스터 사망 / 재생성 | 정상 |
| 채널 정보 표시 | 정상 |
| 탈것 획득 아이템 생성 | 정상 |
| 상점 구매 / 판매 / 재구매 | 작동 안 함 |
| 수리 | 작동 안 함 |
| 탈것 획득 후 탈것 스킬 등록 | 작동 안 함 |
| 투사체 스킬 | 작동 안 함 |
| 몬스터 이동 / 공격 / 행동 모션 | 작동 안 함 |
| 처치 시 아이템 드랍 / EXP | 없음 |
| 장비 내구도 감소 | 없음 |

## 2. 서버 로그로 본 1차 원인 (추측 없이 로그에 나온 것만)
| 기능 | 로그 | 1차 원인 |
|---|---|---|
| 상점 판매 | `PqShopSell e9 03 00 00 01 00 00 00: request bytes not observed on the T1 server - not answered` | 요청 (slot 1001, 수량 1) 이 캡처된 요청 (T1-1 slot 406 ×5, T1-4 slot 1001 ×5) 과 다름. 서버는 캡처와 **같은 요청만** 응답 → 일반 판매에는 인벤토리·돈 상태 모델이 필요 (UNKNOWN) |
| 구매 / 재구매 / 수리 | 같은 이유 (캡처 요청과 다른 바이트) — 상세는 다음 단계에서 요청별 확인 | 동일 |
| 탈것 스킬 | `PuCharUseSkill_Buff ...: request bytes not observed` (스킬 2119009 계열 등) / 탈것 카드 사용 (`PuInvenUseFuncItem`) 은 캡처 응답 재생됨 | 스킬 등록 흐름 (퀵슬롯·스킬 목록 갱신) 은 아직 분석 전 |
| 투사체 | `PuCharUseSkill_AreaEvent` 처리기 없음 (의도적으로 미구현: 명중 판정·값 UNKNOWN) | 미구현 |
| 몬스터 AI | 서버가 `PdIntelIdlePathMove` / `PcIntelMoveApproach` / 몬스터 공격 packet 을 보내지 않음 (미구현) | 미구현 (서버 AI) |
| 드랍 / EXP | 생성하지 않음 (UNKNOWN: 드랍 선택·EXP 공식) | 의도적 미구현 |
| 내구도 | 캡처의 내구도 감소 packet 미분석 | 미분석 |

## 3. 이번 확장에서 확인된 정상 동작 (reference)
맵 257–263 + 포털 9 개, NPC 대화 17, 캡처 쌍 83 (퀘스트·서비스·채널 등), 전투 HP / 사망 / 제거 / 재생성, 탈것 카드 사용 응답, 감정 표현.
