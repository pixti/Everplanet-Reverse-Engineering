# 네트워크 메시지 카탈로그 (정적, T1 GameClient.exe)

생성: `python tools/proto_catalog.py` (원본 팩토리 → 원본 writeObject 직렬화 → 원본 readObject 역직렬화 왕복).
와이어 형식: `u32 클래스해시` + 필드 (DTTB와 동일 직렬화기). 해시 = `h*0x1003f+ch & 0x7fffffff` (클래스명 ASCII).
접두사 의미는 이름 관찰 기반 추정 — 방향은 라이브 캡처(`tools/nettrace.py`)로 확정해야 함.

왕복 성공: 862 / 862

| 접두사 | 개수 | 추정 의미 |
|---|---|---|
| Pd | 243 | data/notify (S2C, LIKELY) |
| Pq | 185 | request (C2S, LIKELY) |
| Pr | 182 | response (S2C, LIKELY) |
| Pu | 151 | user action (C2S, LIKELY) |
| Pi | 85 | script action/condition (in DTTB, CONFIRMED) |
| Pc | 11 | ? |
| Pt | 2 | ? |
| Pa | 1 | ? |
| Ph | 1 | ? |
| Po | 1 | ? |

| class | hash | obj size | default wire | roundtrip | read fn | write fn | default skeleton |
|---|---|---|---|---|---|---|---|
| Panel | 11828b64 | 392 | 4 | ok | 00455820 | 00455820 | {Panel } |
| PcFirstMessage | 007191ca | 68 | 57 | ok | 00a11b80 | 00a11c10 | {PcFirstMessage u32 u16 u8 u16 ws u32 u32 b32 } |
| PcGuardianAppear | 75397659 | 760 | 38 | ok | 006fa280 | 006fa300 | {PcGuardianAppear u32 u32 n u8 u8 u16 u16 b15 u8 } |
| PcIntelMoveApproach | 7ab7b0fc | 48 | 40 | ok | 006f9d40 | 006f9e10 | {PcIntelMoveApproach u32 u32 u16 u16 u32 u16 u16 u16 u16 u16 u16 u32 u32 } |
| PcIntelMoveStop | 3adac5b6 | 28 | 17 | ok | 006f9ef0 | 006f9f50 | {PcIntelMoveStop u32 u32 u16 u16 u8 } |
| PcIntelMoveTo | 0bd994af | 32 | 24 | ok | 006f9c30 | 006f9cb0 | {PcIntelMoveTo u32 u32 u16 u16 u16 u16 u32 } |
| PcKeyAuthRequest | 3a9499db | 12 | 4 | ok | 006f8e20 | 006f8650 | {PcKeyAuthRequest b0 } |
| PcMinionAppear | 5061665e | 800 | 74 | ok | 006f9fc0 | 006fa110 | {PcMinionAppear u32 u32 u32 u32 b15 u8 u32 u16 u16 u32 u32 u32 u32 u16 u16 u16 u16 u32 u8 u8 } |
| PcMonsterAppear | 3c04acfc | 840 | 67 | ok | 006f5bf0 | 006f5d20 | {PcMonsterAppear u32 u32 u8 b15 u8 u32 u16 u16 u32 u32 u32 u32 u16 u16 u16 u16 u32 u8 u8 } |
| PcPartySetFlagPosition | 6b26fa04 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PcPartySetFlagPosition b12 } |
| PcPetAppear | 638eb501 | 784 | 60 | ok | 006fa390 | 006fa460 | {PcPetAppear u32 u32 u32 u32 u16 u16 b15 u8 u32 u32 u32 ws u32 } |
| PcZoRemove | 2be56e6c | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PcZoRemove u64 } |
| PdAcceptSharedQuest | 51f7c361 | 20 | 12 | ok | 00a130e0 | 006fb3a0 | {PdAcceptSharedQuest u32 ws } |
| PdAchvNotifyComplete | 14388ac6 | 24 | 16 | ok | 006f9060 | 006f9460 | {PdAchvNotifyComplete u32 u32 ws } |
| PdAchvNotifyFirstMissionComplete | 20808582 | 36 | 16 | ok | 006fc090 | 006fc0d0 | {PdAchvNotifyFirstMissionComplete n n n } |
| PdAchvUpdateMission | 18834bff | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PdAchvUpdateMission b12 } |
| PdAreaEventAppear | 6fa6a26e | 56 | 45 | ok | 006f52e0 | 006f5390 | {PdAreaEventAppear u32 u32 u64 u32 u16 u16 u32 u8 u32 u64 } |
| PdAreaEventCreate | 2227f155 | 36 | 28 | ok | 006f51f0 | 006f5260 | {PdAreaEventCreate u32 u32 u64 u32 u16 u16 } |
| PdAreaEventMove | 7c53c38a | 32 | 24 | ok | 006f86b0 | 006fb8b0 | {PdAreaEventMove b20 } |
| PdAskForHitchVehicle | 4b141358 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdAskForHitchVehicle u32 } |
| PdAskForInviteSubRider | 68710c07 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdAskForInviteSubRider u32 } |
| PdAttrStatExtraGiven | 7d9387e6 | 744 | 20 | ok | 006fc9c0 | 006fc9e0 | {PdAttrStatExtraGiven b15 u8 } |
| PdBeginTrade | 5a6066cf | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdBeginTrade u32 } |
| PdBookOpen | 5c8855a7 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PdBookOpen u64 } |
| PdBreakableAppear | 230a49da | 792 | 64 | ok | 006f6690 | 006f6730 | {PdBreakableAppear u32 u32 b15 u8 u16 u16 b12 b16 u32 } |
| PdCannotAcceptSharedQuest | 52e34bfe | 24 | 16 | ok | 006fc5c0 | 006f73a0 | {PdCannotAcceptSharedQuest u32 ws u32 } |
| PdChaAppear | 609c32dd | 816 | 77 | ok | 006f4500 | 006f45d0 | {PdChaAppear u32 b12 u8 u8 ws u32 u8 u32 ws u32 b15 u8 u8 ws ws u8 n u32 } |
| PdChaEmotion | 095b7293 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PdChaEmotion u64 } |
| PdChaEsNotify | 128dfebf | 48 | 16 | ok | 006f3f40 | 006f3f80 | {PdChaEsNotify n n n } |
| PdChaMove | 2c745b79 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PdChaMove u64 } |
| PdChaMoveScene | 5c071c53 | 44 | 22 | ok | 006f3db0 | 006f3de0 | {PdChaMoveScene u32 u8 ws ws u8 n } |
| PdChaMoveSceneEnd | 502bdb28 | 28 | 20 | ok | 006f7e60 | 006f3e20 | {PdChaMoveSceneEnd b16 } |
| PdChaMoveServer | 2ab4cc9c | 24 | 13 | ok | 006f3a20 | 006f3ad0 | {PdChaMoveServer u64 u8 } |
| PdChaMoveZone | 6b6e7a05 | 124 | 73 | ok | 006f3b70 | 006f3cc0 | {PdChaMoveZone b16 u32 u32 u32 n b12 u32 n u8 ws ws u8 n u8 u8 u8 } |
| PdChaPosNotify | 5b954b15 | 80 | 35 | ok | 006f46b0 | 006f4720 | {PdChaPosNotify u32 u32 u16 u8 u8 u8 u16 u16 u16 u8 u8 u8 u64 u8 } |
| PdChaSay | 4e45f983 | 32 | 24 | ok | 006f4150 | 006f41b0 | {PdChaSay u32 u32 ws u32 ws } |
| PdChaSnapshots | 79130c27 | 16 | 5 | ok | 006fc120 | 006fc1c0 | {PdChaSnapshots u8 } |
| PdChangeLevel | 278b95e0 | 744 | 20 | ok | 006fc9c0 | 006fc9e0 | {PdChangeLevel b15 u8 } |
| PdCharActivity_Cancel | 25fd51a0 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdCharActivity_Cancel u32 } |
| PdCharActivity_Directing | 353dee33 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PdCharActivity_Directing b12 } |
| PdCharActivity_InteractWithReactor | 79972640 | 40 | 32 | ok | 006f5670 | 006f7d80 | {PdCharActivity_InteractWithReactor b28 } |
| PdCharActivity_ProduceItem | 74cc1a4d | 28 | 20 | ok | 006f7e60 | 006f3e20 | {PdCharActivity_ProduceItem b16 } |
| PdCharActivity_UseItem | 33760eb4 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PdCharActivity_UseItem u64 } |
| PdCharUseSkillError_Warp | 62401033 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PdCharUseSkillError_Warp b0 } |
| PdCharacterHide | 0ca3e457 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdCharacterHide u32 } |
| PdChatChannelJoin | 39451321 | 20 | 9 | ok | 006fcd70 | 006fcdb0 | {PdChatChannelJoin u8 n } |
| PdChatChannelMsg | 6bca400a | 32 | 21 | ok | 006fce80 | 006fcee0 | {PdChatChannelMsg u8 n n ws ws } |
| PdChatChannelMsgIdCheck | 7c2b9263 | 24 | 13 | ok | 006fcdf0 | 006fce30 | {PdChatChannelMsgIdCheck u8 n u32 } |
| PdChatChannelQuit | 01e92566 | 20 | 9 | ok | 006fcd70 | 006fcdb0 | {PdChatChannelQuit u8 n } |
| PdClearDailyQuest | 23d24f62 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PdClearDailyQuest b0 } |
| PdCombatCondition | 7e7c17b3 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PdCombatCondition u64 } |
| PdConfirmTrade_Partner | 1c41f421 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PdConfirmTrade_Partner b0 } |
| PdCoupleConnState | 223aa091 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdCoupleConnState u32 } |
| PdCoupleFarewellForcible | 49141a3c | 12 | 4 | ok | 006f8e20 | 006f8650 | {PdCoupleFarewellForcible b0 } |
| PdCoupleRecall | 5ecb2e05 | 28 | 20 | ok | 006f7e60 | 006f3e20 | {PdCoupleRecall b16 } |
| PdCoupleRecallError | 669ccbc3 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdCoupleRecallError u32 } |
| PdCoupleRecallMoveCancel | 0ace44f0 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PdCoupleRecallMoveCancel b0 } |
| PdCoupleResult | 51117011 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdCoupleResult u32 } |
| PdCsEpRefresh | 1e9c350c | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdCsEpRefresh u32 } |
| PdCsIncomingGift | 561c53da | 28 | 20 | ok | 006fd150 | 00944510 | {PdCsIncomingGift ws ws u32 u32 } |
| PdCsSendProductsInfo | 143aaabe | 24 | 13 | ok | 006fd1b0 | 006fd270 | {PdCsSendProductsInfo u32 u32 u8 } |
| PdCsUnreadGift | 7065c403 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdCsUnreadGift u32 } |
| PdCutScene | 3277431e | 20 | 12 | ok | 006f42d0 | 006fe380 | {PdCutScene ws ws } |
| PdDecoyAppear | 38d1ae6d | 752 | 28 | ok | 006f6200 | 006f6250 | {PdDecoyAppear u32 b15 u8 u16 u16 } |
| PdDuel | 0c05220c | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdDuel u32 } |
| PdDuelEnd | 402e702f | 28 | 20 | ok | 006fbf30 | 006fbf80 | {PdDuelEnd u32 ws u32 ws } |
| PdDuelInvite | 1aba8e55 | 20 | 12 | ok | 00a130e0 | 006fb3a0 | {PdDuelInvite u32 ws } |
| PdDuelPlayerSnapshots | 607db542 | 28 | 8 | ok | 006fd980 | 006fd9a0 | {PdDuelPlayerSnapshots n } |
| PdDuelResult | 7946e869 | 40 | 17 | ok | 006fd9d0 | 006fda20 | {PdDuelResult ws u8 u32 n } |
| PdDuelStart | 14294d36 | 28 | 20 | ok | 006fbf30 | 006fbf80 | {PdDuelStart u32 ws u32 ws } |
| PdDunFightResult | 62ea6a44 | 104 | 36 | ok | 006f98c0 | 006f9930 | {PdDunFightResult ws u32 u32 n n n n n } |
| PdDunGuildFightNotifyGetReady | 0804577c | 12 | 4 | ok | 006f8e20 | 006f8650 | {PdDunGuildFightNotifyGetReady b0 } |
| PdDunGuildFightStopWatchStart | 12e497fb | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PdDunGuildFightStopWatchStart u64 } |
| PdDunHordeMissionProgressOnUpdate | 6ec9ad1e | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PdDunHordeMissionProgressOnUpdate u64 } |
| PdDunHordeResult | 5174fc40 | 32 | 12 | ok | 006f9850 | 006f9880 | {PdDunHordeResult ws n } |
| PdDunNormalMissionProgressOnEnter | 6e11ef70 | 28 | 8 | ok | 006f97c0 | 006f97e0 | {PdDunNormalMissionProgressOnEnter n } |
| PdDunNormalMissionProgressOnUpdate | 06157571 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PdDunNormalMissionProgressOnUpdate b12 } |
| PdDunNormalResult | 41cd232d | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PdDunNormalResult b12 } |
| PdDunTowerMissionProgressOnUpdate | 32391201 | 20 | 12 | ok | 006fc660 | 006fc690 | {PdDunTowerMissionProgressOnUpdate n n } |
| PdDunTowerNotifyGetReady | 22228ef6 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PdDunTowerNotifyGetReady b0 } |
| PdDunTowerResult | 435f229d | 44 | 24 | ok | 006f99c0 | 006f9a20 | {PdDunTowerResult ws u32 u32 u32 n } |
| PdDunTowerStopWatchStart | 2d02cf75 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdDunTowerStopWatchStart u32 } |
| PdDunTowerStopWatchStop | 68e2642f | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdDunTowerStopWatchStop u32 } |
| PdDungeonClear | 02869fa7 | 28 | 20 | ok | 006f7e60 | 006f3e20 | {PdDungeonClear b16 } |
| PdDungeonRankUpdate | 68de6d3b | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdDungeonRankUpdate u32 } |
| PdEndTrade | 367866dd | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdEndTrade u32 } |
| PdEnhanceResultNotify | 38888140 | 28 | 18 | ok | 006f8b00 | 006f8b60 | {PdEnhanceResultNotify ws u32 u32 u8 u8 } |
| PdEnterDungeon | 2d5029f6 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PdEnterDungeon b12 } |
| PdEnterEield | 06a18575 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PdEnterEield u64 } |
| PdEnterHostile | 335d4e76 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PdEnterHostile u64 } |
| PdEnterPortalError | 2da76a98 | 32 | 9 | ok | 006f6a20 | 006f6a50 | {PdEnterPortalError u8 ws } |
| PdEnterRoom | 75ae1fdf | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PdEnterRoom u64 } |
| PdErrorRelateVehicleRider | 6df157fb | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdErrorRelateVehicleRider u32 } |
| PdEsaleStateChanged | 12ffd2db | 16 | 5 | ok | 006fad30 | 006fad90 | {PdEsaleStateChanged u8 } |
| PdExpandChaCount | 16463b41 | 752 | 25 | ok | 006fbc10 | 006feaf0 | {PdExpandChaCount u32 u8 b15 u8 } |
| PdExtraSkillPointGiven | 730f55c2 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PdExtraSkillPointGiven b12 } |
| PdFeJumpUpNotify | 32ff0aa5 | 16 | 5 | ok | 006fe5d0 | 006fe620 | {PdFeJumpUpNotify u8 } |
| PdFeRecommendCheck | 162924bf | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdFeRecommendCheck u32 } |
| PdFeReturnUserNotify | 33da2017 | 16 | 5 | ok | 006fe5d0 | 006fe620 | {PdFeReturnUserNotify u8 } |
| PdFeRoseNpcSell | 7e6de311 | 792 | 29 | ok | 006fd2f0 | 006fd340 | {PdFeRoseNpcSell u32 u8 u32 b15 u8 } |
| PdFeRoseNpcSetPriceDlg | 30ce1419 | 24 | 13 | ok | 006fd1b0 | 006fd270 | {PdFeRoseNpcSetPriceDlg u32 u32 u8 } |
| PdFeTimeSaleUpdate | 1c4aee90 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PdFeTimeSaleUpdate b12 } |
| PdFeTreasureHuntResult | 4a3d1152 | 768 | 42 | ok | 006fc220 | 006fc2a0 | {PdFeTreasureHuntResult u8 ws ws u32 u32 u8 u32 b15 u8 } |
| PdFlagPlayerSnapshots | 76ebf34e | 28 | 8 | ok | 006fda80 | 006fdaa0 | {PdFlagPlayerSnapshots n } |
| PdFlagResult | 34ef4f5d | 40 | 17 | ok | 006fdad0 | 006fdb20 | {PdFlagResult ws u8 u32 n } |
| PdFunEventDataChanged | 6a6a931b | 20 | 9 | ok | 006fe150 | 00a124e0 | {PdFunEventDataChanged u32 u8 } |
| PdFunEventInit | 3218383f | 36 | 22 | ok | 006fdf80 | 006fe0a0 | {PdFunEventInit u32 ws u32 u32 u8 u8 } |
| PdFunEventParamChanged | 3987eb56 | 20 | 9 | ok | 006fe290 | 006fe2f0 | {PdFunEventParamChanged u32 u8 } |
| PdFunEventRewardGive | 0068dd8f | 36 | 16 | ok | 006fd0a0 | 006fd0e0 | {PdFunEventRewardGive ws u32 n } |
| PdFunEventStop | 0656be31 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdFunEventStop u32 } |
| PdFunEventTimeChanged | 25401218 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PdFunEventTimeChanged b12 } |
| PdGameDbReload | 065f9b9d | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdGameDbReload u32 } |
| PdGemSynth | 44e2f6c1 | 752 | 28 | ok | 006f8c40 | 006f8be0 | {PdGemSynth u32 u32 b15 u8 } |
| PdGmCommandMsg | 7902fb90 | 16 | 8 | ok | 006f95f0 | 00944080 | {PdGmCommandMsg ws } |
| PdGmWarpZoneError | 6e37103a | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdGmWarpZoneError u32 } |
| PdGuildApplyMsg | 24a1c912 | 20 | 12 | ok | 00a130e0 | 006fb3a0 | {PdGuildApplyMsg u32 ws } |
| PdGuildArchive | 520f1b03 | 80 | 16 | ok | 006faf30 | 006faf50 | {PdGuildArchive n n n } |
| PdGuildClose | 5aaf1dd9 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PdGuildClose b0 } |
| PdGuildCreate | 2c6957fb | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PdGuildCreate u64 } |
| PdGuildCreateAgreement | 7e05c84f | 24 | 16 | ok | 006fb050 | 006fb090 | {PdGuildCreateAgreement ws u32 ws } |
| PdGuildEventDungeonStarted | 780651a2 | 744 | 20 | ok | 006fc9c0 | 006fc9e0 | {PdGuildEventDungeonStarted b15 u8 } |
| PdGuildInfo | 1e8a46cd | 80 | 16 | ok | 006faf30 | 006faf50 | {PdGuildInfo n n n } |
| PdGuildInvite | 3ca67c28 | 28 | 20 | ok | 006fb150 | 006fb1a0 | {PdGuildInvite ws u32 ws u32 } |
| PdGuildMemberAdd | 227ae048 | 56 | 44 | ok | 006fb220 | 006fb240 | {PdGuildMemberAdd n u8 ws u32 u16 u16 u8 u16 b16 u16 u16 } |
| PdGuildMemberDelete | 12701944 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PdGuildMemberDelete u64 } |
| PdGuildMemberJoined | 37812c62 | 16 | 8 | ok | 006f95f0 | 00944080 | {PdGuildMemberJoined ws } |
| PdGuildMemberOffline | 15a2abca | 68 | 20 | ok | 006faf90 | 006fafd0 | {PdGuildMemberOffline u32 u32 n n } |
| PdGuildMemberOnline | 6b99da8c | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PdGuildMemberOnline b12 } |
| PdGuildMsg | 0fa58162 | 20 | 12 | ok | 00a130e0 | 006fb3a0 | {PdGuildMsg u32 ws } |
| PdGuildNotifyToAround | 443c7cd0 | 24 | 16 | ok | 006f9060 | 006f9460 | {PdGuildNotifyToAround u32 u32 ws } |
| PdGuildRegisterScore | 1f168b50 | 28 | 20 | ok | 006fca90 | 006fcae0 | {PdGuildRegisterScore u32 ws u32 u32 } |
| PdHaveLearnedSkill | 28ce33aa | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdHaveLearnedSkill u32 } |
| PdHordeDungeonStarted | 20e4d57f | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PdHordeDungeonStarted u64 } |
| PdHordeSkillPointChanged | 34f974fd | 24 | 16 | ok | 006fc5c0 | 006f73a0 | {PdHordeSkillPointChanged u32 ws u32 } |
| PdHostilePlayerEnter | 4e89b0b1 | 32 | 24 | ok | 006f6c80 | 006f6cd0 | {PdHostilePlayerEnter n ws n n n } |
| PdHostilePlayerLeave | 7df8d090 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PdHostilePlayerLeave u64 } |
| PdHubReturnMapId | 33eb3646 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdHubReturnMapId u32 } |
| PdIncLimitedZoneEnterCount | 62359df3 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PdIncLimitedZoneEnterCount u64 } |
| PdIntelChangeState | 24bdfcbf | 32 | 24 | ok | 006f86b0 | 006fb8b0 | {PdIntelChangeState b20 } |
| PdIntelIdlePathMove | 7708e32c | 32 | 24 | ok | 006f6030 | 006f60b0 | {PdIntelIdlePathMove u32 u16 u16 u16 u16 u32 u32 } |
| PdInvenUseFuncItemErr | 401ccc6d | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdInvenUseFuncItemErr u32 } |
| PdInviteTrade2 | 0ec70fcb | 16 | 8 | ok | 006f95f0 | 00944080 | {PdInviteTrade2 ws } |
| PdInviteTradeRejected | 095a0d45 | 16 | 8 | ok | 006f95f0 | 00944080 | {PdInviteTradeRejected ws } |
| PdInvokeGameService | 04267617 | 36 | 28 | ok | 006fb860 | 006f7d50 | {PdInvokeGameService b24 } |
| PdItemAppear | 51bf16fc | 44 | 31 | ok | 006f5850 | 006f58f0 | {PdItemAppear u32 u32 u32 u8 u32 n u8 u8 u16 u16 } |
| PdItemGet | 0852a50f | 80 | 26 | ok | 006f5af0 | 006f5a60 | {PdItemGet u32 u32 u32 u32 u8 u32 u8 } |
| PdItemGetMsg | 19fd1cb2 | 56 | 9 | ok | 006f5b80 | 006f5bb0 | {PdItemGetMsg ws u8 } |
| PdItemOwnershipChange | 6bbc8b38 | 24 | 14 | ok | 006f59a0 | 006f59f0 | {PdItemOwnershipChange u32 n u8 u8 } |
| PdItemSpawn | 6cae70f4 | 52 | 39 | ok | 006f56a0 | 006f5770 | {PdItemSpawn u32 u32 u32 u8 u32 n u8 u8 u16 u16 u16 u16 u32 } |
| PdItemSwapWithEp | 4aba1bab | 752 | 32 | ok | 006fe690 | 006fe6f0 | {PdItemSwapWithEp u32 b15 u8 u32 u32 } |
| PdLearnProfession | 7caa6b0c | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PdLearnProfession u64 } |
| PdLearnRecipe | 2fba7c3e | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdLearnRecipe u32 } |
| PdLeaveRoom | 208500be | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdLeaveRoom u32 } |
| PdLockTrade_Partner | 5f54434e | 12 | 4 | ok | 006f8e20 | 006f8650 | {PdLockTrade_Partner b0 } |
| PdMinionModeChanged | 06079327 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PdMinionModeChanged u64 } |
| PdNewUserEvent | 3f70d043 | 752 | 27 | ok | 006fe3d0 | 006fe470 | {PdNewUserEvent u8 u8 b15 u8 u8 u32 } |
| PdNotifyBanProcessInDungeon | 7857b158 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdNotifyBanProcessInDungeon u32 } |
| PdNotifyDungeonRank | 633d3689 | 28 | 8 | ok | 00944410 | 006fa900 | {PdNotifyDungeonRank n } |
| PdNotifyRemoveChannelSchedule | 12c10219 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PdNotifyRemoveChannelSchedule b12 } |
| PdNotifyUserTerminate | 54844ed9 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdNotifyUserTerminate u32 } |
| PdNpcAppear | 379ac7e2 | 100 | 45 | ok | 006f5e70 | 006f5f30 | {PdNpcAppear u32 u32 u16 u16 b16 u8 u8 n u8 u8 u32 u8 } |
| PdNpcChangeState | 6af680d4 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PdNpcChangeState b12 } |
| PdNpcCreatedNotify | 3c080204 | 24 | 16 | ok | 006f6140 | 006f6190 | {PdNpcCreatedNotify u32 u32 u16 u16 } |
| PdNpcIdlePathMove | 43066457 | 32 | 24 | ok | 006f6030 | 006f60b0 | {PdNpcIdlePathMove u32 u16 u16 u16 u16 u32 u32 } |
| PdNpcInteractAction | 1ea642d9 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PdNpcInteractAction b12 } |
| PdNpcInteractResponse | 5cc06584 | 112 | 40 | ok | 006f8730 | 006f8810 | {PdNpcInteractResponse u32 u32 u32 u32 u8 u8 ws ws n n u8 u8 } |
| PdNpcPosNotify | 033889d0 | 24 | 16 | ok | 006f6140 | 006f6190 | {PdNpcPosNotify u32 u32 u16 u16 } |
| PdNpcRemovedNotify | 1b53c8dc | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdNpcRemovedNotify u32 } |
| PdOnOpenPostBox | 16097cce | 32 | 12 | ok | 006fa550 | 006fa580 | {PdOnOpenPostBox u32 n } |
| PdOpenRebirthDlg | 6ee3bfb1 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PdOpenRebirthDlg b12 } |
| PdOverrideQuickSlot | 16e976ab | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PdOverrideQuickSlot u64 } |
| PdPartyDisband | 57fb7c71 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PdPartyDisband u64 } |
| PdPartyInviteMember2 | 2fb04b3d | 16 | 8 | ok | 006f95f0 | 00944080 | {PdPartyInviteMember2 ws } |
| PdPartyJoin | 47612a7c | 48 | 25 | ok | 006f8060 | 006f80d0 | {PdPartyJoin u32 u8 u32 u32 u32 n } |
| PdPartyJoinRequest | 007fc313 | 28 | 17 | ok | 006f7f20 | 006f7f70 | {PdPartyJoinRequest ws u32 u32 u8 } |
| PdPartyJoinRequestCancel | 241b33ad | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdPartyJoinRequestCancel u32 } |
| PdPartyMemberAdd | 65365d55 | 136 | 14 | ok | 006f8150 | 006f8170 | {PdPartyMemberAdd n u8 u8 ws } |
| PdPartyMemberArchive | 68a521b6 | 28 | 8 | ok | 006f8260 | 006f8280 | {PdPartyMemberArchive n } |
| PdPartyMemberLeave | 385dd78b | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdPartyMemberLeave u32 } |
| PdPartyMemberOffline | 1ac1fbd7 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdPartyMemberOffline u32 } |
| PdPartyMemberOnline | 55e4b73f | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdPartyMemberOnline u32 } |
| PdPartyMemberRecall | 0e6ab0bd | 44 | 36 | ok | 006f8550 | 006f8590 | {PdPartyMemberRecall ws b16 b12 } |
| PdPartyMessage | 1db934f5 | 24 | 13 | ok | 006f7410 | 006f8010 | {PdPartyMessage u32 ws u8 } |
| PdPartySetLeader | 45763db9 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdPartySetLeader u32 } |
| PdPartySetLootMethod | 4623fef9 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdPartySetLootMethod u32 } |
| PdPartySetType | 502e5a2a | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdPartySetType u32 } |
| PdPartyWantedUnregisterByForce | 72041957 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdPartyWantedUnregisterByForce u32 } |
| PdPetSayOneself | 1ea49a12 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PdPetSayOneself b12 } |
| PdPlanetAddHazeCnames | 75a0237e | 28 | 8 | ok | 006f9550 | 006f9570 | {PdPlanetAddHazeCnames n } |
| PdPlanetAreaChangeResult | 24844b46 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdPlanetAreaChangeResult u32 } |
| PdPlanetChangeResult | 1a4ffd19 | 20 | 11 | ok | 006fb980 | 006fb9d0 | {PdPlanetChangeResult u32 u8 u8 u8 } |
| PdPlanetEnter | 093782cc | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PdPlanetEnter u64 } |
| PdPlanetFurniAction | 3ad38bc8 | 28 | 20 | ok | 006f7e60 | 006f3e20 | {PdPlanetFurniAction b16 } |
| PdPlanetGradeUp | 0beeacc6 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdPlanetGradeUp u32 } |
| PdPlanetInvite2 | 620bcfdd | 24 | 16 | ok | 006f78c0 | 006f8a10 | {PdPlanetInvite2 ws u32 u32 } |
| PdPlanetOp | 5bcf372d | 32 | 12 | ok | 006fb7e0 | 006fb810 | {PdPlanetOp u32 n } |
| PdPlanetRemoveHazeCname | 0856eeda | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdPlanetRemoveHazeCname u32 } |
| PdPlanetRepositionReady | 4c44805b | 16 | 8 | ok | 006f95f0 | 00944080 | {PdPlanetRepositionReady ws } |
| PdPortalAppear | 6bf9aa35 | 68 | 43 | ok | 006f67e0 | 006f68b0 | {PdPortalAppear u32 u16 u16 u8 b16 u32 u32 u8 u8 ws } |
| PdPortalEnabled | 67e87f01 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PdPortalEnabled u64 } |
| PdPostUnreadList | 5015f961 | 28 | 8 | ok | 006fa890 | 006fa8b0 | {PdPostUnreadList n } |
| PdPracticeProfession | 23087b4b | 28 | 20 | ok | 006f7e60 | 006f3e20 | {PdPracticeProfession b16 } |
| PdProduceResultNotify | 64f50792 | 24 | 16 | ok | 006f78c0 | 006f8a10 | {PdProduceResultNotify ws u32 u32 } |
| PdQuestShareNotifyAcceptance | 023d3371 | 20 | 10 | ok | 006f7310 | 006f7350 | {PdQuestShareNotifyAcceptance ws u8 u8 } |
| PdQuestShowDialog | 264bc873 | 28 | 20 | ok | 006f7e60 | 006f3e20 | {PdQuestShowDialog b16 } |
| PdQuestUpdateMission | 145517d5 | 32 | 24 | ok | 006f86b0 | 006fb8b0 | {PdQuestUpdateMission b20 } |
| PdReactorAppear | 3d9c03c3 | 80 | 70 | ok | 006f62b0 | 006f6390 | {PdReactorAppear u32 u32 u32 u16 u16 b12 b16 u32 u32 u32 ws n u8 u8 } |
| PdReactorChangeState | 7da07e33 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PdReactorChangeState b12 } |
| PdReactorCreatedNotify | 4e4b3fe3 | 24 | 16 | ok | 006f6140 | 006f6190 | {PdReactorCreatedNotify u32 u32 u16 u16 } |
| PdReactorRemovedNotify | 2d9706bb | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdReactorRemovedNotify u32 } |
| PdReactorSpawn | 6066e26d | 80 | 70 | ok | 006f6490 | 006f64c0 | {PdReactorSpawn u32 u32 u32 u16 u16 b12 b16 u32 u32 u32 ws n u8 u8 b0 } |
| PdRefilledResult | 631309c6 | 752 | 28 | ok | 006f8c40 | 006f8be0 | {PdRefilledResult u32 u32 b15 u8 } |
| PdRejectedHitchVehicle | 60ec4926 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdRejectedHitchVehicle u32 } |
| PdRejectedInviteSubRider | 10ef3ad5 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdRejectedInviteSubRider u32 } |
| PdRepeatUiMessage | 42de1d84 | 20 | 9 | ok | 006f4030 | 006f4060 | {PdRepeatUiMessage u8 ws } |
| PdRequestMonsterCard | 11c3822f | 744 | 24 | ok | 006fca20 | 006febb0 | {PdRequestMonsterCard u32 b15 u8 } |
| PdRestrictedChatByGm | 347542c4 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdRestrictedChatByGm u32 } |
| PdRoomChangeMap | 2b0cd67d | 44 | 36 | ok | 006fd710 | 00a13240 | {PdRoomChangeMap b32 } |
| PdRoomInvite | 0fba99b8 | 40 | 32 | ok | 006fd620 | 006fd670 | {PdRoomInvite u32 ws b16 ws } |
| PdRoomInviteResult | 77321e15 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdRoomInviteResult u32 } |
| PdRoomMasterChanged | 76a5b263 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdRoomMasterChanged u32 } |
| PdRoomMyPlayStateChanged | 1f87ce52 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PdRoomMyPlayStateChanged b12 } |
| PdRoomPlayerChanged | 2c60afc4 | 40 | 27 | ok | 006fd5b0 | 006fd560 | {PdRoomPlayerChanged n ws u8 n u8 u8 n n } |
| PdRoomPlayerEnter | 342d8fe8 | 40 | 27 | ok | 006fd5b0 | 006fd560 | {PdRoomPlayerEnter n ws u8 n u8 u8 n n } |
| PdRoomPlayerLeave | 639cafc7 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PdRoomPlayerLeave u64 } |
| PdRoomPlayerList | 0c619a8e | 32 | 12 | ok | 006fd4f0 | 006fd520 | {PdRoomPlayerList u32 n } |
| PdRoomRecordScore | 4dfc2052 | 48 | 40 | ok | 00a13030 | 00a13050 | {PdRoomRecordScore b36 } |
| PdRoomScore | 30f23563 | 32 | 9 | ok | 006fd780 | 006fd7b0 | {PdRoomScore n u8 } |
| PdSetOxQuizDlg | 67f58c93 | 28 | 20 | ok | 006fd150 | 00944510 | {PdSetOxQuizDlg ws ws u32 u32 } |
| PdSetTradeMoney_Partner | 17715673 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdSetTradeMoney_Partner u32 } |
| PdSetTradeSlot_Partner | 3b6d059d | 56 | 9 | ok | 006f8d40 | 006f8d70 | {PdSetTradeSlot_Partner u32 u8 } |
| PdSkillCast | 26ee8a9c | 776 | 42 | ok | 006f5460 | 006f54d0 | {PdSkillCast b15 u8 u64 u8 b12 u8 } |
| PdSkillIssue | 7c56047c | 28 | 8 | ok | 006f51a0 | 006f51c0 | {PdSkillIssue n } |
| PdSkillSimpleHandlerFail | 559f2a79 | 36 | 13 | ok | 006f5550 | 006f5580 | {PdSkillSimpleHandlerFail u64 u8 } |
| PdStarEmblemRegister | 02beff63 | 744 | 24 | ok | 006fca20 | 006febb0 | {PdStarEmblemRegister u32 b15 u8 } |
| PdStarEmblemTake | 5ae77347 | 744 | 24 | ok | 006fca20 | 006febb0 | {PdStarEmblemTake u32 b15 u8 } |
| PdStatArchive | 28f0725a | 744 | 20 | ok | 006fc9c0 | 006fc9e0 | {PdStatArchive b15 u8 } |
| PdTitleAcquired | 68f5bdb2 | 20 | 9 | ok | 006fbe10 | 006fbe60 | {PdTitleAcquired u8 u32 } |
| PdTitleExpired | 72b323c1 | 28 | 8 | ok | 00944410 | 006fa900 | {PdTitleExpired n } |
| PdTransferChannelError | 3fea44c4 | 36 | 16 | ok | 006fae90 | 006faed0 | {PdTransferChannelError u32 u32 n } |
| PdUiMessage | 13c79e1f | 24 | 16 | ok | 006f3fc0 | 006f40e0 | {PdUiMessage u32 ws ws } |
| PdUiMessage2 | 7c3ee9d3 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PdUiMessage2 b12 } |
| PdUiOpen | 6a224412 | 20 | 12 | ok | 006f42d0 | 006fe380 | {PdUiOpen ws ws } |
| PdUnitActivity_SkillPrecast | 6334b289 | 44 | 21 | ok | 006f7c80 | 006f7cd0 | {PdUnitActivity_SkillPrecast u32 u64 u8 n } |
| PdVehicleAcquired | 00348166 | 20 | 9 | ok | 006fbe10 | 006fbe60 | {PdVehicleAcquired u8 u32 } |
| PdVehicleExpired | 7f04330d | 28 | 8 | ok | 00944410 | 006fa900 | {PdVehicleExpired n } |
| PdVehicleRemoved | 07431d68 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PdVehicleRemoved u32 } |
| PdWhisperBlocked | 7eacee7e | 16 | 8 | ok | 006f95f0 | 00944080 | {PdWhisperBlocked ws } |
| PdWhisperFail | 6393fdac | 16 | 8 | ok | 006f95f0 | 00944080 | {PdWhisperFail ws } |
| PdWorldBuffList | 7696b68f | 44 | 12 | ok | 006fef40 | 006fef70 | {PdWorldBuffList n n } |
| PdZoSay | 4d8e8d42 | 24 | 16 | ok | 006f3fc0 | 006f40e0 | {PdZoSay u32 ws ws } |
| PdZombiePlayerSnapshots | 698d0934 | 28 | 8 | ok | 006fd880 | 006fd8a0 | {PdZombiePlayerSnapshots n } |
| PdZombieResult | 7f3813f7 | 40 | 17 | ok | 006fd8d0 | 006fd920 | {PdZombieResult ws u8 u32 n } |
| PdZoneEffect | 637cbad1 | 32 | 24 | ok | 006f8930 | 006f8980 | {PdZoneEffect u32 ws ws u64 } |
| PdZoneRegisterModified | 31322cac | 20 | 9 | ok | 006fe150 | 00a124e0 | {PdZoneRegisterModified u32 u8 } |
| PhysicsProperty | 0d0b799c | 240 | 4 | ok | 00455820 | 00455820 | {PhysicsProperty } |
| PiAlarmCallRandom | 41e12cf9 | 96 | 40 | ok | 00787d90 | 00787e10 | {PiAlarmCallRandom ws n n u32 u32 u32 u32 u64 } |
| PiAlarmCallSchedule | 1983858d | 96 | 28 | ok | 00788ad0 | 00788b20 | {PiAlarmCallSchedule ws n n ws u64 } |
| PiAttrCapsule | 448f7e43 | 232 | 66 | ok | 007631f0 | 00763370 | {PiAttrCapsule ws n n u32 u32 u32 u8 u32 u8 n n n n n ws u32 n } |
| PiAttrStatExtraGive | 7105afc3 | 64 | 36 | ok | 00768f20 | 0077e2a0 | {PiAttrStatExtraGive ws n n u32 u32 u32 u32 u32 } |
| PiBookOpen | 7c090bac | 48 | 20 | ok | 00761570 | 0077ac00 | {PiBookOpen ws n n u32 } |
| PiBreakableSpawn | 3df9051b | 76 | 48 | ok | 00771180 | 00771220 | {PiBreakableSpawn ws n n u32 u32 u32 u32 u32 u32 u64 } |
| PiBuffAttach | 5c313671 | 56 | 25 | ok | 00767a60 | 00767ac0 | {PiBuffAttach ws n n u32 u32 u8 } |
| PiBuffAttachToAll | 7d9af0b5 | 56 | 25 | ok | 00773d80 | 00773f10 | {PiBuffAttachToAll ws n n u32 ws u8 } |
| PiBuffAttachToStar | 233663be | 56 | 25 | ok | 00773d80 | 00773f10 | {PiBuffAttachToStar ws n n u32 ws u8 } |
| PiBuffAttachToZone | 667cce98 | 56 | 25 | ok | 00773d80 | 00773f10 | {PiBuffAttachToZone ws n n u32 ws u8 } |
| PiBuffCheck | 4a99c4bc | 52 | 24 | ok | 0075cd90 | 00776db0 | {PiBuffCheck ws n n u32 u32 } |
| PiBuffDetach | 23dcc91f | 56 | 26 | ok | 00772760 | 007727d0 | {PiBuffDetach ws n n u32 u32 u8 u8 } |
| PiBuffDetachToZone | 0adb7c46 | 48 | 20 | ok | 00761570 | 0077ac00 | {PiBuffDetachToZone ws n n u32 } |
| PiChaLevelChange | 136968b1 | 60 | 26 | ok | 00777340 | 007773b0 | {PiChaLevelChange ws n n u8 u32 u8 u32 } |
| PiChangeToMonster | 33271776 | 72 | 39 | ok | 00774ac0 | 00774b70 | {PiChangeToMonster ws n n u32 u32 u32 u32 u8 u8 u32 u8 } |
| PiChangeToNone | 685f313c | 52 | 24 | ok | 0075cd90 | 00776db0 | {PiChangeToNone ws n n u32 u32 } |
| PiChangeToNpc | 4615299d | 60 | 32 | ok | 00775be0 | 00775c50 | {PiChangeToNpc ws n n u32 u32 u32 u32 } |
| PiChangeToReactor | 28de16fe | 60 | 32 | ok | 00775be0 | 00775c50 | {PiChangeToReactor ws n n u32 u32 u32 u32 } |
| PiCheckParty | 5a1ffb37 | 48 | 17 | ok | 00784050 | 00783ef0 | {PiCheckParty ws n n u8 } |
| PiCheckPartyLeader | 0ad752e0 | 48 | 17 | ok | 00784050 | 00783ef0 | {PiCheckPartyLeader ws n n u8 } |
| PiComment | 71fd6be6 | 48 | 20 | ok | 007832f0 | 00783330 | {PiComment ws n n ws } |
| PiCustomProcess | 13d16845 | 44 | 16 | ok | 00a30ec0 | 007872c0 | {PiCustomProcess ws n n } |
| PiCutScene | 51f7f923 | 56 | 28 | ok | 00786bd0 | 00786c30 | {PiCutScene ws n n u32 ws ws } |
| PiDungeonCheck | 4715ee27 | 60 | 32 | ok | 0077eda0 | 0077edf0 | {PiDungeonCheck ws n n u64 u64 } |
| PiEquipCheck | 19e6db51 | 48 | 20 | ok | 00761570 | 0077ac00 | {PiEquipCheck ws n n u32 } |
| PiFunEventCall | 13341bf2 | 56 | 25 | ok | 007836f0 | 00783750 | {PiFunEventCall ws n n ws ws u8 } |
| PiFunEventCheck | 17f92774 | 48 | 20 | ok | 007832f0 | 00783330 | {PiFunEventCheck ws n n ws } |
| PiGatherResource | 5dd53b02 | 88 | 36 | ok | 0077ce10 | 0077cec0 | {PiGatherResource ws n n u32 u32 u32 n n } |
| PiGiveDungeonReward | 6eda83bf | 44 | 16 | ok | 00a30ec0 | 007872c0 | {PiGiveDungeonReward ws n n } |
| PiHpMpChange | 65599e14 | 132 | 31 | ok | 00781530 | 007815c0 | {PiHpMpChange ws n n u32 u8 u32 u32 u8 u8 } |
| PiInvokeGameService | 69710b52 | 48 | 20 | ok | 00761570 | 0077ac00 | {PiInvokeGameService ws n n u32 } |
| PiItemCheck | 3247ff3c | 52 | 24 | ok | 0075cd90 | 00776db0 | {PiItemCheck ws n n u32 u32 } |
| PiItemDrop | 4bb3ab3b | 92 | 59 | ok | 0075fa00 | 0075fae0 | {PiItemDrop ws n n u32 u32 u32 u32 u8 n u16 u16 u8 u8 u8 u8 u8 u8 u32 u32 u32 } |
| PiItemGive | 52e0939d | 92 | 54 | ok | 0075e5c0 | 0075e6b0 | {PiItemGive ws n n u32 u32 u32 u32 u8 n u16 u16 u8 u8 u8 u8 u8 u8 u8 u8 u32 u8 } |
| PiItemTake | 2bbdae93 | 56 | 27 | ok | 0075d950 | 0075d9d0 | {PiItemTake ws n n u32 u32 u8 u8 u8 } |
| PiItemWorldDrop | 3d765c35 | 64 | 36 | ok | 00768f20 | 0077e2a0 | {PiItemWorldDrop ws n n u32 u32 u32 u32 u32 } |
| PiJobClassCheck | 16ff18b4 | 60 | 20 | ok | 007879b0 | 007879f0 | {PiJobClassCheck ws n n n } |
| PiLearnProfession | 40e0adc7 | 56 | 28 | ok | 0075b540 | 0077bf90 | {PiLearnProfession ws n n u32 u32 u32 } |
| PiLearnRecipe | 714459f9 | 48 | 20 | ok | 00761570 | 0077ac00 | {PiLearnRecipe ws n n u32 } |
| PiLevelCheck | 7fc5b5bd | 52 | 24 | ok | 0075cd90 | 00776db0 | {PiLevelCheck ws n n u32 u32 } |
| PiLimitedValueCheck | 3a76d438 | 60 | 26 | ok | 007854f0 | 00785560 | {PiLimitedValueCheck ws n n u8 u32 u32 u8 } |
| PiLimitedValueSet | 04d46ad2 | 64 | 33 | ok | 00785f00 | 00785f80 | {PiLimitedValueSet ws n n u8 u32 u32 u32 u32 } |
| PiMinionSpawn | 6f3d998c | 72 | 42 | ok | 00770160 | 00770210 | {PiMinionSpawn ws n n u32 u32 u32 u8 u8 u32 u32 u32 } |
| PiMoneyDrop | 74cf52f6 | 56 | 28 | ok | 0075b540 | 0077bf90 | {PiMoneyDrop ws n n u32 u32 u32 } |
| PiMoneyTake | 54d9564e | 48 | 20 | ok | 00761570 | 0077ac00 | {PiMoneyTake ws n n u32 } |
| PiMonsterAwake | 73d90d24 | 56 | 25 | ok | 00767a60 | 00767ac0 | {PiMonsterAwake ws n n u32 u32 u8 } |
| PiMonsterBuffChange | 24027fe4 | 56 | 25 | ok | 00767a60 | 00767ac0 | {PiMonsterBuffChange ws n n u32 u32 u8 } |
| PiMonsterCheck | 43bbcc07 | 56 | 28 | ok | 0075b540 | 0077bf90 | {PiMonsterCheck ws n n u32 u32 u32 } |
| PiMonsterMaggro | 58904ad2 | 64 | 36 | ok | 00768f20 | 0077e2a0 | {PiMonsterMaggro ws n n u32 u32 u32 u32 u32 } |
| PiMonsterRemove | 723d0e85 | 64 | 33 | ok | 00768300 | 00768380 | {PiMonsterRemove ws n n u32 u32 u32 u32 u8 } |
| PiMonsterSpawn | 74d408fa | 120 | 77 | ok | 00765740 | 00765880 | {PiMonsterSpawn ws n n u32 u32 u32 u8 u32 u8 u32 u32 u64 u32 u8 u32 ws ws ws u8 u32 u8 } |
| PiNotice | 4b543c71 | 68 | 40 | ok | 007847f0 | 00784880 | {PiNotice ws n n ws u32 u32 u32 u32 u32 } |
| PiNpcRemove | 3584212c | 60 | 32 | ok | 00775be0 | 00775c50 | {PiNpcRemove ws n n u32 u32 u32 u32 } |
| PiNpcSpawn | 06dadc93 | 100 | 69 | ok | 0076a150 | 0076a240 | {PiNpcSpawn ws n n u32 u32 u32 u32 u32 u64 ws ws u32 u32 u32 u32 u8 } |
| PiPlanetCheck | 245ad4f7 | 52 | 22 | ok | 0077f890 | 0077f8f0 | {PiPlanetCheck ws n n u32 u8 u8 } |
| PiPlanetCommand | 7d31121a | 72 | 36 | ok | 00780690 | 00780700 | {PiPlanetCommand ws n n u64 u32 u32 u32 } |
| PiPlanetDailyGift | 225b1178 | 52 | 24 | ok | 0075cd90 | 00776db0 | {PiPlanetDailyGift ws n n u32 u32 } |
| PiPortalSpawn | 36885d36 | 72 | 44 | ok | 0076f3f0 | 0076f480 | {PiPortalSpawn ws n n u32 ws u32 u32 u32 u64 } |
| PiProfessionXpGive | 61ea549e | 56 | 28 | ok | 0075b540 | 0077bf90 | {PiProfessionXpGive ws n n u32 u32 u32 } |
| PiQuestAchieve | 38d26788 | 60 | 30 | ok | 0075bc80 | 0075bd00 | {PiQuestAchieve ws n n u32 u32 u32 u8 u8 } |
| PiQuestCheckAchieve | 73a8ea12 | 52 | 24 | ok | 0075cd90 | 00776db0 | {PiQuestCheckAchieve ws n n u32 u32 } |
| PiQuestFilter | 29e0ade1 | 56 | 28 | ok | 0075b540 | 0077bf90 | {PiQuestFilter ws n n u32 u32 u32 } |
| PiQuestReportDialog | 4c3638a5 | 52 | 24 | ok | 0075cd90 | 00776db0 | {PiQuestReportDialog ws n n u32 u32 } |
| PiQuestStartDialog | 68477c41 | 52 | 24 | ok | 0075cd90 | 00776db0 | {PiQuestStartDialog ws n n u32 u32 } |
| PiRandomBuffAttach | 71e64b34 | 64 | 21 | ok | 00782130 | 007821b0 | {PiRandomBuffAttach ws n n u32 u8 } |
| PiRandomEquipmentGive | 2cbd9583 | 92 | 44 | ok | 00764670 | 00764720 | {PiRandomEquipmentGive ws n n u32 u32 u8 n u8 n u16 u16 u8 u8 u8 u8 u8 u8 } |
| PiRandomItemGive | 603a99e0 | 152 | 51 | ok | 00762940 | 007629a0 | {PiRandomItemGive ws n n u32 u32 u32 u8 u32 u8 n n n u8 n } |
| PiRandomMoneyGive | 4b66c5d5 | 60 | 20 | ok | 00764060 | 007640a0 | {PiRandomMoneyGive ws n n n } |
| PiRandomXpGive | 3f1c72c5 | 60 | 20 | ok | 00764320 | 00764360 | {PiRandomXpGive ws n n n } |
| PiRank1GuildCheck | 0bd811a1 | 44 | 16 | ok | 00a30ec0 | 007872c0 | {PiRank1GuildCheck ws n n } |
| PiReactorCall | 710a9a27 | 80 | 52 | ok | 0076d8d0 | 0076d970 | {PiReactorCall ws n n u32 u64 u32 u32 u64 u32 u32 } |
| PiReactorRemove | 0154420d | 60 | 32 | ok | 00775be0 | 00775c50 | {PiReactorRemove ws n n u32 u32 u32 u32 } |
| PiReactorSpawn | 5f0f7372 | 84 | 56 | ok | 0076c5b0 | 0076c670 | {PiReactorSpawn ws n n u32 u32 u32 u32 u64 ws u32 u32 u32 } |
| PiRegionCheck | 3412251b | 52 | 21 | ok | 00765000 | 00765050 | {PiRegionCheck ws n n u32 u8 } |
| PiSay | 78696dd2 | 52 | 24 | ok | 00782ce0 | 00782d30 | {PiSay ws n n u32 ws } |
| PiSkillPointGive | 6927c7a9 | 52 | 24 | ok | 0075cd90 | 00776db0 | {PiSkillPointGive ws n n u32 u32 } |
| PiTriggerEvent | 42bda8fb | 48 | 20 | ok | 00761570 | 0077ac00 | {PiTriggerEvent ws n n u32 } |
| PiUiOpen | 18f8ec97 | 52 | 24 | ok | 0077a650 | 0077a6a0 | {PiUiOpen ws n n ws ws } |
| PiWarpPos | 4bc6c473 | 68 | 37 | ok | 00779720 | 007797a0 | {PiWarpPos ws n n ws u32 ws ws u8 u32 } |
| PiWarpZone | 3b9c7eed | 100 | 50 | ok | 00777eb0 | 00777fc0 | {PiWarpZone ws n n u32 ws u32 ws ws ws ws u8 u8 u32 } |
| PiWorldBuffAttach | 520b4c11 | 56 | 25 | ok | 00767a60 | 00767ac0 | {PiWorldBuffAttach ws n n u32 u32 u8 } |
| PiWorldBuffDetach | 19b6debf | 48 | 20 | ok | 00761570 | 0077ac00 | {PiWorldBuffDetach ws n n u32 } |
| PiZoMoneyDrop | 69a82821 | 60 | 32 | ok | 00775be0 | 00775c50 | {PiZoMoneyDrop ws n n u32 u32 u32 u32 } |
| PiZoneEffect | 6478be56 | 72 | 44 | ok | 0077b0c0 | 0077b150 | {PiZoneEffect ws n n ws ws u32 u32 u32 ws ws } |
| PiZoneFilter | 64f80a1d | 52 | 21 | ok | 00782640 | 00782690 | {PiZoneFilter ws n n u8 u32 } |
| PopupMenu | 69e8cfab | 428 | 4 | ok | 00455820 | 00455820 | {PopupMenu } |
| PqAchvInit | 1f9285c1 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PqAchvInit b0 } |
| PqAchvReceiveReward | 13687221 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqAchvReceiveReward u32 } |
| PqActivateLatentAbility | 1ca3d56a | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqActivateLatentAbility u64 } |
| PqAttendanceReward | 53c01739 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqAttendanceReward u32 } |
| PqAuthLogin | 0ee91300 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PqAuthLogin b12 } |
| PqBingoReceiveReward | 036f5804 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqBingoReceiveReward u32 } |
| PqBingoStamp | 55067395 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PqBingoStamp b12 } |
| PqCavenMove | 3d05c951 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqCavenMove u64 } |
| PqCavenRemove | 56dbc2c4 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqCavenRemove u32 } |
| PqChaCheckName | 30613e38 | 16 | 8 | ok | 006f95f0 | 00944080 | {PqChaCheckName ws } |
| PqChaCreate | 14855ef7 | 76 | 59 | ok | 00a12e40 | 00a12ee0 | {PqChaCreate b32 ws u32 u8 u32 u32 u8 u32 u8 } |
| PqChaDelete | 7f58e066 | 48 | 40 | ok | 00a13030 | 00a13050 | {PqChaDelete b36 } |
| PqChaList | 42dc33b9 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PqChaList b0 } |
| PqChaOut | 2c8fdcf3 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PqChaOut b0 } |
| PqChaRename | 10d49399 | 20 | 12 | ok | 00a130e0 | 006fb3a0 | {PqChaRename u32 ws } |
| PqChaRestore | 0091ce73 | 48 | 40 | ok | 00a13030 | 00a13050 | {PqChaRestore b36 } |
| PqChaSelect | 4be18ef7 | 56 | 48 | ok | 00a125e0 | 00a12600 | {PqChaSelect b44 } |
| PqChaTransport | 0338cd2e | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqChaTransport u64 } |
| PqChangeJobClass | 3f3347cc | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PqChangeJobClass b12 } |
| PqChangeLevelByGm | 2aa1cdb0 | 24 | 16 | ok | 006f78c0 | 006f8a10 | {PqChangeLevelByGm ws u32 u32 } |
| PqChangeQuickSlot | 3b7f7e9a | 24 | 13 | ok | 006f7930 | 006f7970 | {PqChangeQuickSlot u32 u8 n } |
| PqChannelInfo | 0ffc1e90 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqChannelInfo u32 } |
| PqChatChannelMissingMsg | 0ee1db25 | 28 | 17 | ok | 006fcf40 | 006fcf90 | {PqChatChannelMissingMsg u8 n u32 u32 } |
| PqCsCheckCoupon | 3274001d | 16 | 8 | ok | 00944300 | 00944250 | {PqCsCheckCoupon n } |
| PqCsCheckGiftTarget | 2f14de78 | 16 | 8 | ok | 006f95f0 | 00944080 | {PqCsCheckGiftTarget ws } |
| PqCsCheckProducts | 6f362f3b | 32 | 24 | ok | 006f86b0 | 006fb8b0 | {PqCsCheckProducts b20 } |
| PqCsGetBalance | 0e752f97 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PqCsGetBalance b0 } |
| PqCsGetInventory | 73747717 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PqCsGetInventory b0 } |
| PqCsItemSwapWithEp | 213a66a8 | 28 | 8 | ok | 00944410 | 006fa900 | {PqCsItemSwapWithEp n } |
| PqCsPickUpOnce | 4fbea06e | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqCsPickUpOnce u64 } |
| PqCsPurchaseGift | 1f646d42 | 40 | 20 | ok | 009441a0 | 009441f0 | {PqCsPurchaseGift u32 ws ws n } |
| PqCsPurchaseItem | 01dbb905 | 28 | 8 | ok | 00943f70 | 00943ed0 | {PqCsPurchaseItem n } |
| PqCsPurchaseItemByEp | 25bccaa7 | 28 | 8 | ok | 00943f70 | 00943ed0 | {PqCsPurchaseItemByEp n } |
| PqCsRefund | 269f3a29 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqCsRefund u64 } |
| PqCsUseCoupon | 4b68da1c | 16 | 8 | ok | 00944300 | 00944250 | {PqCsUseCoupon n } |
| PqDecomposeItem | 312ba7c3 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqDecomposeItem u32 } |
| PqDecomposeMagicStone | 51d83f48 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqDecomposeMagicStone u32 } |
| PqDecomposeOverlayItem | 7eb9d0b3 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqDecomposeOverlayItem u32 } |
| PqDtEvent | 55624d29 | 28 | 20 | ok | 006f7e60 | 006f3e20 | {PqDtEvent b16 } |
| PqEcho | 24b2af86 | 20 | 12 | ok | 006f6bf0 | 00af98f0 | {PqEcho n u32 } |
| PqEnchantItem | 62b73c0b | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqEnchantItem u64 } |
| PqEnhanceItem | 7e2873a0 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PqEnhanceItem b12 } |
| PqEnhanceMonsterCard | 6f7a84bd | 32 | 12 | ok | 006fea80 | 006feab0 | {PqEnhanceMonsterCard u32 n } |
| PqEnhanceScroll | 1332f4ba | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqEnhanceScroll u64 } |
| PqEsaleItemOperation | 4c0759a9 | 72 | 18 | ok | 006fab80 | 006fabd0 | {PqEsaleItemOperation u64 u8 u32 u8 } |
| PqEsaleLatestPrice | 274c60b7 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PqEsaleLatestPrice b12 } |
| PqEsaleQueryMySales | 3bc9ea03 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PqEsaleQueryMySales b0 } |
| PqEsaleRegister | 692d006e | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqEsaleRegister u64 } |
| PqEsaleSearch | 2245abf3 | 52 | 39 | ok | 006fa990 | 006fa9b0 | {PqEsaleSearch u32 n n u8 u8 u8 u32 ws u32 u8 u8 n u8 u8 } |
| PqExchangeItem | 0d6a1897 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqExchangeItem u32 } |
| PqFeJumpUpRewardAccept | 0679a360 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PqFeJumpUpRewardAccept b0 } |
| PqFeRecommendSet | 19ea1166 | 16 | 8 | ok | 006f95f0 | 00944080 | {PqFeRecommendSet ws } |
| PqFeReturnUserReward | 0d51fdaa | 12 | 4 | ok | 006f8e20 | 006f8650 | {PqFeReturnUserReward b0 } |
| PqFeTimeSaleRemainAll | 2b531ce1 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqFeTimeSaleRemainAll u32 } |
| PqFlagShopPurchase | 08e04f64 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqFlagShopPurchase u64 } |
| PqGemAttach | 170fa253 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqGemAttach u64 } |
| PqGemDetach | 5ebb3501 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqGemDetach u64 } |
| PqGemSocketExtend | 76c4e97b | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqGemSocketExtend u64 } |
| PqGetRoomReward | 1e14663f | 12 | 4 | ok | 006f8e20 | 006f8650 | {PqGetRoomReward b0 } |
| PqGetSpecialDungeonReward | 02c1cec5 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PqGetSpecialDungeonReward b0 } |
| PqGsxsData | 7caeb492 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PqGsxsData b0 } |
| PqGuildApplyConfirm | 5e5b95c4 | 28 | 14 | ok | 006fb470 | 006fb4f0 | {PqGuildApplyConfirm u32 u32 u8 u8 } |
| PqGuildApplyList | 339ed59a | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqGuildApplyList u32 } |
| PqGuildApplyMember | 5a33ab96 | 20 | 12 | ok | 00a130e0 | 006fb3a0 | {PqGuildApplyMember u32 ws } |
| PqGuildFightCurServerTime | 4dbfb572 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PqGuildFightCurServerTime b0 } |
| PqGuildFightList | 29d1ecdc | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqGuildFightList u32 } |
| PqGuildFightReward | 1a7c432d | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqGuildFightReward u32 } |
| PqGuildLevelUp | 48dfa4ad | 12 | 4 | ok | 006f8e20 | 006f8650 | {PqGuildLevelUp b0 } |
| PqGuildSearch | 14c7ccfa | 56 | 40 | ok | 006fb690 | 006fb6b0 | {PqGuildSearch ws ws u8 n n n n u32 u8 u8 n u8 } |
| PqHatcheryEmpty | 20ba55a0 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PqHatcheryEmpty b12 } |
| PqHatcheryFood | 469ce08b | 32 | 24 | ok | 006f86b0 | 006fb8b0 | {PqHatcheryFood b20 } |
| PqHatcheryGetPet | 18bded36 | 32 | 16 | ok | 006fedc0 | 006fedf0 | {PqHatcheryGetPet u64 ws } |
| PqHitchVehicle | 226ee315 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqHitchVehicle u32 } |
| PqHsSvr | 61611783 | 16 | 5 | ok | 006fc120 | 006fc1c0 | {PqHsSvr u8 } |
| PqIncreaseSafety | 12fc9815 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqIncreaseSafety u64 } |
| PqInvenDeposit | 3b36b325 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PqInvenDeposit b12 } |
| PqInvenItemLock | 721028d7 | 32 | 24 | ok | 006f86b0 | 006fb8b0 | {PqInvenItemLock b20 } |
| PqInvenMove | 7786440a | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PqInvenMove b12 } |
| PqInvenRemove | 3fd870fd | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqInvenRemove u64 } |
| PqInvenSort | 0eab2797 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PqInvenSort b12 } |
| PqInvenUnsealCashItem | 61c823d5 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PqInvenUnsealCashItem b12 } |
| PqInvenUse | 4cea000e | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqInvenUse u32 } |
| PqInvenUseAttrCapsule | 07cf440e | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqInvenUseAttrCapsule u64 } |
| PqInvenWithdraw | 00473963 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PqInvenWithdraw b12 } |
| PqInviteSubRider | 7e65cd44 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqInviteSubRider u32 } |
| PqInviteTrade | 5564edda | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqInviteTrade u32 } |
| PqItemGet | 5038abc2 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqItemGet u32 } |
| PqItemIdentify | 047f6780 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqItemIdentify u64 } |
| PqItemUnidentify | 74d858b9 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqItemUnidentify u64 } |
| PqKeyAuthRequest | 258008e9 | 16 | 8 | ok | 006f95f0 | 00944080 | {PqKeyAuthRequest ws } |
| PqLearnProfession | 2e044bbf | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PqLearnProfession b12 } |
| PqLearnRecipe | 5a20eff1 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqLearnRecipe u64 } |
| PqLogin | 40c38368 | 40 | 32 | ok | 00a11cd0 | 00a11d40 | {PqLogin u32 ws ws u64 u32 u32 } |
| PqLoginBot | 4602a59f | 44 | 36 | ok | 006fd710 | 00a13240 | {PqLoginBot b32 } |
| PqMagicStoneAttach | 6e7dde7e | 32 | 12 | ok | 006fc510 | 006fc540 | {PqMagicStoneAttach u32 n } |
| PqMagicStoneMove | 05efce2a | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PqMagicStoneMove b12 } |
| PqMagicStoneUpgrade | 1513c823 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqMagicStoneUpgrade u32 } |
| PqMonsterCardBookOpen | 6953d19c | 12 | 4 | ok | 006f8e20 | 006f8650 | {PqMonsterCardBookOpen b0 } |
| PqMonsterCardBookOpenDeckSlot | 3d0d8e23 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqMonsterCardBookOpenDeckSlot u32 } |
| PqOverlayExtender | 24eb5256 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqOverlayExtender u64 } |
| PqPartyWantedGetItems | 146f1cbe | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqPartyWantedGetItems u64 } |
| PqPartyWantedRegister | 4c50c5b7 | 24 | 12 | ok | 006f82b0 | 006f8310 | {PqPartyWantedRegister u8 u8 u8 ws u8 } |
| PqPartyWantedUnregister | 40e236f0 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PqPartyWantedUnregister b0 } |
| PqPetAbilityReset | 041c58e3 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqPetAbilityReset u64 } |
| PqPetCompose | 228ff8f4 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqPetCompose u64 } |
| PqPetDelete | 33a224c9 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqPetDelete u32 } |
| PqPetEggToHatchery | 23fc1fee | 32 | 24 | ok | 006f86b0 | 006fb8b0 | {PqPetEggToHatchery b20 } |
| PqPetExpandMyPets | 4f16d098 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqPetExpandMyPets u32 } |
| PqPetFeed | 51e1139c | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqPetFeed u64 } |
| PqPetFeedItemSet | 3a1f0d93 | 28 | 8 | ok | 00944410 | 006fa900 | {PqPetFeedItemSet n } |
| PqPetPlayWith | 37811e78 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqPetPlayWith u32 } |
| PqPetPresentGet | 7bf94c99 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqPetPresentGet u32 } |
| PqPetProduce | 21ae8762 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqPetProduce u64 } |
| PqPetRepresentativeSet | 4f57e3a7 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqPetRepresentativeSet u32 } |
| PqPetSummon | 7174131f | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqPetSummon u32 } |
| PqPetUnsummon | 1425fbd8 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqPetUnsummon u32 } |
| PqPetWake | 66e2b3c2 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqPetWake u64 } |
| PqPlanetAreaCommand | 6f61e2a5 | 32 | 24 | ok | 006f86b0 | 006fb8b0 | {PqPlanetAreaCommand b20 } |
| PqPlanetBoardDelete | 5fe51ed8 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqPlanetBoardDelete u64 } |
| PqPlanetBoardLoad | 012363b3 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqPlanetBoardLoad u32 } |
| PqPlanetBoardPost | 3b50ab2d | 28 | 18 | ok | 006f9350 | 006f93b0 | {PqPlanetBoardPost u32 u32 ws u8 u8 } |
| PqPlanetChangeFlag | 34ca05b5 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqPlanetChangeFlag u32 } |
| PqPlanetCreate | 51daea75 | 20 | 11 | ok | 006f8ed0 | 006f8f20 | {PqPlanetCreate ws u8 u8 u8 } |
| PqPlanetDeployingFurniRecall | 3c314e2d | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqPlanetDeployingFurniRecall u32 } |
| PqPlanetFurniAdd | 6679969c | 36 | 28 | ok | 006fb860 | 006f7d50 | {PqPlanetFurniAdd b24 } |
| PqPlanetFurniBatchRecall | 17c1bd06 | 28 | 8 | ok | 006fb900 | 006fb920 | {PqPlanetFurniBatchRecall n } |
| PqPlanetGetRanking | 44c9ff99 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqPlanetGetRanking u64 } |
| PqPlanetGiveHeartSticker | 6e879181 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PqPlanetGiveHeartSticker b0 } |
| PqPlanetInvite1 | 328d9a0f | 16 | 8 | ok | 006f95f0 | 00944080 | {PqPlanetInvite1 ws } |
| PqPlanetLeave | 630d165e | 12 | 4 | ok | 006f8e20 | 006f8650 | {PqPlanetLeave b0 } |
| PqPlanetLevelUp | 2f6337a6 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PqPlanetLevelUp b0 } |
| PqPlanetMemberAdd | 7116494e | 16 | 8 | ok | 006f95f0 | 00944080 | {PqPlanetMemberAdd ws } |
| PqPlanetMemberRemove | 74bf1277 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqPlanetMemberRemove u32 } |
| PqPlanetReposition | 7859e855 | 16 | 8 | ok | 006f95f0 | 00944080 | {PqPlanetReposition ws } |
| PqPostDiscard | 0dcacdfd | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqPostDiscard u32 } |
| PqPostDiscardAll | 7a894a84 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PqPostDiscardAll b0 } |
| PqPostGetAllAttachments | 5c4887a4 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqPostGetAllAttachments u32 } |
| PqPostGetAttachedItem | 4c63f8ec | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqPostGetAttachedItem u32 } |
| PqPostGetAttachedMoney | 70fc3467 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqPostGetAttachedMoney u32 } |
| PqPostRead | 41f556d7 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqPostRead u32 } |
| PqPostSend | 70892ac9 | 44 | 24 | ok | 006fa7d0 | 006fa820 | {PqPostSend ws ws ws u32 n } |
| PqProduceFromRecipe | 65fd14f7 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqProduceFromRecipe u32 } |
| PqQueryDungeonRanking | 114bf603 | 28 | 20 | ok | 006f7e60 | 006f3e20 | {PqQueryDungeonRanking b16 } |
| PqQueryDungeonRankingFirstTime | 39f4935a | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PqQueryDungeonRankingFirstTime b12 } |
| PqQueryDungeonStatus | 2eaa4685 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqQueryDungeonStatus u32 } |
| PqQueryRoomList | 5d0f8060 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqQueryRoomList u64 } |
| PqQuestAccept | 623fe709 | 20 | 12 | ok | 00a130e0 | 006fb3a0 | {PqQuestAccept u32 ws } |
| PqQuestCancel | 0583c1fb | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqQuestCancel u32 } |
| PqQuestReport | 44d24f75 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PqQuestReport b12 } |
| PqQuestShare | 2d45ca1e | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqQuestShare u32 } |
| PqReactorTrigger | 5d528857 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PqReactorTrigger b12 } |
| PqRepair | 701bc1ee | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqRepair u64 } |
| PqRequestFunEventList | 20816787 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqRequestFunEventList u32 } |
| PqResetIndun | 5309b76a | 16 | 8 | ok | 006f6ba0 | 006f6bc0 | {PqResetIndun n } |
| PqSafePinChange | 06b0a797 | 76 | 68 | ok | 006f71f0 | 00a13340 | {PqSafePinChange b64 } |
| PqSafePinCheck | 55a5a7a1 | 44 | 36 | ok | 006fd710 | 00a13240 | {PqSafePinCheck b32 } |
| PqSafePinInit | 4b906dd7 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PqSafePinInit b0 } |
| PqSafePinRegister | 2837220a | 44 | 36 | ok | 006fd710 | 00a13240 | {PqSafePinRegister b32 } |
| PqSafePinUnregister | 003999c3 | 44 | 36 | ok | 006fd710 | 00a13240 | {PqSafePinUnregister b32 } |
| PqSchoolSkillLearn | 27bc0268 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqSchoolSkillLearn u32 } |
| PqSetTradeMoney | 773bf5dd | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqSetTradeMoney u32 } |
| PqSetTradeSlot | 6f2c27e1 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PqSetTradeSlot b12 } |
| PqShopBuy | 543b4c8f | 32 | 24 | ok | 006f86b0 | 006fb8b0 | {PqShopBuy b20 } |
| PqShopRebuy | 653a91dc | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqShopRebuy u32 } |
| PqShopSell | 162cb909 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PqShopSell u64 } |
| PqShowChaInfo | 1eb7996c | 16 | 8 | ok | 006f95f0 | 00944080 | {PqShowChaInfo ws } |
| PqShowChaInfoToTarget | 2ed3b158 | 16 | 8 | ok | 006f95f0 | 00944080 | {PqShowChaInfoToTarget ws } |
| PqStarEmblemRanking | 1ecc0509 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqStarEmblemRanking u32 } |
| PqSwapQuickSlot | 12e2c117 | 36 | 22 | ok | 006f7a70 | 006f7ae0 | {PqSwapQuickSlot u32 u8 n u32 u8 n } |
| PqSyncDateTime | 6c388fd7 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PqSyncDateTime b0 } |
| PqSyncTick | 764f67d9 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqSyncTick u32 } |
| PqUnbindItem | 4aad1eaa | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqUnbindItem u32 } |
| PqUnlearnProfession | 77dfe4c6 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqUnlearnProfession u32 } |
| PqUserPin2Change | 5117f399 | 76 | 68 | ok | 006f71f0 | 00a13340 | {PqUserPin2Change b64 } |
| PqUserPin2Check | 1da13b1f | 44 | 36 | ok | 006fd710 | 00a13240 | {PqUserPin2Check b32 } |
| PqUserPin2Init | 0d021ad9 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PqUserPin2Init b0 } |
| PqUserPin2Register | 1cb48d0c | 44 | 36 | ok | 006fd710 | 00a13240 | {PqUserPin2Register b32 } |
| PqUserPin2Unregister | 37ada3c5 | 44 | 36 | ok | 006fd710 | 00a13240 | {PqUserPin2Unregister b32 } |
| PqWarpPointGetByCname | 238adac8 | 20 | 12 | ok | 006fdbc0 | 006fdbf0 | {PqWarpPointGetByCname ws u32 } |
| PqWayPoint | 402ffa42 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqWayPoint u32 } |
| PqWhoIs | 6a0c5767 | 16 | 8 | ok | 006f95f0 | 00944080 | {PqWhoIs ws } |
| PqWorldLeave | 05a04686 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PqWorldLeave b0 } |
| PqWorldList | 0fd1640f | 12 | 4 | ok | 006f8e20 | 006f8650 | {PqWorldList b0 } |
| PqWorldMoveIn | 2ef383e7 | 20 | 9 | ok | 006fe150 | 00a124e0 | {PqWorldMoveIn u32 u8 } |
| PqWorldSelect | 3b97f44d | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PqWorldSelect u32 } |
| PrAchvInit | 72ac43c2 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PrAchvInit b0 } |
| PrAchvReceiveReward | 0e10f660 | 752 | 28 | ok | 006f8c40 | 006f8be0 | {PrAchvReceiveReward u32 u32 b15 u8 } |
| PrActivateLatentAbility | 0773baa9 | 744 | 24 | ok | 006fca20 | 006febb0 | {PrActivateLatentAbility u32 b15 u8 } |
| PrAttendanceReward | 22f7933a | 744 | 24 | ok | 006fca20 | 006febb0 | {PrAttendanceReward u32 b15 u8 } |
| PrAuthLogin | 403fd53f | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PrAuthLogin b12 } |
| PrBingoReceiveReward | 3726e385 | 760 | 36 | ok | 006fde70 | 006fded0 | {PrBingoReceiveReward u32 u32 b15 u8 n n } |
| PrBingoStamp | 3b9f4116 | 760 | 33 | ok | 006fdd90 | 006fddf0 | {PrBingoStamp u32 u32 u8 b15 u8 u32 } |
| PrCavenMove | 6e5c8b90 | 744 | 24 | ok | 006fca20 | 006febb0 | {PrCavenMove u32 b15 u8 } |
| PrCavenRemove | 63f75583 | 744 | 24 | ok | 006fca20 | 006febb0 | {PrCavenRemove u32 b15 u8 } |
| PrChaCheckName | 7ce95b39 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PrChaCheckName u32 } |
| PrChaCreate | 45dc2136 | 1264 | 79 | ok | 00a12f90 | 00a12fc0 | {PrChaCreate u32 n u16 ws u16 u16 u8 u16 u16 u8 u8 n b16 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 } |
| PrChaDelete | 30afa2a5 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PrChaDelete u64 } |
| PrChaList | 65ede578 | 32 | 12 | ok | 00a12560 | 00a12590 | {PrChaList u32 n } |
| PrChaOut | 02bacb74 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PrChaOut u32 } |
| PrChaRename | 422b55d8 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PrChaRename u32 } |
| PrChaRestore | 672a9bf4 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PrChaRestore u32 } |
| PrChaSelect | 7d385136 | 3576 | 2790 | ok | 00a12630 | 00a12a60 | {PrChaSelect u32 b15 u8 u16 ws u32 u8 n n u32 u32 n n n n n n n n n n n n n n n n n n n n n n u16 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 |
| PrChaTransport | 4fc0ea2f | 744 | 24 | ok | 006fca20 | 006febb0 | {PrChaTransport u32 b15 u8 } |
| PrChangeJobClass | 0ffaf44d | 744 | 21 | ok | 006f6e80 | 006f7880 | {PrChangeJobClass u8 b15 u8 } |
| PrChangeLevelByGm | 3846416f | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PrChangeLevelByGm u32 } |
| PrChangeQuickSlot | 4923f259 | 28 | 14 | ok | 006f79c0 | 006f7a10 | {PrChangeQuickSlot u8 u32 u8 n } |
| PrChannelInfo | 1d17b14f | 32 | 12 | ok | 006fae10 | 006fae40 | {PrChannelInfo u32 n } |
| PrChatChannelMissingMsg | 79b1c064 | 40 | 17 | ok | 006fcff0 | 006fd040 | {PrChatChannelMissingMsg u8 n u32 n } |
| PrCsCheckCoupon | 24f4235c | 32 | 12 | ok | 00944280 | 009442b0 | {PrCsCheckCoupon u32 n } |
| PrCsCheckGiftTarget | 29bd62b7 | 28 | 20 | ok | 009440b0 | 00944120 | {PrCsCheckGiftTarget u32 ws u32 u8 u8 u16 } |
| PrCsCheckProducts | 7cdaa2fa | 32 | 24 | ok | 006f86b0 | 006fb8b0 | {PrCsCheckProducts b20 } |
| PrCsGetBalance | 5afd4c98 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PrCsGetBalance b12 } |
| PrCsGetInventory | 443c2398 | 32 | 12 | ok | 00944350 | 00944380 | {PrCsGetInventory u32 n } |
| PrCsItemSwapWithEp | 7071e2a9 | 752 | 28 | ok | 00944440 | 00944480 | {PrCsItemSwapWithEp u32 b15 u8 u32 } |
| PrCsPickUpOnce | 1c46bd6f | 752 | 28 | ok | 006f8c40 | 006f8be0 | {PrCsPickUpOnce u32 u32 b15 u8 } |
| PrCsPurchaseGift | 702c19c3 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PrCsPurchaseGift u32 } |
| PrCsPurchaseItem | 52a36586 | 32 | 12 | ok | 00943f00 | 00943f30 | {PrCsPurchaseItem n u32 } |
| PrCsPurchaseItemByEp | 59745628 | 768 | 32 | ok | 00943fa0 | 00943ff0 | {PrCsPurchaseItemByEp n u32 b15 u8 u32 } |
| PrCsRefund | 79b8f82a | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PrCsRefund u32 } |
| PrCsUseCoupon | 58846cdb | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PrCsUseCoupon u32 } |
| PrDecomposeItem | 23abcb02 | 744 | 24 | ok | 006fca20 | 006febb0 | {PrDecomposeItem u32 b15 u8 } |
| PrDecomposeMagicStone | 17849407 | 784 | 25 | ok | 006f7580 | 006f75c0 | {PrDecomposeMagicStone u32 u8 b15 u8 } |
| PrDecomposeOverlayItem | 78e1abb4 | 744 | 24 | ok | 006fca20 | 006febb0 | {PrDecomposeOverlayItem u32 b15 u8 } |
| PrDtEvent | 7873fee8 | 768 | 48 | ok | 006fdc50 | 006fdce0 | {PrDtEvent u32 u32 u32 u32 u32 b15 u8 ws u32 } |
| PrEcho | 689f0e87 | 24 | 16 | ok | 00af9930 | 00af9960 | {PrEcho n u64 } |
| PrEnchantItem | 6fd2ceca | 744 | 24 | ok | 006fca20 | 006febb0 | {PrEnchantItem u32 b15 u8 } |
| PrEnhanceItem | 0b44065f | 752 | 28 | ok | 006f8c40 | 006f8be0 | {PrEnhanceItem u32 u32 b15 u8 } |
| PrEnhanceMonsterCard | 2332103e | 752 | 25 | ok | 006fbc10 | 006feaf0 | {PrEnhanceMonsterCard u32 u8 b15 u8 } |
| PrEnhanceScroll | 05b317f9 | 752 | 28 | ok | 006f8c40 | 006f8be0 | {PrEnhanceScroll u32 u32 b15 u8 } |
| PrEsaleItemOperation | 7fbee52a | 752 | 32 | ok | 006fac30 | 006fac70 | {PrEsaleItemOperation u32 u64 b15 u8 } |
| PrEsaleLatestPrice | 7683dcb8 | 28 | 20 | ok | 006f7e60 | 006f3e20 | {PrEsaleLatestPrice b16 } |
| PrEsaleQueryMySales | 36726e42 | 28 | 8 | ok | 006face0 | 006fad00 | {PrEsaleQueryMySales n } |
| PrEsaleRegister | 5bad23ad | 752 | 25 | ok | 006faaa0 | 006fab10 | {PrEsaleRegister u32 u8 b15 u8 } |
| PrEsaleSearch | 2f613eb2 | 40 | 17 | ok | 006fa9e0 | 006faa30 | {PrEsaleSearch u8 u32 u32 n } |
| PrExchangeItem | 59f23598 | 744 | 24 | ok | 006fca20 | 006febb0 | {PrExchangeItem u32 b15 u8 } |
| PrFeJumpUpRewardAccept | 00a17e61 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PrFeJumpUpRewardAccept u32 } |
| PrFeRecommendSet | 6ab1bde7 | 744 | 24 | ok | 006fca20 | 006febb0 | {PrFeRecommendSet u32 b15 u8 } |
| PrFeReturnUserReward | 4109892b | 12 | 4 | ok | 006f8e20 | 006f8650 | {PrFeReturnUserReward b0 } |
| PrFeTimeSaleRemainAll | 70ff71a0 | 32 | 12 | ok | 006fe8e0 | 006fe910 | {PrFeTimeSaleRemainAll u32 n } |
| PrFlagShopPurchase | 5817cb65 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PrFlagShopPurchase u32 } |
| PrGemAttach | 48666492 | 744 | 24 | ok | 006fca20 | 006febb0 | {PrGemAttach u32 b15 u8 } |
| PrGemDetach | 1011f740 | 744 | 24 | ok | 006fca20 | 006febb0 | {PrGemDetach u32 b15 u8 } |
| PrGemSocketExtend | 04695d3a | 744 | 24 | ok | 006fca20 | 006febb0 | {PrGemSocketExtend u32 b15 u8 } |
| PrGetRoomReward | 1094897e | 744 | 24 | ok | 006fca20 | 006febb0 | {PrGetRoomReward u32 b15 u8 } |
| PrGetSpecialDungeonReward | 58f50484 | 744 | 24 | ok | 006fca20 | 006febb0 | {PrGetSpecialDungeonReward u32 b15 u8 } |
| PrGsxsData | 4fc87293 | 28 | 8 | ok | 00a121a0 | 00a121c0 | {PrGsxsData n } |
| PrGuildApplyConfirm | 59041a03 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PrGuildApplyConfirm u64 } |
| PrGuildApplyList | 0466821b | 32 | 12 | ok | 006fb400 | 006fb430 | {PrGuildApplyList u32 n } |
| PrGuildApplyMember | 296b2797 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PrGuildApplyMember u32 } |
| PrGuildFightCurServerTime | 23f2eb31 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PrGuildFightCurServerTime u32 } |
| PrGuildFightList | 7a99995d | 36 | 16 | ok | 006fb5e0 | 006fb620 | {PrGuildFightList u32 u32 n } |
| PrGuildLevelUp | 1567c1ae | 744 | 24 | ok | 006fca20 | 006febb0 | {PrGuildLevelUp u32 b15 u8 } |
| PrGuildSearch | 21e35fb9 | 40 | 17 | ok | 006fb6e0 | 006fb730 | {PrGuildSearch u8 u32 u32 n } |
| PrHatcheryEmpty | 133a78df | 744 | 24 | ok | 006fca20 | 006febb0 | {PrHatcheryEmpty u32 b15 u8 } |
| PrHatcheryFood | 1324fd8c | 744 | 24 | ok | 006fca20 | 006febb0 | {PrHatcheryFood u32 b15 u8 } |
| PrHatcheryGetPet | 698599b7 | 744 | 24 | ok | 006fca20 | 006febb0 | {PrHatcheryGetPet u32 b15 u8 } |
| PrHitchVehicle | 6ef70016 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PrHitchVehicle u64 } |
| PrHsSvr | 778d78c2 | 16 | 5 | ok | 006fc120 | 006fc1c0 | {PrHsSvr u8 } |
| PrIncreaseSafety | 63c44496 | 752 | 28 | ok | 006f8c40 | 006f8be0 | {PrIncreaseSafety u32 u32 b15 u8 } |
| PrInvenDeposit | 07bed026 | 744 | 24 | ok | 006fca20 | 006febb0 | {PrInvenDeposit u32 b15 u8 } |
| PrInvenItemLock | 64904c16 | 744 | 24 | ok | 006fca20 | 006febb0 | {PrInvenItemLock u32 b15 u8 } |
| PrInvenMove | 28dd0649 | 744 | 24 | ok | 006fca20 | 006febb0 | {PrInvenMove u32 b15 u8 } |
| PrInvenRemove | 4cf403bc | 744 | 21 | ok | 006f6e80 | 006f7880 | {PrInvenRemove u8 b15 u8 } |
| PrInvenSort | 4001e9d6 | 768 | 36 | ok | 006f6ff0 | 006f7050 | {PrInvenSort u32 b15 u8 n u32 u32 } |
| PrInvenUnsealCashItem | 27747894 | 760 | 36 | ok | 006fbd50 | 006fbda0 | {PrInvenUnsealCashItem u32 u32 u64 b15 u8 } |
| PrInvenUse | 2003be0f | 768 | 26 | ok | 006f6ef0 | 006f6f40 | {PrInvenUse u8 u32 u8 b15 u8 } |
| PrInvenUseAttrCapsule | 4d7b98cd | 792 | 29 | ok | 006fbc90 | 006fbce0 | {PrInvenUseAttrCapsule u32 u32 u8 b15 u8 } |
| PrInvenWithdraw | 72c75ca2 | 744 | 24 | ok | 006fca20 | 006febb0 | {PrInvenWithdraw u32 b15 u8 } |
| PrInviteSubRider | 4f2d79c5 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PrInviteSubRider u64 } |
| PrInviteTrade | 62808099 | 20 | 12 | ok | 00a130e0 | 006fb3a0 | {PrInviteTrade u32 ws } |
| PrItemGet | 734a5d81 | 80 | 26 | ok | 006f5af0 | 006f5a60 | {PrItemGet u32 u32 u32 u32 u8 u32 u8 } |
| PrItemIdentify | 51078481 | 752 | 26 | ok | 006fc340 | 006fc390 | {PrItemIdentify u8 u8 u32 b15 u8 } |
| PrItemUnidentify | 45a0053a | 752 | 25 | ok | 006fc400 | 006fc440 | {PrItemUnidentify u8 u32 b15 u8 } |
| PrKeyAuthRequest | 7647b56a | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PrKeyAuthRequest u32 } |
| PrLearnProfession | 3ba8bf7e | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PrLearnProfession b12 } |
| PrLearnRecipe | 673c82b0 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PrLearnRecipe u64 } |
| PrLogin | 56efe4a7 | 308 | 133 | ok | 00a11dc0 | 00a11ec0 | {PrLogin u32 u32 u16 u32 u32 ws u8 u16 u8 u32 u8 u32 u8 u8 n n n n n n n n n n n n u8 u8 u8 u8 u8 u8 u8 u8 u8 n n n n n u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u32 } |
| PrLoginBot | 191c63a0 | 872 | 311 | ok | 00a11ff0 | 00a12070 | {PrLoginBot u32 u32 ws ws u32 u8 n n n n n n n n n n n n n n n n n n n n n n u16 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u8 u |
| PrMagicStoneAttach | 3db55a7f | 744 | 24 | ok | 006fca20 | 006febb0 | {PrMagicStoneAttach u32 b15 u8 } |
| PrMagicStoneMove | 56b77aab | 744 | 24 | ok | 006fca20 | 006febb0 | {PrMagicStoneMove u32 b15 u8 } |
| PrMagicStoneUpgrade | 0fbc4c62 | 752 | 32 | ok | 006fe760 | 006fe7b0 | {PrMagicStoneUpgrade u32 u32 u32 b15 u8 } |
| PrMonsterCardBookOpen | 2f00265b | 744 | 24 | ok | 006fca20 | 006febb0 | {PrMonsterCardBookOpen u32 b15 u8 } |
| PrMonsterCardBookOpenDeckSlot | 1d46a4e2 | 744 | 24 | ok | 006fca20 | 006febb0 | {PrMonsterCardBookOpenDeckSlot u32 b15 u8 } |
| PrOverlayExtender | 328fc615 | 744 | 24 | ok | 006fca20 | 006febb0 | {PrOverlayExtender u32 b15 u8 } |
| PrPartyWantedGetItems | 5a1b717d | 28 | 17 | ok | 006f83d0 | 006f84a0 | {PrPartyWantedGetItems u32 u32 u32 u8 } |
| PrPartyWantedRegister | 11fd1a76 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PrPartyWantedRegister u32 } |
| PrPartyWantedUnregister | 2bb21c2f | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PrPartyWantedUnregister u32 } |
| PrPetAbilityReset | 11c0cca2 | 744 | 24 | ok | 006fca20 | 006febb0 | {PrPetAbilityReset u32 b15 u8 } |
| PrPetCompose | 0928c675 | 760 | 33 | ok | 006fec20 | 006fec90 | {PrPetCompose u32 b15 u8 u8 u32 u32 } |
| PrPetDelete | 64f8e708 | 744 | 24 | ok | 006fca20 | 006febb0 | {PrPetDelete u32 b15 u8 } |
| PrPetEggToHatchery | 73339bef | 744 | 24 | ok | 006fca20 | 006febb0 | {PrPetEggToHatchery u32 b15 u8 } |
| PrPetExpandMyPets | 5cbb4457 | 744 | 24 | ok | 006fca20 | 006febb0 | {PrPetExpandMyPets u32 b15 u8 } |
| PrPetFeed | 74f2c55b | 744 | 24 | ok | 006fca20 | 006febb0 | {PrPetFeed u32 b15 u8 } |
| PrPetFeedItemSet | 0ae6ba14 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PrPetFeedItemSet u32 } |
| PrPetPlayWith | 449cb137 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PrPetPlayWith u64 } |
| PrPetPresentGet | 6e796fd8 | 744 | 24 | ok | 006fca20 | 006febb0 | {PrPetPresentGet u32 b15 u8 } |
| PrPetProduce | 084754e3 | 744 | 24 | ok | 006fca20 | 006febb0 | {PrPetProduce u32 b15 u8 } |
| PrPetRepresentativeSet | 497fbea8 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PrPetRepresentativeSet u32 } |
| PrPetSummon | 22cad55e | 744 | 24 | ok | 006fca20 | 006febb0 | {PrPetSummon u32 b15 u8 } |
| PrPetUnsummon | 21418e97 | 744 | 24 | ok | 006fca20 | 006febb0 | {PrPetUnsummon u32 b15 u8 } |
| PrPetWake | 09f46581 | 744 | 24 | ok | 006fca20 | 006febb0 | {PrPetWake u32 b15 u8 } |
| PrPlanetAreaCommand | 6a0a66e4 | 744 | 24 | ok | 006fca20 | 006febb0 | {PrPlanetAreaCommand u32 b15 u8 } |
| PrPlanetBoardDelete | 5a8da317 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PrPlanetBoardDelete b12 } |
| PrPlanetBoardLoad | 0ec7d772 | 36 | 16 | ok | 006f92b0 | 006f92f0 | {PrPlanetBoardLoad u32 u32 n } |
| PrPlanetBoardPost | 48f51eec | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PrPlanetBoardPost b12 } |
| PrPlanetChangeFlag | 040181b6 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PrPlanetChangeFlag u32 } |
| PrPlanetCreate | 1e630776 | 20 | 11 | ok | 006fb980 | 006fb9d0 | {PrPlanetCreate u32 u8 u8 u8 } |
| PrPlanetDeployingFurniRecall | 1c0b97ae | 744 | 24 | ok | 006fca20 | 006febb0 | {PrPlanetDeployingFurniRecall u32 b15 u8 } |
| PrPlanetFurniAdd | 3741431d | 744 | 24 | ok | 006fca20 | 006febb0 | {PrPlanetFurniAdd u32 b15 u8 } |
| PrPlanetFurniBatchRecall | 462a2787 | 744 | 24 | ok | 006fca20 | 006febb0 | {PrPlanetFurniBatchRecall u32 b15 u8 } |
| PrPlanetGetRanking | 14017b9a | 28 | 14 | ok | 006f9150 | 006f9220 | {PrPlanetGetRanking u32 u8 u32 u8 } |
| PrPlanetGiveHeartSticker | 1ceffc02 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PrPlanetGiveHeartSticker u32 } |
| PrPlanetInvite1 | 250dbd4e | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PrPlanetInvite1 u32 } |
| PrPlanetLeave | 7028a91d | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PrPlanetLeave u32 } |
| PrPlanetLevelUp | 21e35ae5 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PrPlanetLevelUp u32 } |
| PrPlanetMemberAdd | 7ebabd0d | 24 | 16 | ok | 006f9060 | 006f9460 | {PrPlanetMemberAdd u32 u32 ws } |
| PrPlanetMemberRemove | 28769df8 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PrPlanetMemberRemove u64 } |
| PrPlanetReposition | 47916456 | 20 | 9 | ok | 006f94e0 | 006f9510 | {PrPlanetReposition ws u8 } |
| PrPostChanged | 6aa2b4f2 | 752 | 25 | ok | 006fa6b0 | 006fa720 | {PrPostChanged u32 u8 b15 u8 } |
| PrPostDiscard | 1ae660bc | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PrPostDiscard u64 } |
| PrPostDiscardAll | 4b50f705 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PrPostDiscardAll u32 } |
| PrPostRead | 150f14d8 | 16 | 5 | ok | 006fa5d0 | 006fa630 | {PrPostRead u8 } |
| PrPostSend | 43a2e8ca | 744 | 24 | ok | 006fca20 | 006febb0 | {PrPostSend u32 b15 u8 } |
| PrProduceFromRecipe | 60a59936 | 752 | 25 | ok | 006fbc10 | 006feaf0 | {PrProduceFromRecipe u32 u8 b15 u8 } |
| PrQueryDungeonRanking | 56f84ac2 | 44 | 24 | ok | 006fc8f0 | 006fc950 | {PrQueryDungeonRanking u32 u32 u32 u32 n } |
| PrQueryDungeonRankingFirstTime | 7ec02c5b | 52 | 29 | ok | 006fc760 | 006fc810 | {PrQueryDungeonRankingFirstTime u32 u32 u32 u32 u8 n u32 } |
| PrQueryDungeonStatus | 6261d206 | 24 | 16 | ok | 006f6af0 | 006f6b30 | {PrQueryDungeonStatus u32 n u32 } |
| PrQueryRoomList | 4f8fa39f | 40 | 20 | ok | 006fd3e0 | 006fd430 | {PrQueryRoomList u32 u32 u32 n } |
| PrQuestAccept | 6f5b79c8 | 752 | 32 | ok | 006fe760 | 006fe7b0 | {PrQuestAccept u32 u32 u32 b15 u8 } |
| PrQuestCancel | 129f54ba | 752 | 25 | ok | 006fbc10 | 006feaf0 | {PrQuestCancel u32 u8 b15 u8 } |
| PrQuestReport | 51ede234 | 760 | 36 | ok | 006f7490 | 006f74f0 | {PrQuestReport u32 u32 u32 u32 b15 u8 } |
| PrQuestShare | 13de979f | 28 | 8 | ok | 006f72b0 | 006f72d0 | {PrQuestShare n } |
| PrReactorTrigger | 2e1a34d8 | 52 | 26 | ok | 006f6520 | 006f65a0 | {PrReactorTrigger u8 u32 u32 u32 u32 u32 u8 } |
| PrRepair | 4646b06f | 744 | 24 | ok | 006fca20 | 006febb0 | {PrRepair u32 b15 u8 } |
| PrRequestFunEventList | 662dbc46 | 32 | 9 | ok | 006fe970 | 006fe9a0 | {PrRequestFunEventList u8 n } |
| PrResetIndun | 39a284eb | 20 | 12 | ok | 006f6bf0 | 00af98f0 | {PrResetIndun n u32 } |
| PrSafePinChange | 7930cad6 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PrSafePinChange b12 } |
| PrSafePinCheck | 222dc4a2 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PrSafePinCheck b12 } |
| PrSafePinInit | 58ac0096 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PrSafePinInit b12 } |
| PrSafePinRegister | 35db95c9 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PrSafePinRegister b12 } |
| PrSafePinUnregister | 7ae21e02 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PrSafePinUnregister b12 } |
| PrSchoolSkillLearn | 76f37e69 | 744 | 24 | ok | 006fca20 | 006febb0 | {PrSchoolSkillLearn u32 b15 u8 } |
| PrSetTradeMoney | 69bc191c | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PrSetTradeMoney u64 } |
| PrSetTradeSlot | 3bb444e2 | 28 | 20 | ok | 006f7e60 | 006f3e20 | {PrSetTradeSlot b16 } |
| PrShopBuy | 774cfe4e | 784 | 25 | ok | 006f7580 | 006f75c0 | {PrShopBuy u32 u8 b15 u8 } |
| PrShopRebuy | 1691541b | 840 | 30 | ok | 006f7730 | 006f77a0 | {PrShopRebuy u32 u8 b15 u8 u8 n } |
| PrShopSell | 6946770a | 800 | 29 | ok | 006f7620 | 006f7690 | {PrShopSell u32 b15 u8 u8 n } |
| PrShowChaInfo | 2bd32c2b | 752 | 26 | ok | 006f4360 | 006f43b0 | {PrShowChaInfo u8 ws u8 b15 u8 } |
| PrStarEmblemRanking | 19748948 | 36 | 14 | ok | 006fcb50 | 006fccc0 | {PrStarEmblemRanking u32 u8 u8 n } |
| PrSwapQuickSlot | 0562e456 | 40 | 23 | ok | 006f7b60 | 006f7be0 | {PrSwapQuickSlot u8 u32 u8 n u32 u8 n } |
| PrSyncDateTime | 38c0acd8 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PrSyncDateTime u32 } |
| PrSyncTick | 496925da | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PrSyncTick u64 } |
| PrUnbindItem | 3145ec2b | 744 | 24 | ok | 006fca20 | 006febb0 | {PrUnbindItem u32 b15 u8 } |
| PrUnlearnProfession | 72886905 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PrUnlearnProfession u32 } |
| PrUserPin2Change | 21dfa01a | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PrUserPin2Change b12 } |
| PrUserPin2Check | 10215e5e | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PrUserPin2Check b12 } |
| PrUserPin2Init | 598a37da | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PrUserPin2Init b12 } |
| PrUserPin2Register | 6bec090d | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PrUserPin2Register b12 } |
| PrUserPin2Unregister | 6b652f46 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PrUserPin2Unregister b12 } |
| PrWarpPointGetByCname | 69372f87 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PrWarpPointGetByCname u64 } |
| PrWayPoint | 1349b843 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PrWayPoint u64 } |
| PrWhoIs | 0038b8a6 | 48 | 30 | ok | 006f9ab0 | 006f9b50 | {PrWhoIs u8 ws u8 u8 u16 u8 b16 } |
| PrWorldLeave | 6c391407 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PrWorldLeave u32 } |
| PrWorldList | 4128264e | 28 | 8 | ok | 00a12310 | 00a12330 | {PrWorldList n } |
| PrWorldMoveIn | 3c0f16a6 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PrWorldMoveIn u32 } |
| PrWorldSelect | 48b3870c | 28 | 17 | ok | 00a12390 | 00a12450 | {PrWorldSelect u32 u64 u8 } |
| ProcedureItem | 59497846 | 44 | 16 | ok | 00a30ec0 | 007872c0 | {ProcedureItem ws n n } |
| PtiImage | 77287336 | 24 | 4 | ok | 00455820 | 00455820 | {PtiImage } |
| PtiText | 4bea4ad2 | 92 | 4 | ok | 00455820 | 00455820 | {PtiText } |
| PuAchvActivateDuplicate | 2cc16ae3 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PuAchvActivateDuplicate u64 } |
| PuAchvCompleteStMission | 56af25bd | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PuAchvCompleteStMission u64 } |
| PuChaBadReportChat | 6800d2ba | 20 | 12 | ok | 006f42d0 | 006fe380 | {PuChaBadReportChat ws ws } |
| PuChaDeleteComplete | 621ad7fb | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PuChaDeleteComplete u32 } |
| PuChaDeleteCompleteError | 40e5d54d | 20 | 12 | ok | 00a130e0 | 006fb3a0 | {PuChaDeleteCompleteError u32 ws } |
| PuChaEmotion | 59811824 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PuChaEmotion u64 } |
| PuChaEnterServer | 5b561ea4 | 16 | 5 | ok | 006fc120 | 006fc1c0 | {PuChaEnterServer u8 } |
| PuChaEsNotify | 7162bd6e | 64 | 29 | ok | 006f3e80 | 006f3ee0 | {PuChaEsNotify b12 u8 n n n } |
| PuChaMoveSceneProgress | 1d0395f1 | 28 | 20 | ok | 006f7e60 | 006f3e20 | {PuChaMoveSceneProgress b16 } |
| PuChaMoveZoneAck | 2cd696d5 | 28 | 20 | ok | 006f7e60 | 006f3e20 | {PuChaMoveZoneAck b16 } |
| PuChaPosNotify | 709f3826 | 88 | 35 | ok | 006f4410 | 006f4480 | {PuChaPosNotify u32 u16 u8 u32 u8 u8 u16 u16 u16 u8 u8 u8 u64 u8 } |
| PuChaSay | 071fd014 | 24 | 16 | ok | 006f3fc0 | 006f40e0 | {PuChaSay u32 ws ws } |
| PuChangeAutoSortInBag | 4bc40981 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PuChangeAutoSortInBag u32 } |
| PuChangeAutoTargetFix | 1aa8a780 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PuChangeAutoTargetFix u32 } |
| PuChangeChaOption | 03786afc | 40 | 12 | ok | 006fbaa0 | 006fbac0 | {PuChangeChaOption n n } |
| PuChangeTitle | 5ee97243 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PuChangeTitle u32 } |
| PuCharActivity_Cancel | 466ef24f | 12 | 4 | ok | 006f8e20 | 006f8650 | {PuCharActivity_Cancel b0 } |
| PuCharActivity_Directing | 4a2d00c4 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PuCharActivity_Directing u64 } |
| PuCharActivity_InteractWithReactor | 44059e51 | 36 | 28 | ok | 006fb860 | 006f7d50 | {PuCharActivity_InteractWithReactor b24 } |
| PuCharActivity_ProduceItem | 26b8f45e | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PuCharActivity_ProduceItem b12 } |
| PuCharActivity_SkillPrecast | 1a32e7a6 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PuCharActivity_SkillPrecast b12 } |
| PuCharActivity_UseItem | 501b99c5 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PuCharActivity_UseItem u32 } |
| PuCharDetachBuff | 376acf61 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PuCharDetachBuff u32 } |
| PuCharRebirth | 0fa3bdb1 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PuCharRebirth u32 } |
| PuCharUseSkill_AreaEvent | 79b796d3 | 48 | 37 | ok | 006f47a0 | 006f4820 | {PuCharUseSkill_AreaEvent u64 u32 u32 u16 u16 b12 u8 } |
| PuCharUseSkill_Buff | 1dc1662d | 48 | 25 | ok | 006f48b0 | 006f4d70 | {PuCharUseSkill_Buff u64 u32 u32 n u8 } |
| PuCharUseSkill_BuffDetach | 221d3200 | 28 | 20 | ok | 006f7e60 | 006f3e20 | {PuCharUseSkill_BuffDetach b16 } |
| PuCharUseSkill_CreateItem | 6948b2c9 | 32 | 24 | ok | 006f86b0 | 006fb8b0 | {PuCharUseSkill_CreateItem b20 } |
| PuCharUseSkill_Dd | 720e139a | 68 | 43 | ok | 006f4ee0 | 006f4f80 | {PuCharUseSkill_Dd u64 u32 u32 u8 u8 u16 u16 b12 n u8 } |
| PuCharUseSkill_Decoy | 56bfab52 | 36 | 25 | ok | 006f4b60 | 006f4bd0 | {PuCharUseSkill_Decoy u64 u32 u32 u16 u16 u8 } |
| PuCharUseSkill_Drain | 3296247e | 48 | 25 | ok | 006f48b0 | 006f4d70 | {PuCharUseSkill_Drain u64 u32 u32 n u8 } |
| PuCharUseSkill_ForceMove | 4b732522 | 52 | 26 | ok | 006f4de0 | 006f4e60 | {PuCharUseSkill_ForceMove u64 u32 u8 u16 u16 n u8 } |
| PuCharUseSkill_Heal | 2d045162 | 48 | 25 | ok | 006f4940 | 006f49a0 | {PuCharUseSkill_Heal u64 u32 u32 n u8 } |
| PuCharUseSkill_MinionCommand | 76f8f89b | 32 | 24 | ok | 006f86b0 | 006fb8b0 | {PuCharUseSkill_MinionCommand b20 } |
| PuCharUseSkill_PlayWith | 5e43ffb4 | 784 | 55 | ok | 006f5030 | 006f50e0 | {PuCharUseSkill_PlayWith u64 u32 u8 u8 u16 u16 b12 u32 u8 b15 u8 } |
| PuCharUseSkill_SimpleHandler | 1efdb6de | 40 | 29 | ok | 006f4c50 | 006f4cd0 | {PuCharUseSkill_SimpleHandler u64 u32 u32 u32 u16 u16 u8 } |
| PuCharUseSkill_Teleport | 42ebc205 | 52 | 38 | ok | 006f4a30 | 006f4ac0 | {PuCharUseSkill_Teleport u64 u32 u32 u16 u16 u8 b12 u8 } |
| PuCharUseSkill_Warp | 650352c2 | 32 | 24 | ok | 006f86b0 | 006fb8b0 | {PuCharUseSkill_Warp b20 } |
| PuConfirmTrade | 60479269 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PuConfirmTrade b0 } |
| PuCoupleFarewell | 0b5cb681 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PuCoupleFarewell b0 } |
| PuCoupleFarewellCancel | 6bce221b | 12 | 4 | ok | 006f8e20 | 006f8650 | {PuCoupleFarewellCancel b0 } |
| PuCoupleFarewellOk | 7c3699dd | 12 | 4 | ok | 006f8e20 | 006f8650 | {PuCoupleFarewellOk b0 } |
| PuCouplePropose | 7aee9d79 | 16 | 8 | ok | 006f95f0 | 00944080 | {PuCouplePropose ws } |
| PuCoupleProposeCancel | 7dbe1513 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PuCoupleProposeCancel b0 } |
| PuCoupleProposeOk | 6f5484d5 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PuCoupleProposeOk b0 } |
| PuCoupleRecallMove | 78d5e4e7 | 32 | 24 | ok | 006f86b0 | 006fb8b0 | {PuCoupleRecallMove b20 } |
| PuCsReadInventory | 1d95a9f1 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PuCsReadInventory u64 } |
| PuDeclineSharedQuest | 236e1b4c | 24 | 13 | ok | 006f7410 | 006f8010 | {PuDeclineSharedQuest u32 ws u8 } |
| PuDevLog | 1f31cad4 | 16 | 8 | ok | 006f95f0 | 00944080 | {PuDevLog ws } |
| PuDuel | 0eb7711d | 16 | 8 | ok | 006f95f0 | 00944080 | {PuDuel ws } |
| PuDuelInvite | 6ae033e6 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PuDuelInvite u64 } |
| PuEndTrade | 3b2e04ee | 12 | 4 | ok | 006f8e20 | 006f8650 | {PuEndTrade b0 } |
| PuEnterDungeon | 425a1707 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PuEnterDungeon b12 } |
| PuEnterPortal | 7242139f | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PuEnterPortal u32 } |
| PuEnterRoom | 3c71060e | 32 | 24 | ok | 006f6d60 | 006f6dc0 | {PuEnterRoom u32 u32 ws ws u32 } |
| PuEsaleRemoveCachedData | 20f88937 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PuEsaleRemoveCachedData b0 } |
| PuExitSpecialDungeon | 65a09ec4 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PuExitSpecialDungeon b0 } |
| PuExtendVehicle | 4570410d | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PuExtendVehicle b12 } |
| PuFeRecommendCheck | 58d860d0 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PuFeRecommendCheck b0 } |
| PuFeRoseNpcSell | 18f03a40 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PuFeRoseNpcSell u64 } |
| PuGemSynth | 499894d2 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PuGemSynth u64 } |
| PuGmCommand | 2ccb45e0 | 16 | 8 | ok | 006f95f0 | 00944080 | {PuGmCommand ws } |
| PuGmWarpPos | 088cdc81 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PuGmWarpPos u64 } |
| PuGmWarpZone | 486a6a5f | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PuGmWarpZone u64 } |
| PuGuildAcceptInvite | 2c902bff | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PuGuildAcceptInvite u32 } |
| PuGuildApplyConfirm | 48fda6c0 | 24 | 16 | ok | 006fd750 | 006f8cf0 | {PuGuildApplyConfirm b12 } |
| PuGuildBan | 0ede7081 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PuGuildBan u32 } |
| PuGuildChangeGrade | 38c2a0b9 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PuGuildChangeGrade u64 } |
| PuGuildChangeGradeName | 6537dd04 | 36 | 28 | ok | 006fb2f0 | 006fb320 | {PuGuildChangeGradeName ws ws ws ws ws ws } |
| PuGuildChangeIsHide | 002e9a0a | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PuGuildChangeIsHide u64 } |
| PuGuildChangeIsPromote | 7c8b5d98 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PuGuildChangeIsPromote u32 } |
| PuGuildChangeMaster | 68522be0 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PuGuildChangeMaster u32 } |
| PuGuildChangeNotice | 5e85e4d6 | 16 | 8 | ok | 006f95f0 | 00944080 | {PuGuildChangeNotice ws } |
| PuGuildChangePromote | 03197782 | 16 | 8 | ok | 006f95f0 | 00944080 | {PuGuildChangePromote ws } |
| PuGuildClose | 2ad4c36a | 12 | 4 | ok | 006f8e20 | 006f8650 | {PuGuildClose b0 } |
| PuGuildCreate | 0b3e16aa | 16 | 8 | ok | 006f95f0 | 00944080 | {PuGuildCreate ws } |
| PuGuildCreateAgreement | 1aab5360 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PuGuildCreateAgreement u32 } |
| PuGuildFightJoin | 12cd57ec | 28 | 20 | ok | 006f7e60 | 006f3e20 | {PuGuildFightJoin b16 } |
| PuGuildFighterCancel | 3ed7fe69 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PuGuildFighterCancel u64 } |
| PuGuildInvite | 1b7b3ad7 | 16 | 8 | ok | 006f95f0 | 00944080 | {PuGuildInvite ws } |
| PuGuildLeave | 41928ce9 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PuGuildLeave b0 } |
| PuGuildRejectInvite | 6a0fceb6 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PuGuildRejectInvite u64 } |
| PuHsReport | 70b27664 | 20 | 12 | ok | 00a130e0 | 006fb3a0 | {PuHsReport u32 ws } |
| PuInvenUseFuncItem | 03161be9 | 40 | 24 | ok | 006fbb50 | 006fbba0 | {PuInvenUseFuncItem u32 u32 u64 ws } |
| PuInviteTrade2 | 23d0fcdc | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PuInviteTrade2 u32 } |
| PuLeaveLog_LevelInfo | 413fe8a5 | 16 | 8 | ok | 006f95f0 | 00944080 | {PuLeaveLog_LevelInfo ws } |
| PuLeaveLog_Login | 6750761c | 32 | 24 | ok | 006f86b0 | 006fb8b0 | {PuLeaveLog_Login b20 } |
| PuLeaveLog_Position | 314e90f6 | 44 | 36 | ok | 006fd710 | 00a13240 | {PuLeaveLog_Position b32 } |
| PuLeaveLog_SkillStat | 689a5498 | 16 | 8 | ok | 006f95f0 | 00944080 | {PuLeaveLog_SkillStat ws } |
| PuLeaveLog_Stat | 13f14021 | 60 | 52 | ok | 006f9630 | 006f9650 | {PuLeaveLog_Stat b48 } |
| PuLeaveLog_Survey | 1bd2b3a7 | 16 | 8 | ok | 006f95f0 | 00944080 | {PuLeaveLog_Survey ws } |
| PuLeaveLog_UserCustom | 59e17609 | 48 | 34 | ok | 006f96b0 | 006f9730 | {PuLeaveLog_UserCustom u64 u64 u32 u32 u8 u8 ws } |
| PuLeaveRoom | 6747e6ed | 12 | 4 | ok | 006f8e20 | 006f8650 | {PuLeaveRoom b0 } |
| PuLockTrade | 459e74b4 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PuLockTrade b0 } |
| PuMapOpen | 1b6c0f61 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PuMapOpen u32 } |
| PuNpcInteractAction | 43d70b08 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PuNpcInteractAction u64 } |
| PuNpcInteractHello | 0e516e20 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PuNpcInteractHello u32 } |
| PuNpcInteractQuery | 56a16616 | 20 | 12 | ok | 00a130e0 | 006fb3a0 | {PuNpcInteractQuery u32 ws } |
| PuNpcInteractSelect | 6493d88e | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PuNpcInteractSelect u64 } |
| PuNpcInteractService | 4a51bae3 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PuNpcInteractService u64 } |
| PuNpcMapPosNotify | 12634a7d | 12 | 4 | ok | 006f8e20 | 006f8650 | {PuNpcMapPosNotify b0 } |
| PuPartyAcceptInvite | 16db08b2 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PuPartyAcceptInvite b0 } |
| PuPartyAcceptJoinRequest | 7732dc7c | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PuPartyAcceptJoinRequest u32 } |
| PuPartyBanMember | 503cc168 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PuPartyBanMember u32 } |
| PuPartyInviteMember1 | 1ee08ecd | 16 | 8 | ok | 006f95f0 | 00944080 | {PuPartyInviteMember1 ws } |
| PuPartyJoinRequest | 432eff24 | 16 | 8 | ok | 006f95f0 | 00944080 | {PuPartyJoinRequest ws } |
| PuPartyLeave | 3e3736f6 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PuPartyLeave b0 } |
| PuPartyMemberRecall | 339b78ec | 40 | 32 | ok | 006f5670 | 006f7d80 | {PuPartyMemberRecall b28 } |
| PuPartyRejectInvite | 545aab69 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PuPartyRejectInvite u32 } |
| PuPartyRejectJoinRequest | 27b73e85 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PuPartyRejectJoinRequest u32 } |
| PuPartySetLeader | 22b8b24a | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PuPartySetLeader u32 } |
| PuPartySetLootMethod | 3554428a | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PuPartySetLootMethod u32 } |
| PuPartySetType | 6538473b | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PuPartySetType u32 } |
| PuPetAutoFeedSet | 001ad05b | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PuPetAutoFeedSet u32 } |
| PuPetSayOneself | 3926f141 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PuPetSayOneself u64 } |
| PuPetSkill | 1290c357 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PuPetSkill u64 } |
| PuPlanetAreaChange | 10d61c7a | 28 | 8 | ok | 006fba30 | 006fba50 | {PuPlanetAreaChange n } |
| PuPlanetBoardBadReport | 45a03d10 | 24 | 16 | ok | 006f9060 | 006f9460 | {PuPlanetBoardBadReport u32 u32 ws } |
| PuPlanetEnter | 680c417b | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PuPlanetEnter u64 } |
| PuPlanetEnterByCname | 6b9ce43c | 16 | 8 | ok | 006f95f0 | 00944080 | {PuPlanetEnterByCname ws } |
| PuPlanetFurniAction | 600453f7 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PuPlanetFurniAction u64 } |
| PuPlanetFurniChange | 6e67bed1 | 32 | 24 | ok | 006f86b0 | 006fb8b0 | {PuPlanetFurniChange b20 } |
| PuPlanetFurniLift | 075d260c | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PuPlanetFurniLift u32 } |
| PuPlanetGradeUp | 267103f5 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PuPlanetGradeUp b0 } |
| PuReplyForHitchVehicle | 58bd3b78 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PuReplyForHitchVehicle u64 } |
| PuReplyForInviteSubRider | 73c82427 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PuReplyForInviteSubRider u64 } |
| PuReportDump | 0479222d | 32 | 13 | ok | 00a121f0 | 00a122a0 | {PuReportDump u64 u8 } |
| PuRequestMonsterCard | 00f3c5c0 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PuRequestMonsterCard u64 } |
| PuRoomBanPlayer | 73258dd0 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PuRoomBanPlayer u32 } |
| PuRoomChangeMapAck | 2b5bdbdd | 32 | 24 | ok | 006f86b0 | 006fb8b0 | {PuRoomChangeMapAck b20 } |
| PuRoomInvite | 5fe03f49 | 16 | 8 | ok | 006f95f0 | 00944080 | {PuRoomInvite ws } |
| PuRoomInviteRejected | 14dd0e67 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PuRoomInviteRejected u64 } |
| PuRoomPlayerChange | 764cb4b1 | 40 | 27 | ok | 006fd5b0 | 006fd560 | {PuRoomPlayerChange n ws u8 n u8 u8 n n } |
| PuRoomRecordScore | 35e7d001 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PuRoomRecordScore b0 } |
| PuRoomStart | 07c41f42 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PuRoomStart b0 } |
| PuRoomTryChangeMap | 7abc6991 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PuRoomTryChangeMap u32 } |
| PuSaveKeyActionMap | 11e10c09 | 16 | 5 | ok | 006fc120 | 006fc1c0 | {PuSaveKeyActionMap u8 } |
| PuSecTypeRaidReport | 49523e24 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PuSecTypeRaidReport u32 } |
| PuStarEmblemRegister | 71ef42f4 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PuStarEmblemRegister b0 } |
| PuStarEmblemTake | 3829e7d8 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PuStarEmblemTake b0 } |
| PuStuckOut | 50779297 | 28 | 20 | ok | 006f7e60 | 006f3e20 | {PuStuckOut b16 } |
| PuSubRiderDisembark | 07e07d8f | 12 | 4 | ok | 006f8e20 | 006f8650 | {PuSubRiderDisembark b0 } |
| PuTickInverse | 163ff6ce | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PuTickInverse u64 } |
| PuTransferChannel | 44103373 | 16 | 8 | ok | 009444d0 | 006fb7a0 | {PuTransferChannel u32 } |
| PuTryExpireItem | 1de77508 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PuTryExpireItem b0 } |
| PuTryExpireTitle | 43bcd283 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PuTryExpireTitle b0 } |
| PuTryExpireVehicle | 67612eb7 | 12 | 4 | ok | 006f8e20 | 006f8650 | {PuTryExpireVehicle b0 } |
| PuTryUnlockItem | 37fd844d | 12 | 4 | ok | 006f8e20 | 006f8650 | {PuTryUnlockItem b0 } |
| PuWarpPointRun | 4240f868 | 20 | 12 | ok | 006f8e70 | 006f69e0 | {PuWarpPointRun u64 } |
| PuWarpZone | 20d166f9 | 40 | 32 | ok | 006f5670 | 006f7d80 | {PuWarpZone b28 } |
| PuWhisperBlocked | 5bef630f | 20 | 12 | ok | 006f42d0 | 006fe380 | {PuWhisperBlocked ws ws } |
