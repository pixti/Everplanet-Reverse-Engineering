> **보관 문서 (2026-12-31).** `docs/java-server/WORK.md` 에 있던 1장(현황판)과 7장(다음 작업)의 원문 그대로다. 갱신하지 않는다.
> 지금 상태와 할 일은 [../STATUS.md](../STATUS.md), 실기 확인 목록은 [../live-test.md](../live-test.md).

## 1. 현황판 (2026-11-02 갱신 — 갱신할 때 날짜와 숫자를 같이 고칠 것)

### 1.1 한눈에
| 항목 | 값 |
|---|---|
| 마지막 커밋 | `aad7350` (EverPlanet_Server, 로컬 git, push 금지) |
| 테스트 | 169개 통과, 실패·skip 0 (2026-11-02 `gradlew build --rerun-tasks`, f2d7242 기준) — 4.102~4.108 전용 테스트는 아직 없음 |
| 코드 | main 156 파일 · ~3.6만 줄 / test 30 파일 · 클라 요청 336종 전부 처리기 있음 (4.105) |
| 성격 | **K 클라용 로컬 싱글 서버**. 접속마다 독립 월드 (다른 플레이어 없음) |
| 완성도 (판단) | 싱글 플레이 ~70–75 % · 원작 정확도 ~50 % · 다인원 서비스 ~15–20 % (1.5) |

### 1.2 기능 상태 (✓K = Java 서버 + K 클라 화면 확인, ✓T = 자동 테스트만, ✗ = 없음)
| 영역 | ✓K | ✓T 만 (화면 미확인) | ✗ 미구현 |
|---|---|---|---|
| 접속·캐릭터 | 로그인~PIN~선택·생성 (4.78) | 삭제·복구, 비행선 인트로 (4.59), 이름 변경 · 2차 비번 변경 응답 (4.103), 금고 비번 (4.105) — 컴파일만 | — |
| 월드·이동 | 맵 진입·이동 | 포탈 일반화, 모노레일 (4.17), 지역 디버프 | — |
| 전투·몬스터 | 보스 Lua·소환 (4.76) | AI·어그로, 넉백 (4.49/4.50), 등급 4/5 보스, HP 이벤트 (4.75) | 네이티브 intelSkillCast_* |
| 스킬·버프 | 버프 중첩 (4.90) | 전 직업 스킬 (4.70–4.74), 타격 발동·반사 (4.56/4.57), 가디언 (4.52) | 펫 스킬 |
| 아이템 | 기간제 (4.92), 잠금 (4.93), 귀속 (4.94), 탈것 기간 (4.95), K 가방 탭 규칙 (4.99), **탈것 먹이 · 치장 연장권 (4.100), 마석 장착·강화·분해·이동 (4.101)** | 강화·판별·보석·분해 (4.14/4.15), 위탁/우편 기간제 제한 (4.97), 마법 부여 · 강화 주문서 · 보호 횟수 · 재판별 (4.102, 컴파일만), 순간이동 장치 (4.104) | 잠재능력 (4.97/4.105 보류) |
| NPC·퀘스트 | 대화 (Python 기준 ✓) | 퀘스트 전반, 반복 (4.66), 리액터 | — |
| 콘텐츠 | 몬스터 카드 등록·도감 (4.98), 버디몬 부화·소환·먹이·성장 (4.99), **버디몬 합성 (4.100)** | 던전·난이도 (4.83), 시련의 탑 (4.108, 컴파일만), 상시 이벤트 NPC (4.106), 마이플래닛 전반 (4.80–4.84), 전문기술·제작, 출석·우편, 업적, 캐시샵, 위탁판매 | 놀아주기 (구현, 실기 UI 경로 미상 4.100), 빙고·펀 이벤트, 호드·좀비 진행, 경작 해충·비료 |
| 다인원 | — | — | 파티·거래·길드·커플·대전·다른 플레이어 표시 (구조상 없음) |

