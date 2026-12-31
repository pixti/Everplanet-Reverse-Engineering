# T3 2차 캡처 계획 — 2026-10-08

> **[지난 기록]** 끝난 T3 2차 캡처의 계획서다. 결과는 [t3-comparison.md](t3-comparison.md).

목적: localhost 에서 원본 근거가 없어 **UNKNOWN / 미구현** 으로 남은 것을 T3 (K 클라 + 제3자 서버) 에서 관찰.
원칙 동일: T3 = 참고 자료 (정답 아님). 1차 = [t3-comparison.md](t3-comparison.md) (`analysis/net/T3-20261005-190924`).

실행: `python tools/t3_relay.py run` (Claude 백그라운드) → `python tools/t3_relay.py client` → 각 항목 시작 때 책갈피
`python tools/t3_relay.py mark "<항목 번호> <짧은 설명>"` (사용자가 채팅으로 알려주면 Claude 가 대신 넣음).

## 우선 1 — localhost 에서 원본 응답을 모르는 것
| # | 항목 | 해볼 것 | 우리 쪽 상태 |
|---|---|---|---|
| A1 | 탈것 교체 | 탈것 2개 보유 → 탑승 중 다른 탈것 키 | 스왑 응답 = localhost 추정 (원본 UNKNOWN) |
| A2 | 미끄러지기 (PuCharUseSkill_Teleport) | 해당 스킬 2~3회 | 캡처 0건 → LIKELY |
| A3 | 돌진형 이동 (PuCharUseSkill_ForceMove) | 스킬 2160005 계열 | 무응답 |
| A4 | 지역 디버프 피해 소리 | 독 지역(이벤트 지역) 진입 → 피해 틱 있는지 / 소리 | 1차 T3 는 틱 없음 |
| A5 | 사망 → 부활 창 버튼 (제자리 / 여행 거점 / 마을) | 각 버튼 1회씩 | 1차 T3 는 부활 후 캐릭터 사라짐 |
| A6 | 인벤 정렬 · 가방 늘리기 | 정렬 버튼, 가방 확장 아이템 있으면 사용 | T1 빈 응답, 최대치 UNKNOWN |
| A7 | 버프 우클릭 해제 | 일반 버프 · 탈것 우클릭 | 일련번호 해제 구현 |

## 우선 2 — 미구현 기능 (형식 확보)
| # | 항목 | 해볼 것 |
|---|---|---|
| B1 | 마이플래닛 | H → 밭 · 플래닛 메뉴 (레벨/가구 수/레벨 올리기/설정/배경음악) · **개발하기 (가구 배치·회전·크기·회수)** · 설정 창 저장 |
| B2 | 전문기술 · 레시피 · 채집 · **제작 (PqProduceFromRecipe)** | 배우기 → 채집 → 제작 1회 |
| B3 | 출석 · 우편 | 출석 받기 → 우편함 열기 / 첨부 받기 (1차는 PdPostUnreadList 로 클라 종료) |
| B4 | 업적 보상 (PqAchvReceiveReward) | 업적 창에서 보상 받기 |
| B5 | 퀘스트 포기 (PqQuestCancel) | 아무 퀘스트 포기 |
| B6 | 강화 · 분해 · 감정 (PqEnchantItem / PqDecomposeItem / PqItemIdentify) | 가능하면 1회씩 |
| B7 | 끼임 탈출 (PuStuckOut) · 키 설정 저장 (PuSaveKeyActionMap) | 메뉴에서 실행 |
| B8 | 펫 (PqPetSummon …) · 몬스터 카드 | 있으면 |

## 우선 3 — 관찰만
| # | 항목 |
|---|---|
| C1 | 몬스터 등장·재생성 (순간이동처럼 보이는지) |
| C2 | 강인한/우두머리 비율, 무리 어그로 반경 |
| C3 | 바닥 아이템 소유 해제·소멸 시간 (1차 30/60 s) |
| C4 | 던전 입장·클리어·보상 |

## 결과 기록
세션 폴더 · 항목별 결과는 이 문서 아래와 t3-comparison.md 에 추가.

## 참고: T3 GM 명령 목록 (2026-10-09 캡처, `!lever` 오타 응답으로 받은 도움말)
```
!super 1|0 | !give <item> [count] [durability] | !itemattr <wire slot> [e3;s2;i1;p9000041;h130;g206080111|clear]
!fillbag <item> [leave] | !chadelete <name> <days>|cancel | !charename <name> [off]
!chainfo <character> | !money <delta> | !level <n> | !exp <amount> | !heal
!hp <hp> [mp] | !job <id|name> [level] [hidden] | !slot <0..17> <learned skill>
!skill <id> [level] | !quest <id> start|done|reset | !questqa ... | !npcqa | !dur <slot> <value>
!cardbook | !card <cardId> [gold|0] [skill value] | !skillissue <skill> [level]
!maplist [planet|i|e] | !warp <planet> <map> [dummy] | !bank | !pet <PetTable id> <name>
!goto <character> | !spawn <monster> [level] [count] | !killall | !roomtest [off]
!roomevent [chance%|off] [ratio] | !guildfight [minutes|off]
!summon [template] [level] | !decoy [level] | !die | !daily rebirth|warp|vitality <n>
!daily reset | !tp <x> <y> | !waypoint [map]|clear | !hub <map>|clear
!openmaps all|clear | !towers | !uimsg <type> <text> | !es <event space> [leave]
```
응답 화자 = 'GM' (PdChaSay). 테스트에 쓸 만한 것: !die (A5 부활), !give (A1 탈것·B6 판별 재료), !es (A4 지역 디버프), !pet (B8), !itemattr (아이템 속성 와이어 형식 힌트).

## 결과: 캐시샵 상품 목록 (2026-10-09 01:10, T3-20261008-232823 wall 6012.6)
- 캐시샵을 열면 서버가 PdCsSendProductsInfo 18조각 (각 [u32 class][u32 index][u32 total 18][u8 1][u32 len][data], 합계 294,410 B) 을 한 번에 보냄.
- `python tools/t3_cashshop.py <세션>` → analysis/cashshop/t3-products.csv / .json: 상품 3,179 (아이템 3,175종, 상품당 1개, 묶음 1개는 내용 미해석).
- 이름은 전부 '[로컬] <아이템 이름>', 가격 500 이 3,174개 → **T3 가 ItemTable 캐시 아이템으로 자동 생성한 목록 (원작 상품 구성·가격 아님, LIKELY)**.
- 분류: 치장 아바타 2,095 / 캐시 편의 544 / 방어구 226 / 가구 109 / 소모품 73 / 펫 6 / 무기 4.
- 문자열 = [u32 글자 수][UTF-16][u8 0]; 이름 뒤 [u32 가격][u32 할인가][u8 플래그 0x21/0x25/0x29/0x31/0x61 …]; 아이템 id 는 9자리 숫자 문자열 + [u8 0][u8 ?][u32 개수].

## 결과: 로돈 포탈 도착 지점 (사용자: 원작과 같음)
- wall 7789.2 PuEnterPortal 포탈 0x2800002A (맵 0x0513 에서) → 7789.3 PdChaMoveZone 134 B, 맵 키 0x0801 = n8:1 헤르메니아, 도착 (155.90, 170.22, -7.00) (MoveZone +97/+101/+105 f32).
- localhost 포탈 도착 규칙과 대조할 기준점 (사용자 기억 CONFIRMED 수준의 실기 관찰).
