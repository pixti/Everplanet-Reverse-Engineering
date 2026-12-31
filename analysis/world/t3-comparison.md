# T3 (EverPlanet_Free_Server_3) 비교 분석 — 2026-10-05

원칙: 주 프로젝트 = F:\dev\EverPlanet. T3 = 커뮤니티 제3자 서버 (원격 `<T3 IP>`), **참고 자료**. 프리서버 동작은 정답이 아님.
근거 우선순위: K 실기 > K 클라 정적 > K 데이터 > K 캡처 > T1/T2 > **T3** > 일반 관행.

## 1. T3 의 정체 (정적 비교)
| 대상 | 결과 |
|---|---|
| `GameClient.exe` | K 원본과 **SHA-256 동일** |
| `Data/` 335 파일 | K 원본과 **전부 동일** (클라 데이터 차이 0) |
| `EverPlanet_KR_v1842_L_CONNECT_SEND.exe` (실제 실행) | 언팩 K + 코드 15곳 1,681 B 변경: 로그인 자격 복사, 무결성 검사 `return 1` (0x7551f0), 해킹방지·NGM·크래시덤프, 넥슨 웹주소 → 127.0.0.1. **게임 연출 코드 변경 없음** |
| `nmcogame.dll` · `nmconew.dll` | 로그인 대체 모듈 (메신저 서버 47611) |
| 서버 소스 | 없음 |
→ T3 에서 보이는 차이는 전부 **T3 서버가 보내는 패킷**에서 온다 (CONFIRMED).

## 2. 캡처
`analysis/net/T3-20261005-190924` — `tools/t3_relay.py` (로컬 중계, 원본 암호 netcrypto 로 해독/재암호화, 접속 주소 재작성), 69 분, 50,145 패킷, 해독 실패 2 (둘 다 PdPostUnreadList 1건 형식 → 원본 리더 예외 = **클라 종료 원인**). 표시 41 개 (`marks.txt`). 캐릭터 3 (도적 46, 2번째 47, 에리프 48).

