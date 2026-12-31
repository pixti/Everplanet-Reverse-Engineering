# 클라 데이터에는 있는데 서버가 안 쓰는 기능 · 의미 모르는 값 (2026-10-05)

> **[지난 기록]** 2026-10-05 의 **Python 서버** 기준이다. "미사용" 가운데 상당수는 Java 서버에서 구현됐다. 지금 상태는 [docs/STATUS.md](../../docs/STATUS.md).

기준: K `extracted/official/GameDb/@kr` 의 테이블 66종 × `tools/local_server/*.py` 사용 여부.
(값 = 클라가 들고 있는 데이터. 서버 동작 규칙은 별도 — 데이터만으로 확정되는 것과 아닌 것을 구분)

## A. 데이터 있음 · 서버 미사용 (기능 자체 미구현)
| 테이블 | 내용 (실제 값) | 관련 요청 (미관측) | 구현 난이도 |
|---|---|---|---|
| **AttendanceCalendarTable** | 출석 달력: 기본 보상 203069296, 누적 4/7/11/14/18/21/25…일 보상 아이템 (귀속) | PqAttendanceReward | 데이터 충분, 응답 형식 UNKNOWN |
| **QuestGroupTable** (28) | 퀘스트 묶음 ('길 잃은 별' 등 스토리 장) | — | 낮음 |
| **AchvTable** (533) | 업적: 조건 (dungeonClear 등) · 보상 | PuAchvCompleteStMission (T1 15회), PqAchvReceiveReward | 서버는 PrAchvInit 고정 응답만 |
| **TitleTable** (305) | 칭호 (훈장) 이름·효과 (능력치 보너스) | PuChangeTitle (오늘 에코만), PdTitleAcquired | 획득·효과 미구현 |
| **BingoTable** (22) | 업적 빙고판 (25칸 = 업적 id) | PqBingoStamp / PqBingoReceiveReward | 업적 선행 |
| **DtEventTable** | 기간 이벤트 ('내 사랑 아기별' 2010-04 등): 일일 접속 보상, 3시간 보상, 누적 보상 | PqDtEvent | 기간 지난 이벤트 |
| **FunEventTableLocal** | 상시 이벤트: 비린내 훈장 드롭, **몬스터 컬렉션 NPC 4010051 (n1:7) 등장**, **퀘스트 65 활성화**, 스쿨플래닛 포탈 15080264 (n8:1) … | (서버 자동 적용) | **상시 이벤트라 실서버엔 있던 NPC·포탈이 지금 빠져 있음** |
| **GameConstDb_StarDrop** | 별 아이템 드롭표 (레벨 10~100, 확률 0.0002, 아이템 1150종) | — | 드롭 추가만 |
| **GameConstDbLocal** WorldItemDrop* | 월드 드롭 테이블 56종 · 레벨 범위 · 개수 확률 | — | world-drop 카탈로그는 있음, 서버 반영 확인 필요 |
| GameConstDb LuckyReward / CoinToMoney | 행운 보상 (코인 폭발 연출 coinBlast) · 코인 → 마블 환율 (206060001 × 20 …) | — | 낮음 |
| **ProfessionDb · RecipeTable · CropTable** | 전문기술 등급 (숙련 L20 700마블, 전문 L60 20만), 채집 확률, 레시피, 작물 성장 단계·수확 | PqLearnProfession (K 6회), PqLearnRecipe, PqProduceFromRecipe | 채집·제작 전체 |
| **ItemSetTable** (680) | 세트 장비 효과 | — | 능력치는 클라 계산일 가능성 |
| ItemSimpleTable | 아이템 간이 정보 | — | 용도 UNKNOWN |
| LatentAbilityDb · GameConstDb GemSynth/GemSocket/EnhanceConst · MagicStone* | 잠재 능력, 보석 합성·소켓, 강화, 마석 | PqGemAttach, PqEnhanceItem, PqMagicStone* | 데이터 충분, 응답 형식 UNKNOWN |
| **BookTable** (126권) | 책 아이템 내용 (마니의 보물 등) | (PdBookOpen) | 클라 표시만일 가능성 |
| **MonsterCardTable · MonsterCardSetup** | 몬스터 카드 · 덱 슬롯 8 · 경험치표 · 강화 비용 | PqMonsterCardBookOpen (캡처 재생), PqEnhanceMonsterCard | 중 |
| **MonsterInvasionTable** (21) | 몬스터 침공 이벤트 (맵별 보스/미니보스/숙련 소환 리액터) | (서버 자동) | 중 |
| GuardianTable (20) | 수호 구슬 (암흑 구슬 버프) | PcGuardianAppear | 낮음 |
| PetDb · PetTable | 펫 능력 (아이템 줍기 10 %, 버프 지원 20 %) · 펫 목록 | PqPet* 18종 | 큼 |
| DunTowerTable · DunHordeTable · DunGuildFightTable · SpecifiedDifficultyDb | 탑 던전 (층별), 호드 던전, 길드전, 영웅 난이도 보상 | — | 일반 던전만 구현 |
| RdDuelTable · RdFlagTable · RdZombieTable · HdUnlimitedArenaTable · EieldDataTable · OxQuizTable (90문제) | 결투장·깃발·좀비 룸, 무한 아레나, 이벤트 필드 (OX 퀴즈·몽키하우스·피에스타 플래닛) | PuEnterRoom 등 | 멀티 위주 |
| PartyEventTable · NewbieGuild · CoupleTable · PcCafeDbLocal | 파티 경험치 버프, 초보자 길드 (L5~30, 버프 1018007), 커플, PC방 버프 | — | 멀티 / 서비스 |
| ZoneFxPresetDb | 존 연출 (카메라 흔들림, 폭죽, 연기) | PdZoneEffect 에서 이름으로 사용 | 일부 사용 |
| ContentDb | 국가별 숨김 NPC/퀘스트/맵/업적 목록 | — | 서버가 숨겨야 할 목록 |
| GeneralScriptTable (45) | 스크립트 조건 (몽키 하우스 입장 제한 등) | — | 낮음 |

