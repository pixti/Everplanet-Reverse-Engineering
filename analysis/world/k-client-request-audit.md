# K 클라이언트 요청(C2S) 전수 감사 — 2026-10-05

> **[지난 기록]** 2026-10-05 의 **Python 서버** 기준 감사다. Java 서버는 336종을 모두 처리한다 (거절 응답 포함, WORK 4.103 · 4.105). 요청별 관측 여부는 여전히 유효하다. 지금 상태는 [docs/STATUS.md](../../docs/STATUS.md).

목적: 원본 한국 클라(K)가 보낼 수 있는 **모든 요청 클래스(Pq/Pu 336개)** 를 기준으로, 무엇이 관측됐고 localhost 서버가 무엇을
처리하는지·못하는지를 한 표로 남긴다. 프리서버(T1/T2) 동작은 참고 증거일 뿐 정답이 아니다.

## 0. 방법 · 도구
| 도구 | 내용 |
|---|---|
| `tools/c2s_inventory.py` | Pq/Pu 336개 × (K exe 존재 / T1 exe 존재 / T1·T2 캡처 C2S 건수 / localhost 로그 건수 / ep_server 핸들러 종류) → `analysis/net/c2s-inventory.json` |
| `tools/c2s_response_profile.py` | T1 캡처에서 각 C2S 뒤 1 s 안에 오는 S2C 클래스 분포 → `analysis/net/c2s-response-profile.json` |
| `tools/c2s_followers.py <cls>` | 개별 요청의 실제 응답 흐름 (캡처 원문) |
| `tools/t1_buffs.py` | T1 의 모든 버프 원소 (id·이름·지속·ON/OFF 시각) |
| `tools/aggro_cases.py` | 어그로 / 추격 / 해제 사례 분류 ([aggro/README.md](aggro/README.md)) |

## 1. 숫자
- 클래스: **336** (K exe = T1 exe, 차이 0 — K 전용/T1 전용 요청 없음)
- 어디서든 한 번이라도 관측: **96** (T1 캡처 / T2 캡처 / K localhost 로그)
- ep_server 핸들러 (2026-10-05 작업 후): 구현 44 + 스텁/캡처 재생 18 + 고정 응답 9 + 확인된 무응답 11 + 동기화 2 = **84**
- 관측됐지만 아직 핸들러 없음: **10** (2장) · 한 번도 관측 안 됨: **240** (4장)

## 2. 관측됐지만 미처리 (2026-10-05 기준)
| 요청 | 관측 | T1 응답 | 의미 / 필요 작업 | 우선 |
|---|---|---|---|---|
| PqChaCreate / PqChaCheckName | T1 1 / K 2 | PrChaCreate (캐릭터 레코드 전체) | **캐릭터 생성 불가** (K 에서 이름 확인 단계에서 멈춤). 형식 T1 1건 | 중 |
| PuChaDeleteComplete | T1 1 | 없음 | 캐릭터 삭제 | 낮 |
| PuCharUseSkill_ForceMove | K 2 (스킬 2160005) | 미관측 | **돌진형 이동 스킬** 무응답 → 스킬 사용 실패처럼 보일 수 있음 | 중 |
| PqLearnProfession | K 6 | 미관측 | 전문기술 배우기 (채집·제작 전제) | 중 |
| PqQueryDungeonRankingFirstTime | K 6 | 미관측 | 던전 순위 창 | 낮 |
| PuAchvCompleteStMission | T1 15 | PdAchvUpdateMission 다수 | 업적 진행 | 낮 |
| PqMonsterCardBookOpenDeckSlot | T1 1 | PrMonsterCardBookOpenDeckSlot | 몬스터 카드북 | 낮 |
| PqGuildApplyMember / PqGuildSearch | T1 1 / T2 1 / K 2 | PdGuildApplyMsg, PdGuildInfo | 길드 (멀티 기능) | 낮 |

