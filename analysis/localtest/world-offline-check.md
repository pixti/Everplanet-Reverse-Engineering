# World Server 실행 전 오프라인 확인 결과 (2026-09-29) — 게임/서버 실행 없음

계획: `analysis/reports/world-server-plan.md` §14 "실행 전 공통 오프라인 검증" 1~4.
입력: T2 캡처 `analysis/net/T2-20260928-205605/events.jsonl` (읽기만 — 실행 후 sha256 동일 확인).
도구 (tools/local_server/): `extract_fixtures.py`, `offline_check.py`, `world_replay_test.py`. 산출: `fixtures/T2-world.json` (로컬 전용, 캐릭터명 포함),
`analysis/localtest/offline-check.json`, `logs/world-replay-*.log`.
신규 추출 (원본 무수정, 읽기만): `extracted/T1/GameDb/@th`, `extracted/T2/GameDb/@th` (각 세트 `pk_24460834.chi`, errors 0).
참고: 기존 `extracted/official`·`analysis/dttb-json`·`dttb-ids` 는 **K(한국 공식) 데이터**였음 — T1/T2 대조에는 이번 신규 추출본 사용.

## 1. fixtures 추출
- 월드 연결 = 두 번째 connect t=85595 (포트 13431), 캡처 끝까지 closesocket 없음.
- 817 패킷 (S2C 750, C2S 67), 잘린 패킷 0. 원본 평문 hex 그대로 저장.

## 2. T1 원본 reader(Unicorn) decode — 결과 A
- **811/817 정상** (클래스 = 해시, 끝까지 정확 소비). 52 클래스 중 51 클래스 전부 OK.
- 실패 6 = `PrChangeQuickSlot` 11개 중 6개 (에뮬레이터 `UC_ERR_READ_UNMAPPED`). 09-28 decode 와 동일한 기존 실패.
  - 와이어 형식 `[u8][u32 slot][u8 type][u32 id]` (10 B). type 1(스킬) 5개는 OK, type 2(아이템) 5개·type 7 1개가 실패.
  - 원인: reader 가 type 별 런타임 테이블을 참조하는 과정의 에뮬레이터 한계로 **추정 (LIKELY)** — 실제 클라에서 읽히는지는 **미검증**.
- 월드 진입 W1~W6-minimal 에 쓰는 패킷(PcFirstMessage, PrSyncTick/DateTime, PrWorldMoveIn, PrAuthLogin, PrChaList, PrChaSelect, 부가 5종,
  PrEsaleSearch, PdChaMoveZone, PdStatArchive, PdEnterEield, PrAchvInit, PrEsaleQueryMySales, PrCsGet*) 는 **전부 OK** (CONFIRMED, 에뮬레이션 기준).

## 3. ID 대조 — 결과 B, C
- **맵 261**: T1 MapDb `n1:5 "Murain Wetlands" path Map/Evergreen/B3` — T2 도 동일. 맵 리소스 `B3.lmb/.nrt/.sdd/.yms` 가 T1 `pk_1b7f4266.chi` 에 존재,
  이 아카이브는 **T1 == T2 (동일 해시)**. → 261 이 T1 에 존재: CONFIRMED (261 = (1<<8)|5 해석 자체는 LIKELY, MapDb 대응은 이름·경로 일치).
- 테이블 ID (reader 가 런타임 맵 조회한 ref + 고정 위치 필드 + PrChangeQuickSlot 수동 파싱), T1 누락 수:

| 테이블 | 사용 ID 수 | T1 누락 | T2 누락 | 출처 |
|---|---|---|---|---|
| ItemTable | 39 | 0 | 0 | ref(PrChaList/PrChaSelect/PdStatArchive/Cs…), PdItemSpawn, 퀵슬롯 |
| ItemStatPresetTable | 6 | 0 | 0 | ref |
| SkillTable | 5 (2020001~) | 0 | 0 | 퀵슬롯 수동 + 값 스캔(PdChangeLevel/PdStatArchive) |
| QuestTable | 5 | 0 | 0 | PrQuestAccept |
| NpcTable | 4 | 0 | 0 | PdNpcAppear/PosNotify |
| MonsterTable | 4 | 0 | 0 | PcMonsterAppear |
| ReactorTable | 7 | 0 | 0 | PdReactorAppear |
| VehicleTable | 1 (24000707) | 0 | 0 | PdVehicleAcquired (+퀵슬롯 type 7 동일값) |
| BuffTable | 1 (1011001) | 0 | 0 | ref (PdStatArchive) |
| Map | 261 | 없음 | 없음 | PdChaMoveZone, PdEnterEield |