### 1.3 K 실기 확인 방법 (Claude 가 직접 할 때 — 사용자가 PC 쓰는 중이면 금지)
1. 서버: `build/install/everplanet-server/bin/everplanet-server.bat --reference-root ../EverPlanet --country 118 --save-dir <scratchpad 세이브 사본> --log-dir <scratchpad>`
   (먼저 `gradlew installDist`, 세이브는 `saves/*` 를 scratchpad 로 복사해서 사용). 종료는 3392 LISTEN 의 **PID 로만** (`taskkill /IM java.exe` 금지).
2. 클라: `py -3 tools/local_server/k_login.py <out.png> --restart` → `k_drive.py click 748 850` ×2 (월드) → `click 693 748` (게임 시작)
   → `k_drive.py shot <png> 840 530 240 180 --scale 1` 로 PIN 판 캡처 → '1' 위치를 4번 클릭 → 확인 `980 683`. 진입 판정 = 로그 `role = GAME`.
3. 조작: `tools/local_server/k_input.py` — `key 0xdb` (hold 0.25 s), `dbl X Y`, `drag X1 Y1 X2 Y2`, `hover X Y` (툴팁), `type 글자`, `admin OP {json}`. 캡처·클릭은 `k_drive.py`.
   **좌표는 매번 캡처로 확인** (가방 창 위치가 바뀐다). 가방 `I` 탭 x: 장비 868 · 소비 1710(아래 위치) … / 버디몬 `[` · 소환 토글 `\` · 몬스터 도감 `B` · 마이플래닛 `H`.
4. 관리 op (127.0.0.1:3399, 줄마다 `{"op","args"}`, `k_input.py admin item '{"id":206110001}'`): status live position warp unstuck exp marble damage die heal set_hp_mp state
   item{id,count,expire} spawn_monster aggro_nearest dungeon_enter planet_enter planet_well_reset invasion zone_effect save job cash
   vehicle_expire{id,minutes} buff{id} card_book_open pet_hatch_now.
5. 교훈: **정적 분석만으로 정한 필드는 실기에서 자주 틀린다** (10-23 한 회차에서 탭 규칙·펫 필드 순서·부화기 id·카드 순서 4건). 새 기능은 실기 확인 전까지 LIKELY.

### 1.4 다음 할 일 (우선순위 순)
0. ~~전체 테스트~~ → 2026-11-02 완료 (169/169 통과). 남은 것: 4.102~4.108 기능별 통합 테스트 추가.
1. **화면 미확인분 K 실기 몰아서 확인**: 4.102 주문서 5종 · 강화 실패 보호 횟수, 4.103 이름 변경 · 거절 응답들, 4.104 순간이동 장치 · `!` 채팅 명령, 4.105 금고 비번,
   4.106 모코 (n1:7) · 시튼 (n8:1) · 장비린내 NPC · 스쿨플래닛 포털, 4.107 칭호 주문서 · 재접속 후 칭호/전문기술 창, 그리고 이전 목록: 위탁/우편 제한 (4.97), 플래닛 가구·개발 (4.80–4.84),
   던전 난이도 (4.83), 반사·타격 발동 (4.56/4.57), 강화·보석 (4.14).
2. **새 콘텐츠 후보**: ~~시련의 탑~~ → 4.108 구현 (흐름 GUESS, 실기 필요) (i38, 25층 · 5층마다 보스 120 s + autoTransfer 30 s · 층 보상, 메시지 PdDunTowerNotifyGetReady 0x7b5d00 /
   StopWatchStart [u32] 0x7b5b60 / Stop 0x7b5c20 / MissionProgressOnUpdate [cnt][cnt] 0x7b0100 / Result [wstr][u32×3][list] 0x7b0920, PqGetSpecialDungeonReward → [코드][archive] 0x7b0ae0) ·
   영웅 모드 SpecifiedDifficultyDb (던전 1·7·9, hero001~3: 캐릭 70+, HP×10 피해×5 경험×15, 몬스터 80~83, 보상표 — 클라 선택값 전달 방식 미확인 'specifiedDifficulty%d') ·
   호드 DunHordeTable · 잠재능력 (4.105) · 빙고 · DtEvent.
3. 마석 남은 것: 치장 분해 결과 문구 화면 확인 (495). 펫: 놀아주기 UI 경로, 빈 부화기 '영양 부족' 알림, 대표 소환 토글.
4. 카드 로그인 알림 반복 (4.100: PrChaSelect 에도 도감 자리 없음 — 4.107 조사, 보류).
5. 7장 목록의 분석 보류 항목. (사용자가 원하면) 다인원 구조 설계 — 별도 단계.

### 1.5 서비스 수준으로 볼 때 막힌 것
멀티플레이 월드 공유 없음 · 평문 통신 + 로컬 shim 인증 · 클라 계산 피해를 신뢰 (핵 방어 없음) · 관리 채널 무인증 · JSON 파일 세이브 (DB 없음) ·
원작 운영 데이터 (캐시샵 가격·이벤트·확률표) 없음 · 넥슨 클라/데이터 사용에 따른 법적 문제 → 개인 학습·포트폴리오용 로컬 서버가 현실적 범위.

### 1.6 기록 규칙
새 작업 = 4장에 `### 4.N 제목 (근거 종류, 날짜)` 절 추가 (근거·추측·검증 방법) → 1.2 표와 1.1 숫자 갱신 → 7장 정리. 커밋 메시지 끝에 Co-Authored-By.