## 3. 처리는 하지만 불완전 (스텁 · 캡처 재생 · 규칙 미확인)
| 요청 | 현재 | 빠진 것 |
|---|---|---|
| PuCharUseSkill_Buff (슬롯 −1, 직업 버프 스킬) | 탈것만 생성, 나머지는 **같은 요청의 캡처가 있을 때만 재생** | 직업 자기 버프 스킬 대부분 무응답 → SrBuff 생성 경로 필요 (소모품 버프 경로 재사용 가능) |
| PuCharUseSkill_BuffDetach | 탈것만 | 일반 버프 해제 |
| PuCharUseSkill_AreaEvent | 연출만 | 범위 판정·피해·쿨다운 |
| PuCharUseSkill_Heal (포션) | HP/MP·슬롯 (T1 형식) | **포션 이펙트 미표시 (K 실기 확인)** — 5장 |
| PuCharActivity_InteractWithReactor | 무시 (PqReactorTrigger 로 처리) | 채집 진행 연출 (T1: PdReactorChangeState) |
| PqQueryDungeonStatus / PqChannelInfo / PqQueryRoomList / PuTransferChannel / PqPartyWantedGetItems / PqWhoIs / PqCs* / PqEsaleSearch / PqMonsterCardBookOpen | T1 캡처 바이트 재생 | 상태 기반 생성 |
| PqPlanetGetRanking | 빈 목록 | (싱글 플레이에선 정상) |
| PqInvenDeposit / Withdraw | 금고 돈만 | 금고 아이템 |
| PqSchoolSkillLearn | 레벨+1 | 필요 레벨·SP 검사 (규칙 LIKELY) |
| PuChaEsNotify | **2026-10-05 에코 추가** | 이벤트 지역이 일으키는 서버 동작 (T1: 알림 직후 PdReactorChangeState 42 · PrReactorTrigger 22, EventSpaceTable 규칙 UNKNOWN) |
| PuChangeTitle | **2026-10-05 추가** (PdChangeLevel 칭호 필드) | 칭호 획득·효과·저장 |

## 4. 한 번도 관측되지 않은 요청 240 (기능별)
싱글 플레이 영향 큰 것 **굵게**.

| 기능 | 미관측 / 전체 | 주요 클래스 |
|---|---|---|
| 기타 | 46 / 56 | **PqChangeJobClass (전직)**, PqGemAttach/Detach/SocketExtend, PqMagicStoneAttach/Upgrade, PqActivateLatentAbility, **PuStuckOut (끼임 탈출)**, PuChangeAutoSortInBag, PuChangeAutoTargetFix, PuDuel*, PqSafePin*, PqUserPin2Change … |
| 길드 | 24 / 26 | PuGuildCreate, PuGuildInvite, PqGuildFight* … |
| 마이플래닛 | 19 / 24 | PqPlanetFurniAdd, PuPlanetFurniAction/Change/Lift, PqPlanetLevelUp, PuPlanetGradeUp, PqPlanetBoardDelete … |
| 펫 | 18 / 18 | PqPetSummon/Unsummon/Feed/Compose/Delete, PqHatchery*, PuPetSkill … |
| 캐시샵 | 15 / 20 | PqCsPurchaseItem, PqCsUseCoupon, PqEsaleRegister … |
| 파티 | 14 / 15 | PuPartyInviteMember1, PuPartyLeave … |
| 던전·룸 | 13 / 18 | PuEnterRoom, PuRoomStart, PqGetRoomReward, **PqGetSpecialDungeonReward**, **PuExitSpecialDungeon** |
| 인벤·아이템 | 13 / 24 | **PqInvenRemove (버리기)**, **PqInvenSort**, **PqEnchantItem**, PqItemIdentify/Unidentify, PqExchangeItem, PqUnbindItem, PuTryExpireItem … |
| 제작·전문기술 | 9 / 10 | **PqLearnRecipe, PqProduceFromRecipe, PqEnhanceItem, PqDecomposeItem**, PuCharActivity_ProduceItem |
| 이동 | 8 / 18 | **PuWarpPointRun, PqWarpPointGetByCname**, PuWarpZone, **PuSaveKeyActionMap (키 설정 저장)** |
| 스킬 | 7 / 17 | **PuCharDetachBuff (버프 우클릭 해제)**, PuCharUseSkill_Teleport/Drain/Decoy/MinionCommand/SimpleHandler/PlayWith |
| 우편 | 7 / 8 | PqPostSend/Read/GetAttachedItem … |
| 캐릭터 | 7 / 24 | PqChaDelete, PqChaRename, PqShowChaInfo, **PuChangeChaOption** |
| 거래·커플·탈것 동승 | 7+7+7 | (멀티 전용) |
| 이벤트 | 5 / 5 | PqAttendanceReward, PqBingo*, PqDtEvent … |
| 퀘스트 | 3 / 5 | **PqQuestCancel (포기)**, PqQuestShare |
| 업적 | 3 / 6 | **PqAchvReceiveReward** |
| 몬스터카드 | 2 / 4 | PqEnhanceMonsterCard, PuRequestMonsterCard |
| 채팅 | 3 / 4 | PuWhisperBlocked … |

→ 형식 근거가 없는 것들이라 **캡처 또는 K 정적 분석(writeObject/readObject 는 proto-catalog 에 있음, 서버 응답 의미가 없음)** 이 먼저 필요.