## 3. 항목별 결과
| 항목 | T3 | T1 | 우리 서버 | 판정 |
|---|---|---|---|---|
| **HP 포션** (2111103) | PdStatArchive [HP] + **0x60 회복 기록** `[u32 0][u32 0x43][u8 3][vint 40][u32 시전자][u8 순번][u32 스킬][u8 Lv][ff]` + PdChangeLevel 슬롯 −1 + PdSkillCast(순번·좌표) + 1 s 마다 HP +40 | 기록 없음 (HP+슬롯 한 패킷 + PdSkillCast) | **반영 완료** (`messages.pd_stat_archive_heal_record`, T3 3/3 바이트 동일, `--heal-record on` 기본) | **K 실기 CONFIRMED**: on = 머리 위 초록 '+85' + 캐릭터 반짝임 / off = 둘 다 없음 (같은 맵·같은 포션 대조) |
| **MP 포션** (2111104) ×2 | 같은 구조, 종류값 **0x45**, 틱당 28 | 〃 | 〃 | 종류값 = 0x40 \| 상태비트(HP 0x02 / MP 0x04) \| 0x01 (3/3) |
| 음식·음료·샘물·약수 | 버프 원소 ON (+3 s 틱) + 슬롯 −1 + PdSkillCast | 버프 원소 + 0x40 시전 기록 | 버프 원소 + 0x40 (K 실기 아이콘·이펙트 OK) | 일치 |
| 신속 물약 III | 버프 원소 + PdChangeLevel + PdSkillCast | 버프 원소 + 0x40 + PdSkillCast + 슬롯 | 〃 | 일치 |
| 버프 '빠른 발걸음' | 5 s 마다 OFF→ON 일련번호 +1 반복 | 1 회 | 없음 | T3 고유 (따르지 않음) |
| 맵 진입 (로그인·재접속) | **132 B PdChaMoveZone 에 활성 버프 목록 (id·남은 시간)** | 62 B | 62 B (버프 없음) | 원본 리더 132/132 정상 → **보완 후보** |
| 재접속 위치 | x,y 유지, z 만 낮춤 | x,y 유지 | x,y,z 유지 | 끼임 해제 = 클라 끼임방지 (0x725a50) |
| **선공 반응 거리** (3010009) | 깨끗한 2건 7.3 / 7.5 월드; 전체 95건 p50 5.5 p90 7.8 (반복 이상 포함) | 몬스터별 중앙 8~9 | 10 (40 패킷) | 원본 UNKNOWN; 프리서버 둘 다 10 보다 짧음 |
| 반응 → 추격 | 0.1 s | 1.0 s | 1.0 s | 차이 (근거 약함) |
| Approach 재전송 | 0.54 s, range **8.4** (일부 32.4) | 1.0 s, 3.0/5.0 | 1.0 s, 3.0 | T3 고유 |
| 해제 | 상태 **3**; 플레이어 거리 16.7~18.3 또는 추격 11~15 s; 스폰 ~150 이면 즉시 해제 반복 (이상); **높이 +2.3~2.9 (나무 위) 즉시 해제** | 상태 6; 17.6~26.5 | 상태 6, 20 | 높이 규칙 SUSPECTED (T1 dz 8.9 무반응 1건과 같은 방향) |
| 무리 어그로 | 비선공 토토 1 마리 타격 → 근처 2 마리 동시 경계 (2/2) | 'group?' 5 건 | 없음 | 보완 후보 (반경 UNKNOWN) |
| 비선공 | 꼬마·빨간 토토 옆 20 s 무반응 | 〃 | b11 기준 | 일치 |
| 시야 | 버섯/나무 너머 해제 2·반응 1 (섞임) | — | 없음 | 결론 없음 |
| 스폰 수 (515) | 63 지점 → 100 (49/47/4) | 롤 규칙 | 96 (52/40/4) | 지점 배치 = K 맵 파일 (일치) |
| **숙련 몬스터** | 등급 바이트 **2** = '강인한' (StringBag veteran), HP ×2 (140→280); 일반 = **1** | 일반 0, 숙련 2 | 공식 일치 (L11 140/280), 숙련 롤 없음 | spawnVeteranPb 롤 = 보완 후보 |
| 사망 · 있던 자리 부활 | 내구도 이벤트 없음, 부활 창 `[0][0][3000]`, 부활 = PdChangeLevel 만 → **캐릭터 사라짐** | 내구도 [3,−20], 같은 맵 재진입 | T1 형식 (2/2) | **우리 쪽이 원본에 가까움** |
| 스킬 MP | 소모 없음 | 소모 (13 스킬) | 소모 | 우리 쪽 |
| **출석** | PqAttendanceReward `[u32 0x1F100000]` → PrAttendanceReward [0…] → 우편 알림 (PdPostUnreadList → 클라 종료); 달력 = 클라 데이터 (10월 = 10 번째) | — | 미구현 | 요청 형식 확보 (값 의미 UNKNOWN) |
| **전문기술 배우기** | PqLearnProfession `[u32 종류][u8 등급][3B 채움][u32 npc]` → 마블 −100 + PrLearnProfession `[1][종류][등급]`; 종류 1 약초학 · 2 광물학 · **4 요리** (ProfessionDb 순서 아님) | — | 미구현 | 형식 확보, 종류 번호 표 = 클라 정적 필요 |
| 레시피 배우기 | PqLearnRecipe `[u32 레시피][u32 npc]` → PrLearnRecipe `[0][레시피]` 실제 미습득 → 0 = 실패 LIKELY | — | 미구현 | |
| **채집** | 상호작용 → 5 s(꽃)/3 s(광맥) 후 PqReactorTrigger → PdChangeLevel 아이템 지급 + 꽃 제거 / 광맥 상태 1; 숙련도 없음 | 광맥 5 s 마다 1, 총 5 | 미구현 (보류) | 지급 형식 확보 |
| 상점 판매 | 판매가 = 단가 ÷ 4 | 같음 | 같음 | 일치 |
| 도적 **버블** | StatArchive mask byte0 **0x08 = u16** (PrChaSelect bit 3 UNKNOWN 칸) | — | 안 보냄 | LIKELY |
| 허수아비 | PuCharUseSkill_Decoy → PdDecoyAppear (0x20000001) + 몬스터 대상 전환 | — | 미구현 | 형식 확보 |
| 자동 대상 고정 | PuChangeAutoTargetFix `[u8 1/0 + 3B 쓰레기]`, 응답 없음 | — | 미처리 | 무응답 처리 후보 |
| 업적 (지도) | PuMapOpen → PdAchvUpdateMission `[업적 16100006][미션 0][1]` | — | 미구현 | 조건 = AchvTable 데이터 |
| 이벤트 지역 디버프 | 지역 6020901 → EventSpace 7020905 PiBuffAttach 1022003 → 버프만 붙고 **피해 틱 없음**, 이탈 1.7 s 뒤 OFF | 독 틱 = 피해 기록 0x02 (공격자 없으면 41 B 형식) | **IMPLEMENTED · SELFTESTED** (2026-10-06, part33): 진입 ON → 0.1 s·2 s 틱 HP −30 + 41 B 기록 → 이탈 OFF ([features/region-debuff.md](features/region-debuff.md)) | 데이터 경로 CONFIRMED, 틱 = T1 형식 (LIKELY), K 실기 대기 |