### 1.7 (참고) 2026-10-21 시점 요약 — 지난 기록

| 항목 | 결과 |
|---|---|
| 빌드 | `gradlew build` 성공 (`-Xlint:all -Werror`) |
| 자동 테스트 | 157 테스트, 실패 0, skip 0 (기준 프로젝트가 있을 때, 2026-10-22 4.95 뒤, `gradlew build --rerun-tasks` 전체) |
| Python 기능 이식 | `ep_server.py` 의 요청 핸들러 83개 전부 + 캡처 재생 표 + 충돌 월드 + 원본 클라 판정 함수 + 관리자 채널 (아래 3장) |
| T3 신규 반영 | 화살 소환, 퀘스트 포기, 던전 초기화, 채팅 채널, 인벤 정렬 쌍 목록, 필드 보스 등급, 실패 응답 2종, 순간이동 버프, 여행 거점 부활 후유증, 전문기술·레시피, 강화·판별·보석·분해·합성, 출석·우편, 업적(클라 판정), 맵 안 탈것(모노레일), 전 직업 스킬 응답(버프·해제·미캡처 종류), 공격 디버프, 범위 스킬 플래그 해석, 채집 |
| 캡처 요청 처리 | T1·T2·T3 에 나온 클라 요청 152종 전부 처리 (2026-10-15). 캐시샵·위탁판매·우편 보내기·룸·경작·마이플래닛 명령 등 4.30~4.45 |
| K 클라 실접속 | 2026-10-21 Claude 직접 확인: 4.62 회귀로 캐릭터 선택에서 멈추던 것 수정 후 진입 정상 (4.78), 보스 Lua·소환 화면 확인. 그 밖의 10-14 이후 추가분은 **K 미검증** |
| 코드 규모 | main 135 파일 · 약 27,800 줄 / test 29 파일 |

---

## 7. 다음 작업
0. (2026-10-21 저녁) 게임 미실행으로 4.81 ~ 4.88 구현 — **K 확인 대기**: 가구 집기/옮기기/회수/사용, 플래닛 키우기, 방명록 삭제, 던전 난이도 2 ~ 4,
   기력 게이지 · '기력 +N', 부활 · 순간이동 하루 충전, 거절 문구 (플래닛/던전 입장, 줍기 가방 가득, 운송 요금, 장비 레벨, 보석).
   남은 미구현: (기간제 만료는 4.92), (아이템 잠금 4.93, 귀속 해제 · 플래그 워드 4.94, 탈것 기간 4.95), 칭호 기간 (데이터 없음), (탈것 먹이 4.96), 빙고 (펀 이벤트 목록 PrRequestFunEventList 형식 필요), (펫은 4.99 — 합성·놀아주기 남음),
   마법석 · 잠재 능력 · 귀속 해제 등 아이템 기능, PqChangeJobClass 는 GM 권한 (≥6) 전용 치트라 제외, (무응답 거절 3종은 4.91 에서 해결).