## 5. 2026-10-05 이번 작업에서 확인·수정한 것
| 항목 | 근거 | 결과 |
|---|---|---|
| **몬스터 추격 순간이동** | K 정적 (CzIntel::setMoveTo K 0x6ffb90 = T1 0x5172a0, 405 명령어 동일): 새 경로가 클라 표시 위치에서 8 패킷 단위 (월드 2) 넘게 떨어지면 시작점으로 재설정, Approach 목표 = 대상 엔티티 실시간 위치, range = 패킷 단위 | 서버 추격을 같은 **homing 모델**로 교체 (`--chase-model homing` 기본, 재전송 1.0 s = T1 p50). selftest part29: 클라 규칙 시뮬레이터에서 순간이동 homing 0 회 / 이전 방식 2 회 (최대 오차 3.6 vs 17.7). K 실기: 추격·공격·도망 시 서버 위치와 화면 위치 일치 |
| 선공 판정이 플레이어가 움직일 때만 | K 실기 (261, 22 패킷 단위 거리에서 무반응) | 1 s 주기 시야 검사 추가 (주기 UNKNOWN, LIKELY) |
| **음식·음료 버프 이펙트·아이콘 없음** | T1 SrBuff 소모품 응답 원본 바이트 (신속 물약 III): 버프 원소 ON + 0x40 시전 기록 + PdSkillCast + 슬롯 −1 | 같은 형식으로 생성 (바이트 동일 재구성). **K 실기: 버프 아이콘 (남은 초) + 머리 위 회복 이펙트 표시, 먹으면 클라가 자동으로 앉음.** 같은 그룹 재사용 = OFF 후 ON, 만료 OFF |
| 앉기 | K 실기: '/' (keyActionMap `oem2` = trySit) → **PuChaPosNotify body[15] = 2 (앉음) / 0 (섬)**, 접속 직후 8 | 서버는 자세 변화 로그만 (`POSTURE`). 앉은 상태 회복 가속 규칙은 데이터·캡처 모두 없음 (StringBag 팁: "음식이나 음료는 앉아서 먹어야 더 빨리 회복됩니다") → UNKNOWN |
| 자연 회복 | K 실기: 앉은 상태에서도 30 s 마다 +3.5 % 정상 | "앉아도 회복 안 됨" 의 원인 = 앉기 가속 규칙 부재 |
| **포션 이펙트 없음** | K 실기 재현. 가설 검증: ① PdSkillCast 좌표 필드 (T2 형식) — 변화 없음 (DISPROVEN) ② T2 의 추가 아이템형 PdSkillCast — 변화 없음 (1회) | 미해결 · 다음: K 클라 정적 분석으로 Skill b16 `Fx/Item/recoverHp` 재생 경로 추적. 실험 옵션 `--skillcast-pos caster`, `--heal-t2-cast` (기본 꺼짐) |
| 여행 거점 | T1 2회 + 맵 파일: 도착 = 저장 맵 `#start` (87.20779, 106.4615 일치), 남은 횟수 = PdChangeLevel mask[11] 0x80 u8 | 구현. **K 실기: "이곳이 여행 거점으로 기록되었습니다." → 수신기 사용 → 260 기록대 도착, 툴팁 "즉시 사용 가능 횟수: 4"** |
| 이벤트 지역 PuChaEsNotify | T1 72/72 에코 | 구현 (원본 클라 역직렬화기 통과) |
| 칭호 PuChangeTitle · PuRoomRecordScore · PuDevLog | T1 1/1 · 10/10 · 22 | 구현 (DevLog = 클라 오류 문구 전체 로그) |
| 응답 없는 알림 9종 | T1 캡처에서 응답 0 | 명시적 무응답 핸들러 (로그 잡음 제거) |
| 클라 최대 HP 3308 vs 서버 3283 | K 실기 HP 바 | 서버는 LevelInfo 수신 후 3308 로 맞춤 (기존 동작) |

## 6. 다음 작업 제안 (증거 순)
1. 포션 이펙트: K 정적 분석 (SrHeal / Skill b16 `32768` 항목 재생 조건)
2. 직업 자기 버프 스킬 생성 (PuCharUseSkill_Buff 슬롯 −1) — 소모품 버프 경로 재사용, 형식 확보
3. 몬스터 이동 격자 (클라 0x8c16f0 격자 데이터 출처) → 서버 몬스터 이동을 클라와 같게 (현재 서버 충돌 월드에 막혀 나무 뒤에서 멈춤, K 실기 확인)
4. PuCharUseSkill_ForceMove, PqLearnProfession, 캐릭터 생성
5. 앉기 회복 가속 · 어그로 레벨/높이/시야 — 원본 근거 확보 전까지 임의 규칙 금지