## 4. 우리 서버 반영 순서 (근거 강한 것부터)
1. ~~포션 회복 기록 0x43/0x45~~ **완료** (selftest part32, K 실기 대조 확인)
2. ~~이벤트 지역 → EventSpace 스크립트 (PiBuffAttach/Detach) + 피해 틱 기록~~ **구현** (selftest part33, K 실기 대기)
3. 맵 진입 버프 목록 (132 B 형식)
4. 도적 버블 (bit 3)
5. 숙련 몬스터 롤 · 무리 어그로 (반경 UNKNOWN → 옵션)
6. 전문기술 배우기 · 채집 지급 · 자동 대상 고정 무응답
7. 출석 (서버 응답 의미 확정 후)
따르지 않음: 버프 5 s 재부착, 부활 시 재진입 생략, MP 미소모, 0.1 s 추격 시작, 높이 즉시 해제 (원본 확인 전).

---

# 2차 캡처 — 2026-10-08 23:28 ~ 10-09 02:50

세션 `analysis/net/T3-20261008-232823` (relay, 131,831 이벤트, 131,598 패킷, 책갈피 194 `marks.txt`), 해독 `decoded.jsonl` (T1 리더, 깨끗하지 않은 해독 10 = PqChangeQuickSlot/PrChangeQuickSlot 5쌍, Unicorn 읽기 오류 — 튕김과 무관 시점). 캐릭터 '사냥꾼' (궁수 → 사냥꾼, L60 은 T3 GM `!level`). 계획·실시간 메모: [t3-capture-2-plan.md](t3-capture-2-plan.md). 캐시샵 목록: `analysis/cashshop/t3-products.*` (`tools/t3_cashshop.py`).
**배율 주의**: 세션 초반 경험치·드랍은 T3 과다 배율. 운영자가 1배로 조정한 시점 = 책갈피 "운영자: 드랍률/경험치 1배로 조정됨" (wall ≈ 11,700) — 그 뒤 기록만 원작 비교용.