1. **K 실접속 (사용자)**: Python 서버를 끈 상태에서 `run-server.bat` → `F:\dev\EverPlanet\RunKShimClient.bat`.
2. K 확인 — 10-21 추가분 (4.75~4.77): 보스방 (선장 크로우 · 트럼프 킹/퀸 원더랜드 · 수호자) 에서 전투 시작 대사, HP 구간 소환·버프, 사망 시 문 열림,
   Lua 보스의 스킬 선택·접근·정지, 병사 소환, 경보 문구 (PdZoneEffect 문구로 보이는지), 소환 몬스터 수명.
   K 확인 — 10-18 추가분 (4.51~4.69, 전부 화면 미검증): 타니·아론 생성 → 리버런 롱다이크 시작 + 퀘스트 1702/1706, 새 캐릭터 비행선 인트로,
   소환수 (황제 독수리 L1~6 정상 등장 — 이전엔 튕김 가능), 흑·백마법사 가디언 구슬, 끌어오기 4종 (매의 발톱 등), 평온 회복, 괴성 버프 2개,
   염화·뇌격 폭발 / 정의 용감무쌍, 번개 방패 반사, 탈것 피격 하차 · 의자 이동 해제, 단축키·옵션 재접속 유지, 같은 NPC 겹침 해소 (한국 숨김 목록),
   퀘스트 도구 회수, 반복 퀘스트 다음 날 재수락, 전문기술 필요 XP 표시·제조법 레벨 5 차, 경로 NPC 대사 문장, 출석 후 튕김 없음.
   이전 목록 (10-14 · 10-15): 캐시샵, 위탁판매, 우편 보내기, 좀비모드 룸, 경작, 마이플래닛 설정, 몬스터 예비동작, 퀵슬롯 교환, 칭호, 업적 창.