## B. 서버가 쓰지만 의미 모르는 필드 (catalog field-definitions UNKNOWN, 값은 채워져 있음)
| 테이블 | UNKNOWN 필드 |
|---|---|
| MonsterTable | 25개: b1 b2 b3 b4 b5 b6 b9 b10 **b11 (선공 추정 LIKELY)** b13 b14 b15 b17 b18 b19 b20 b21 (걷기 속도, 서버 사용) b22 (달리기) b23 b26 b33~b37 |
| QuestTable | 20개: b5 b7~b11 b13 b18 b20 b23~b25 b27 b28 b34 b36 b38 b39 b43 b45 |
| SkillTable | 11개: b4~b6 b8~b15 |
| NpcTable | 6개: b4~b7 b10 b13 |
| BuffTable | b16 [1, 8] · b17 (5 / 8) — 음식 '앉아서 먹으면 더 빨리' 규칙 후보 |

## C. 패킷 안의 의미 모르는 값 (대표)
- PrChaSelect 뒷부분 (업적·친구 등 추정, 템플릿 유지) · PdChangeLevel 일부 마스크 비트
- PcMonsterAppear f6 · 마지막 u8, PdReactorAppear 순번, PdPortalAppear 상수 필드, PdChaMoveZone +57/+61
- PcIntelMoveApproach +0x10 순번 (클라는 비교에 사용) · range 3.0 / 5.0 선택 규칙
- PuChaPosNotify +16 (+0x10 비트 플래그), 접속 직후 자세값 8
- PdStatArchive 0x40 필드: T1 [0x40][…] vs T2 [1][1] 두 형태
- PdRoomRecordScore 36 바이트 (항상 0)