- 보조 값 스캔(휴리스틱: 패킷 내 정수 ≥1000 이 T2 테이블 ID 와 같은 경우)도 T1 누락 0. Achv/Region/Title 후보 0.
- 캐릭터 관련 값: charId, 플레이어 instId 0x10000001, zoneKey 는 **테이블 ID 가 아니라 서버가 정하는 값** → 대조 대상 아님. 직업/외형 필드 의미는 UNKNOWN (대조 불가).
- 주의: "ID 존재"만 확인. 레코드 내용이 T1/T2 에서 같은지는 미확인.

## 4. Python 재생 테스트 — 결과 E
`world_replay_test.py`: 테스트 전용 프로토타입 상태머신 (world_server.py 아님) ↔ 캡처된 T2 클라 C2S 23개(PuLeaveLog_Login 까지) 재생, 임시 포트.
- 전 검사 OK: 서버 메시지 28/28 도달, **PrAuthLogin 반송 == 캡처 PrAuthLogin 바이트**, fixture 18개 바이트 동일 전송,
  단계 순서 = 캡처 순서 (PcFirstMessage → PrSyncDateTime → PrWorldMoveIn → PrAuthLogin → PrChaList → PrChaSelect → PrEsaleSearch → PdChaMoveZone → PdStatArchive → PdEnterEield),
  PrSyncTick ×8, PuChaMoveZoneAck 의 zoneKey == PdChaMoveZone zoneKey, 최종 W6 도달.
- 최소 설계가 보내지 않은 캡처 S2C (t≤121112): PdStatArchive 5, PdPortalAppear 2, NPC 4+4, PrChangeQuickSlot 11, FunEvent 75+75, PdChangeLevel 2,
  Reactor 58+58, PcMonsterAppear 30, PrQuestAccept 5, PdAchvUpdateMission 2 — 필요성은 SUSPECTED(미실험).
- 범위: **서버 로직이 T2 클라 요청 순서를 일관되게 처리함**을 확인. T1 클라가 같은 요청을 같은 순서로 보내는지는 **미검증**.

## D. 그대로 재생 vs 반드시 치환
| 구분 | 메시지 | 이유 |
|---|---|---|
| **반드시 치환(생성)** | PcFirstMessage | 캡처본은 keyA≠keyB → 이후 암호화. 평문 서버는 keyA==keyB 로 생성 (로그인 서버와 동일) |
| 생성 (권장) | PrSyncTick | 서버 현재 시각 ms (캡처값은 과거 시각) |
| 요청 반송 | PrAuthLogin | T1 클라의 PqAuthLogin 12 B 는 캡처와 다를 수 있음 → 반송 규칙 (캡처 1회에서 요청=응답, LIKELY) |
| 그대로 재생 | PrSyncDateTime, PrWorldMoveIn, PrChaList, PrChaSelect, 부가 5종, PrEsaleSearch, PdChaMoveZone, PdStatArchive, PdEnterEield, PrAchvInit, PrEsaleQueryMySales, PrCsGet* | T1 reader 정상 소비 + 참조 ID 전부 T1 존재 |
| 선택 치환 | PrChaList/PrChaSelect 캐릭터명 | 개인정보성 값. 치환 시 wstr 길이 변경 → 재검증 필요 |
| 보류 | PrChangeQuickSlot type 2/7 | 에뮬레이터로 검증 불가 — 최소 설계에서 제외 |

## F. 실제 GameClient 테스트 전에 해결/결정할 것
1. **PdChaMoveZone 트리거**: 캡처에서 PrEsaleSearch 와 같은 ms 에 도착 — PqEsaleSearch 에 의존하는지 UNKNOWN. T1 클라가 PqEsaleSearch 를 안 보내면 멈춤 → PrChaSelect 후 일정 시간 fallback 전송 필요.
2. **T1 클라 요청 차이**: T1 PqLogin 은 104 B (T2 와 다를 수 있음), PqAuthLogin/PqChaSelect 내용도 다를 수 있음 → 서버는 내용 검증 없이 처리하되 전부 hex 로그.
3. **로그인·월드 계정 불일치 가능성**: 로그인 서버 PrLogin 은 기본 객체(계정 필드 빈 값), 월드 fixture 는 T2 계정의 캐릭터 → 클라가 교차 검사하는지 UNKNOWN.
4. **W6 최소 집합**: PdStatArchive(76 B) + PdEnterEield 만으로 맵 진입되는지 SUSPECTED. 실패 시 계획 §14 순서로 묶음 추가.
5. **PrChangeQuickSlot**: 추가가 필요해지면 type 1(스킬)만 우선 — type 2/7 은 검증 불가 상태.
6. **캡처 시점 값**: FunEvent 시각, Cs 인벤토리/잔액 등 과거 시점 값 — 영향 UNKNOWN (최소 설계는 FunEvent 제외).
7. world_server.py 본 구현 시 이 프로토타입 로직을 옮기고, selftest 에 생성 메시지(PcFirstMessage/PrSyncTick/PrAuthLogin 반송) 케이스 유지.