3. 남은 분석 (근거 부족으로 보류): 서버 네이티브 intelSkillCast_* (데이터에 없음 — 스킬 텍스트로 추정 구현 후보), (uiAlert 의 PdUiMessage 종류는 4.89 에서 해결),
   (던전 난이도 → b31 레코드 연결은 4.83 에서 구현), 제작 응답 의미 (4.25, T3 #167 '제작 사유 4' · 항목 종류 t3/t4/t5/t7), 던전 난이도 (4.63 끝: 선택값 위치까지만),
   (버프 중첩 수 전달 형식은 4.90 에서 해결), 가방 확장권 (T3 #298, 탭별 칸 수 — 기본 48칸이라 보류), 몬스터 Lua AI (T3 #263), 선공/비선공 대기 표시 (T3 #240).
4. 기존 캡처로 확인 불가 (새 캡처 필요): 인벤 합치기, 등급 5 보스 HP, 우편 수수료, 경작 품질, 입장 블록 밭·가구 위치.
5. T3 패치노트 중 캡처 근거 없는 기능: 펫(버디몬)·부화, 길드·파티·거래·커플(상대 없음), 대전, 시련의 탑·시공의 요새(호드) 진행, 확성기, 외형 변경,
   기간제 만료, 카드 강화, 금고 비밀번호, 2차 비밀번호, 이벤트 행사.
6. **미처리 요청 전수 조사 (2026-11-01)** — proto-catalog 의 클라 요청 Pq/Pu 336종 중 서버 코드에 이름이 없는 것 **127종**
   (조사: Java 소스의 `"Pq…"/"Pu…"` 문자열 집합과 대조. 필드 꼴 = msg-schema.json 의 T1 직렬화기 — K 와 다를 수 있음). 분류와 처리 계획:
   - **A. 싱글에서 의미 있음 → 구현 대상** (우선순위 순):
     마법 부여 PqEnchantItem · 강화 주문서 PqEnhanceScroll · 안전도 PqIncreaseSafety · 보석 소켓 확장 PqGemSocketExtend · 감별 해제 PqItemUnidentify ·
     아이템 교환 PqExchangeItem · 잠재능력 PqActivateLatentAbility · 이름 변경 PqChaRename · 금고 비번 PqSafePin* 5종 · 2차 비번 변경/초기화/해제 PqUserPin2Change/Init/Unregister ·
     캐릭터 정보 PqShowChaInfo (자기 자신) · 워프 PqWarpPointGetByCname / PuWarpPointRun / PuWarpZone · GM 명령 PuGmCommand / PuGmWarpPos / PuGmWarpZone (로컬 치트) ·
     좀비 룸 시작 PuRoomStart · 빙고 PqBingoStamp / PqBingoReceiveReward / 펀 이벤트 목록 PqRequestFunEventList · 깃발 상점 PqFlagShopPurchase ·
     던전 랭킹 PqQueryDungeonRanking · 별 엠블렘 PqStarEmblemRanking / PuStarEmblemRegister / PuStarEmblemTake · 특수 던전 보상·퇴장 PqGetSpecialDungeonReward / PuExitSpecialDungeon ·
     Caven PqCavenMove / PqCavenRemove (의미 조사 필요) · 쿠폰 PqCsCheckCoupon / PqCsUseCoupon · 업적 중복 활성 PuAchvActivateDuplicate · NPC 질의 PuNpcInteractQuery ·
     채팅 채널 누락분 PqChatChannelMissingMsg (빈 목록) · Echo PqEcho.
   - **B. 상대가 필요한 기능 → 거절/빈 응답만** (클라가 대기 상태에 갇히지 않게): 길드 목록·신청·전쟁 PqGuildApplyList / PqGuildApplyConfirm / PqGuildFightList / PqGuildFightCurServerTime /
     PqGuildFightReward / PqGuildLevelUp, 파티 모집 PqPartyWantedRegister / Unregister, 탑승 초대 PqHitchVehicle / PqInviteSubRider, 퀘스트 공유 PqQuestShare,
     플래닛 초대·멤버 제거·하트 스티커·위치 변경 PqPlanetInvite1 / PqPlanetMemberRemove / PqPlanetGiveHeartSticker / PqPlanetReposition,
     캐릭터 정보 보내기 PqShowChaInfoToTarget, 이름으로 워프 지점 PqWarpPointGetByCname (자기 이름 외), Pu 계열 (응답 없음 = 기록만): 길드 22 · 파티 10 · 커플 7 · 대전 2 · 거래 2 · 룸 초대 4 · 신고 3.
   - **C. 운영·보안 (응답 형식만 맞추거나 무시)**: PqHsSvr / PuHsReport (핵쉴드), PqGsxsData, PqKeyAuthRequest, PqLoginBot, PqDtEvent, PuTickInverse, PuReportDump, PuSecTypeRaidReport,
     PuLeaveLog_Survey, PuEsaleRemoveCachedData, PuCsReadInventory, PqChangeLevelByGm / PqChangeJobClass (GM 권한 전용, 4.x 결정대로 제외), 펀 이벤트 Fe* 5종 (운영 이벤트 데이터 없음 → 거절).
   - **진행 (2026-11-01)**: A 의 주문서 5종 · 이름 변경 · 금고/2차 비번 · 순간이동 장치 · GM/채팅 명령 구현 (4.102~4.105), B · C 전부 거절/빈 목록/기록 (4.103, 4.105).
     남은 A: 잠재능력 (기록 꼴 미확정, 636 거절), 빙고 · 펀 이벤트 (목록 형식 미상), DtEvent (이벤트 기간 만료), 쿠폰 · 깃발 상점 · Caven (데이터 없음 → 거절).
   - 요청과 무관한 미구현: 네이티브 intelSkillCast_*, 펫 스킬 PuPetSkill 효과, 놀아주기 UI 경로, 호드·좀비 진행, 경작 해충·비료, 칭호 기간, 기간제 치장 마석 기간, 카드 로그인 알림.