## 5. 튕김 3건 (모두 '서버 패킷 수신 직후 클라 송신 정지' 유형)
| 시점 (wall) | 직전 클라 요청 | 같은 순간 서버 패킷 | 해독 결과 |
|---|---|---|---|
| 3651.6 | PuCharUseSkill_Dd 폭탄 화살 2030013 Lv3 | PdStatArchive 57 B 피해 기록(스킬 2030013 + 디버프 1070202 ON), PdIntelChangeState 4→5, **PdAchvNotifyFirstMissionComplete ×2 ("마법사")** | 전부 T1 리더 통과 |
| 5059.7 | PqItemIdentify (깨달음의 단궁) | PrItemIdentify 53 B `[1][0]…` (정상 판별은 `[1][1]` 70 B) | 통과 |
| 10188.6 | (좀비 방 지도 변경) | PdReactorAppear ×51, PdChaAppear, PdRoomPlayerList, PdRoomMyPlayStateChanged, **PdStatArchive 대상 엔티티 1** (`[..0600..][0][1][1][1]`) | 통과 |
→ 역직렬화 예외 아님 (1차 PdPostUnreadList 와 다름) — 핸들러 단계 문제 (UNKNOWN). 3번은 방의 두 클라 동시 종료.

## 6. 항목별 결과 (2차)
| 항목 | T3 형식 (요약) | 판정 / 우리 서버 |
|---|---|---|
| 순간이동 스킬 그림자 밟기 2030012 | PuCharUseSkill_Teleport → **버프 1071218 ON** + PdChangeLevel(MP) + PdSkillCast(도착 x,y) | 우리 = 버프 없음 → **반영 후보** |
| 소환 황제 독수리 2030125 | PuCharUseSkill_SimpleHandler → PdChangeLevel + **PcMinionAppear 145 B** (0x2000000a~) + PdSkillCast; 소환수 공격은 **서버가 시전·피해 기록 생성**; PuCharUseSkill_MinionCommand `[스킬][Lv][tick][소환수 id][0]` (울부짖음 = 몬스터 디버프 1070092 + 대상 전환, 감전 = 피해); 키 T/Y/U = minionAttack/Return/Mode (keyActionMap) | 미구현 — 소환수 AI 서버 필요 |
| 화살 소환 2030003 | PuCharUseSkill_CreateItem → PdChangeLevel(MP) + PdChangeLevel 가방 지급 + PdSkillCast | 반영 후보 (SrCreateItem 일반화) |
| 1차 전직 | 전직 퀘스트 보고 PrQuestReport 102 B, **PrChangeJobClass 없음** | 우리 = T1 형식 PrChangeJobClass 유지 |
| 전문기술 | PqLearnProfession → PrLearnProfession `[1][종류][등급]`; **PqUnlearnProfession / Pr `[u32 종류]`**; 번호 **1 약초 2 광물 3 무기대장 4 요리(생활) 5 제약 6 ? 7 재봉 8 금속세공 9 경작** | 반영 후보 |
| 레시피 | PrLearnRecipe `[결과][레시피]` **1 = 성공, 0 = 실패** (RecipeTable 대조, 10136012 하늘색 심지만 1) | 실패 조건 UNKNOWN |
| 경작 | 심기·물주기 = PqInvenUse → **PdPlanetOp 49 B** (심은 시각 / 물 준 시각 칸) + PrInvenUse; 수확 = **PqPlanetAreaCommand [3]["harvest"]** → PdPlanetOp + PrPlanetAreaCommand(아이템) + **PdPracticeProfession [9][Lv 2][0][100]**; 양분 −consumeResSoil (250); 1등급 장미 결과 3/3/3 = CropTable Superb (물 2회) | 반영 후보 (CropTable 기반) |
| 마이플래닛 | 기본 밭 + 메뉴 구조물 존재; 설정 = PqPlanetChangeFlag ×5, 허용 목록 = PqPlanetMemberAdd, BGM = PqPlanetAreaCommand [2]["bgmPlay"][1], 가구 = PqPlanetFurniAdd → PdPlanetOp 46 B + PrPlanetFurniAdd (이동·회전·크기 = 배치 전 클라 처리, 별도 패킷 없음) | 반영 후보 |
| 강화 | PqEnhanceItem `[칸][마블][별가루]` → PrEnhanceItem 468 + 레코드 = 성공, **481 = 거부 (T3 2강 버그, 수정 공지 후에도 동일)**; 원작 EnhanceConst 1~3강 100 % | 성공률 = GameConstDb |
| 판별 | PqItemIdentify `[칸][0]` → PrItemIdentify `[1][1]` + 레코드 (소켓 수·보호 횟수 포함); 비용 예 4500/27, 575/3 | 반영 후보 |
| 분해 | PqDecomposeItem `[칸]` → PrDecomposeItem 482 + 기록, **별가루 지급 기록 없음** ('모두 분해' = 아이템별 요청) | T3 보상 누락 LIKELY |
| 보석 | PqGemAttach `[칸][보석 item id]` → PrGemAttach `[0]`+레코드(`01 00 + 보석 id`); PqGemDetach `[칸][0x00B9B600]` → 보석 가방 복귀; 무료; **PuGemSynth [칸][칸] → PdGemSynth [0][결과 id]** (2개 합성, 결과 계열 변동: 주스토석→마니석/아그다석 등, 43 B = 재료 1개만 소모 실패 LIKELY) | 합성 규칙 UNKNOWN |
| 가방 | 나누기 = PqInvenMove `[출발][도착][개수]` (ffffffff = 전부); **PqInvenSort [1][..][탭][동작 1 합치기 / 0 정렬][..] → PrInvenSort [0][블록][n][(출발,도착)×n][1][탭]** | 우리 PrInvenSort 와 대조 필요 |
| 경매장 | 등록 PqEsaleRegister, 시세, 내 판매, 취소 = PqEsaleItemOperation [1] (인벤 복귀, 수수료 = ceil(가격×0.5 %)), 판매 알림 PdEsaleStateChanged, **대금 회수 [3] → 507 거부 (T3 버그)** | 반영 후보 (싱글: 낮음) |
| 캐시샵 | PdCsSendProductsInfo 18 조각 (3,179 상품, '[로컬]' 자동 생성 LIKELY), 확인/구매(보관함)/EP 구매(가방 직행)/잔액/보관함/꺼내기 PqCsPickUpOnce/**청약철회 PqCsRefund**/**포장 뜯기 PqInvenUnsealCashItem**/**EP 교환 PqCsItemSwapWithEp (500→100 EP)**/선물 PqCsCheckGiftTarget·PqCsPurchaseGift; EP 부족 = 클라 판단; 플래그 0x04 세일, 0x40 묶음 LIKELY | 반영 후보 |
| 우편 | PdOnOpenPostBox (목록), PqPostRead, PqPostGetAllAttachments (열어 둔 1통만), PqPostDiscardAll, PqPostSend `[이름][제목][본문][u32][n][칸…]`; 출석 보상 = 우편 → '출석체크 보상 주머니'(PqInvenUse → 별씨앗×5) | 반영 후보 (출석) |
| 상자 | 일반형 = PqInvenUse 정상; **속성 캡슐 PqInvenUseAttrCapsule (폴로의 장난감) → Pr [1] 실패**; 별지팡이 = **PqShopBuy 상점 0** → 177 거부 | 우리 = AttrCapsule 핸들러 없음 |
| 사망·부활 | 사망: HP0 → 버프 전부 OFF → PdChangeLevel [0x10=3] → 경험치 손실 → PdOpenRebirthDlg `[0][플래그][3000]`; [3] 여행 거점 → PdChangeLevel 21 B `[0x02][남은 3]` + **기절 후유증 1023001 ON (필드에도)**; 마을/필드 버튼 수 = 클라 판단 LIKELY | **우리 = 기절 후유증 던전만 → 수정 후보** |
| 필드 보스 | 미호 3070007 등장 레벨 90, **등급 바이트 4** (이번 세션 1:2585, 2:105, 3:15, 4:5) → 보스 체력바 (전용 패킷 없음) | **우리 RANKS 에 4 없음 → 반영 후보** (MiniBoss 배율) |
| 디펜스(호드) 던전 | 멸망의 날(하)/별의 수호자/모래의 길: PdHordeDungeonStarted `[레벨 = baseMinLevel 10/30]…` 만, **몬스터 0** (T3 미구현), 레벨 조정 패킷 없음; 초기화 PqResetIndun `[회차][1]` | DunHordeTable 로 구현 가능 |
| 좀비모드(방) | PuEnterRoom, PdRoomPlayerList/Changed/Leave/MasterChanged, PdRoomMyPlayStateChanged, **PdOverrideQuickSlot** (Z/X), PdZombiePlayerSnapshots, PdZombieResult, PqGetRoomReward | 형식 확보 |
| 모노레일 | 리액터 트리거 → **PdChaMoveScene [플레이어]["Prop/Common/Transport/Rhodon_Carrier01"]["EasternMono"][방향][1.0]** → 클라 PuChaMoveSceneProgress 1 s `[x,y,z,진행률]` → PdChaMoveSceneEnd [도착 x,y,z] | 반영 후보 |
| 포탈 도착 기준점 | 0x0513 → n8:1 헤르메니아 (155.90, 170.22, −7.00), 사용자 '원작 같음' | 우리 규칙 검증용 |
| 채팅 | PuChaSay `[채널][귓속말 대상][본문]`: **0 일반 1 방팀 2 파티 3 길드 4 귓속말 5 월드**; GM 명령 = 일반 채팅 '!' | |
| UI 메시지 | **PdUiMessage [종류][글자수][UTF-16][0]** (11, 12 = 배너/토스트) | GameConsole 알림 후보 |
| 키 설정 | **PuSaveKeyActionMap [1][len][01][(u16 동작, u8 VK, u8 ?)×기본값과 다른 키]** (점프 16, 퀵슬롯 70) | 저장 후보 |
| 수리 | PqRepair [6][0] → PrRepair [1] = 실패 메시지 형식 | 우리 종류 6 무응답 → 실패 응답 후보 |
| 탈것 교체 | 탑승 중 다른 탈것 키 = **BuffDetach(새 탈것)** (K 클라 동작 재확인), T3 = 시전 기록만 (교체 안 됨, 이중 탑승 버그) | 우리 10-08 스왑 유지 |
| 기타 확보 | 파티 (Invite/Accept/Join/MemberArchive 1 s/메시지), 거래 (Invite/Begin/Slot/Money/Lock/Confirm/End 453), PqWhoIs, 버디몬 `!pet` = 서버만 등록 (클라 패킷 0), 출석, 업적 보상 PqAchvReceiveReward, 경작 레벨 PdPracticeProfession | |

## 7. 우리 서버 반영 순서 제안 (근거 강한 것부터) — 구현 가능성 전체 정리: [t3-2-implementability.md](t3-2-implementability.md)
1. 여행 거점 부활에도 기절 후유증 1023001 (T3 1/1 + 사용자 확인) — 작음
2. 필드 보스 등급 바이트 4 + MiniBoss 배율 (보스 체력바) — 작음
3. 그림자 밟기 등 Teleport 스킬의 버프 ON — 작음
4. PqRepair 종류 6 · AttrCapsule 등 무응답 요청에 실패 응답 [1] — 작음
5. 인벤 합치기/정렬 분리 (동작 바이트) + PrInvenSort 쌍 목록 대조
6. 전문기술 배우기/잊기 + 경작 (CropTable) + 마이플래닛 메뉴 명령 (PqPlanetAreaCommand)
7. 강화·판별·보석 (GameConstDb EnhanceConst, T3 성공 응답 형식)
8. 모노레일 (PdChaMoveScene), 디펜스 던전 (DunHordeTable), 소환수
9. 캐시샵 · 경매장 · 우편 (싱글 플레이 우선순위 낮음)
따르지 않음: 강화 2강 거부, 분해 보상 누락, 대금 회수 거부, 호드 던전 몬스터 없음, 탈것 이중 탑승, 버프 5 s 재부착 (1차와 동일).

---
T3 운영 패치노트 기록·반영 검토: [t3-patch-notes.md](t3-patch-notes.md)
