# K GameDb bml 표 스키마 (자동 생성: tools/k_gamedb_schema.py)

경로 = 요소 경로, n = 출현 수, 속성: 이름(출현 수, 고유값 수, 범위 또는 예시).

## @kr/AtlasDb.bml.xml  (root `AtlasDb`, 36460 B xml)
- `/AtlasDb` ×1 text rootGalaxyId(1,1,2~2)
- `/AtlasDb/StopList` ×1 text 
- `/AtlasDb/StopList/Stop` ×22 stopId(22,22,1~22) type(22,2,1~2) mapId(22,15,n1:1/n1:3/n1:7) posDummy(22,2,stop0/stop1) radius(22,2,1~3) isOpened(2,1,1~1)
- `/AtlasDb/LineList` ×1 text 
- `/AtlasDb/LineList/Line` ×18 stopId0(18,14,1~20) stopId1(18,14,1~22) cost(17,14,82~10000) starAtlasTexUvRect(3,3,0.3525 0.27333 0.62375 0.50667/0.28223 0.38281 0.53418 0.57813/0.39625 0.18833 0.47875 0.66833) starAtlasTex0(3,3,Map/Evergreen/Line0/Map/Ithaca/Line0/Map/RiverRun/Line0) starAtlasTex1(3,3,Map/Evergreen/Line1/Map/Ithaca/Line1/Map/RiverRun/Line1)
- `/AtlasDb/LineList/Line/SceneParam0To1Src` ×18 scenePropPath(18,8,Prop/Common/Transport/IntroTransport/Prop/Common/Transport/Baloon01/Prop/Common/Transport/Airship) movePath(18,4,introPath/trans1/trans2) isBackward(1,1,true) chaScale(9,1,0~0)
- `/AtlasDb/LineList/Line/SceneParam0To1Dst` ×17 scenePropPath(17,6,Prop/Common/Transport/Baloon01/Prop/Common/Transport/Airship/Prop/Common/Transport/EvergreentoIthaca_end) movePath(17,3,trans1/trans2/trans) isBackward(17,1,true) chaScale(9,1,0~0)
- `/AtlasDb/LineList/Line/SceneParam1To0Src` ×17 scenePropPath(17,6,Prop/Common/Transport/Baloon01/Prop/Common/Transport/Airship/Prop/Common/Transport/IthacatoEvergreen_start) movePath(17,3,trans1/trans2/trans) chaScale(9,1,0~0)
- `/AtlasDb/LineList/Line/SceneParam1To0Dst` ×17 scenePropPath(17,7,Prop/Common/Transport/Baloon01/Prop/Common/Transport/Airship/Prop/Common/Transport/IthacatoEvergreen_end) movePath(17,3,trans1/trans2/trans) isBackward(17,1,true) chaScale(9,1,0~0)
- `/AtlasDb/LineList/Line/PathInAtlasList` ×17 
- `/AtlasDb/LineList/Line/PathInAtlasList/PathInAtlas` ×17 starAtlasId(8,6,1~6) dotTexPath(17,1,Stage/Game/Atlas/Dot) iconTexPath(17,2,Stage/Game/Atlas/IconStar/Stage/Game/Atlas/IconGalaxy) dotWidth(17,1,0.025~0.025) dotInterval(17,1,0.03~0.03) galaxyAtlasId(9,1,2~2)
- `/AtlasDb/LineList/Line/PathInAtlasList/PathInAtlas/Path` ×17 
- `/AtlasDb/LineList/Line/PathInAtlasList/PathInAtlas/Path/Vertex` ×42 pos(42,39,0.36125 0.38 0/0.48 0.2 0/0.615 0.48 0) vertexType(42,1,bezier) segmentType(42,1,curve) control0(42,36,0 0.1 0/-0.1 0 0/0 -0.1 0) control1(42,35,0 -0.1 0/0.1 0 0/0 0.1 0)
- `/AtlasDb/LineList/Entity` ×2 starId(2,2,4~5) uv(2,2,0.614 0.734/0.864 0.549) size(2,2,0.224 0.337/0.250 0.333)
- `/AtlasDb/Star` ×14 id(14,14,1~14) mapGroupId(14,14,n1/n2/n3) galaxyId(14,1,2~2) backgroundTex(14,9,Map/Evergreen/Star/Map/Ithaca/Star/Map/RiverRun/Star) backgroundColor(14,1,36 23 10 255) iconSkin(14,9,Button_Evergreen/Button_Ithaca/Button_RiverRun) titleUv(14,9,0.711 0.861/0.26758 0.88411/0.52441 0.861) enable(11,2,true/false)
- `/AtlasDb/Star/Entity` ×140 mapId(140,140,n1:1/n1:2/n1:3) uv(140,140,0.2875 0.61167/0.3025 0.49167/0.36125 0.4)
- `/AtlasDb/Galaxy` ×4 text id(4,4,1~4) level(4,2,1~2) backgroundTex(4,1,Map/Galaxy) backgroundColor(4,1,0 0 0 255) title(4,4,하네아/이리아 별무리/서 하네아) titleUv(4,3,0.31 0.8767/0.29 0.872/0.51 0.8767) parentGalaxyId(3,1,1~1)
- `/AtlasDb/Galaxy/Entity` ×27 starId(27,14,1~14) childGalaxyId(13,3,2~4) uv(27,25,0.3 0.25/0.4075 0.315/0.515 0.2383) size(27,12,0.09 0.12/0.12 0.16/0.105 0.14)

## @kr/AttendanceCalendarTable.bml.xml  (root `AttendanceCalendarTable`, 14478 B xml)
- `/AttendanceCalendarTable` ×1 
- `/AttendanceCalendarTable/AttendanceCalendar` ×12 id(12,12,1~12)
- `/AttendanceCalendarTable/AttendanceCalendar/DefaultReward` ×12 itemId(12,1,2.03069e+08~2.03069e+08)
- `/AttendanceCalendarTable/AttendanceCalendar/Reward` ×12 
- `/AttendanceCalendarTable/AttendanceCalendar/Reward/AttendanceReward` ×100 accum(100,16,3~28)
- `/AttendanceCalendarTable/AttendanceCalendar/Reward/AttendanceReward/ItemDelta` ×100 itemId(100,14,2.03031e+08~3.01008e+08) forcibleBind(100,1,1~1) count(23,1,10~10) expireDateDelta(15,2,d+28T00:00:00/d+14T00:00:00)

## @kr/BookTable.bml.xml  (root `BookDb`, 54127 B xml)
- `/BookDb` ×1 
- `/BookDb/Book` ×126 id(126,126,2.2e+07~2.20001e+07) name(126,41,보물 지도/꽃의 책 1장/꽃의 책 2장) size(126,15,280 250/400 250/430 360)
- `/BookDb/Book/Pages` ×128 
- `/BookDb/Book/Pages/BookPage` ×183 title(183,83,마니의 보물/바삭 가문/바삭과 마요) text(183,175,{G:Stuff/Book/22000003/Map}/{P:ta=left}사바락은 보스락을 낳고,|보스락은 푸스락을 낳았으며,|푸스락은 자그락과 무시락을 낳았다./{P:ta=left}강대한 싸움벌 마요는 굳은 잔털로 바삭의 혈통을 지켰으니,||보스락은 화창한 4월의 아침)

## @kr/CombatStatPresetDb.bml.xml  (root `Presets`, 105719 B xml)
- `/Presets` ×1 
- `/Presets/DefaultPreset` ×1 
- `/Presets/DefaultPreset/CombatStat` ×200 maxHp(200,199,36~194310) maxMp(200,1,50~50) physMeleeDamage(200,200+,18~420) physRangeDamage(200,199,13~420) mainWeaponDps(200,200+,17~357) mainWeaponVar(200,1,0.15~0.15) mainWeaponSlowness(200,1,1~1) subWeaponDps(200,1,0~0) physHitChanceBonus(200,100,0.005~0.05) physCritChanceBonus(200,100,0.007~0.07) physDodgeChanceBonus(200,100,0.01~0.1) physBlockChance(200,100,0.01~0.1) physDefense(200,1,0~0) physMeleeAbsorbBonus(200,1,0.25~0.25) physRangeAbsorbBonus(200,26,0.225~0.25) spellDamage(200,200+,14~357) spellHit(200,100,272~2450) spellCritChanceBonus(200,100,0.007~0.07) spellAbsorbBonus(200,99,0.0191~0.15) spellDamageBonus(200,1,0~0) spellHitChanceBonus(200,1,0~0) hpRecoverRate(200,1,0.035~0.0
- `/Presets/Preset` ×14 name(14,14,fighter/archer/little) hpMultiplier(14,11,0.05~30) damageMultiplier(14,8,0.15~6)

## @kr/ContentDb.bml.xml  (root `ContentDb`, 11100 B xml)
- `/ContentDb` ×1 text 
- `/ContentDb/Content` ×4 countryCode(4,4,aa/kr/th) hiddenNpc(4,4,4081059,4009999,4081071,4080035/4081059,4009999,4081071,4080035,4081092,4081110,4081111,4081/4081011,4081028,4081059,4081070,4080032,4081072,4081146,4081) hiddenQuest(4,4,93,98,3429,3430,3438,3562,3574,3575,3576/93,98,3429,3430,3438,3562,3574,3575,3576,5014,5327,5328/98,3540,3389,3390,3393,2114,3526,3577,5111,5327,5328) hiddenQuestGroup(1,1,) hiddenService(2,1,) hiddenStar(4,1,) hiddenMap(4,4,i65,i68,i69/i65,i68,i69,i71,i72,i73,i74,i75,i76/i57,i68,i69,n8:6,i71,i72,i73,i74,i75,i76) hiddenRecipe(4,2,/10121085,10121086,10121087,10121088,10121089,10121090,101210) hiddenRoom(2,2,/1:2,1:3) hiddenAchv(4,4,16070014,16110009,16110010,16110011,16110012,16110013,

## @kr/CropTable.bml.xml  (root `CropTable`, 67692 B xml)
- `/CropTable` ×1 
- `/CropTable/Crop` ×57 id(57,57,1.001e+07~1.0018e+07) name(57,51,플래닛 완두콩/플래닛 딸기/플래닛 알로에) level(57,16,1~75) consumeResSoil(57,6,50~350) seedItemId(57,57,2.04521e+08~3.07001e+08) harvestDuration(57,7,+5T00:00:00/+3T00:00:00/+0T10:00:00) isFastGrowth(7,1,1~1) happinessSuperb(10,1,30~30)
- `/CropTable/Crop/DummyPosIdVector` ×57 
- `/CropTable/Crop/DummyPosIdVector/Value` ×555 v(555,28,1~33)
- `/CropTable/Crop/GrowthStep` ×57 
- `/CropTable/Crop/GrowthStep/Steps` ×57 
- `/CropTable/Crop/GrowthStep/Steps/Step` ×167 duration(164,19,+0T00:30:00/+0T00:40:00/+0T01:00:00)
- `/CropTable/Crop/HarvestFair` ×57 
- `/CropTable/Crop/HarvestFair/CropResultItem` ×85 itemId(85,60,2.0306e+08~3.07001e+08) itemCountMinMax(85,11,3 8/3 6/1 2) pb(85,11,P1048576/P5242/P104) duration(18,1,+2T00:00:00) needBuffMask(10,1,8~8)
- `/CropTable/Crop/HarvestGood` ×57 
- `/CropTable/Crop/HarvestGood/CropResultItem` ×89 itemId(89,61,2.0306e+08~3.07001e+08) itemCountMinMax(89,15,14 20/10 13/6 8) pb(89,12,P1048576/P5242/P104) duration(18,1,+2T00:00:00) needBuffMask(12,2,1~8)
- `/CropTable/Crop/HarvestSuperb` ×57 
- `/CropTable/Crop/HarvestSuperb/CropResultItem` ×128 itemId(128,73,2.01041e+08~3.07001e+08) itemCountMinMax(128,23,22 30/1 1/16 18) pb(128,13,P1048576/P104857/P83886) needBuffMask(45,1,8~8) duration(18,1,+2T00:00:00)

## @kr/DtEventTable.bml.xml  (root `DtEventTable`, 19924 B xml)
- `/DtEventTable` ×1 
- `/DtEventTable/DtEvent` ×10 id(10,10,1~10) name(10,7,내 사랑 아기별/승리의 기원구/꿈 추적 장치) panelName(10,4,BabyStarEvent/BabyStarEvent/VictoryEvent/VictoryEvent/DreamEvent/DreamEvent) eventItemId(10,9,2.3101e+08~3.99001e+08) isChaBase(10,1,true) modelPath(10,4,Stage/Game/DtEvent/BabyStarEvent/BabyStar/Stage/Game/DtEvent/VictoryEvent/WishBall/Stage/Game/DtEvent/DreamEvent/DreamTracker) eventDate(10,10,2010-04-22~2010-05-13/2010-06-10~2010-07-01/2014-05-26T00:00:00~2014-07-05T23:59:59)
- `/DtEventTable/DtEvent/DailyOpenReward` ×1 
- `/DtEventTable/DtEvent/DailyOpenReward/RewardItems` ×1 
- `/DtEventTable/DtEvent/DailyOpenReward/RewardItems/ItemDelta` ×1 itemId(1,1,2.0489e+08~2.0489e+08) count(1,1,20~20)
- `/DtEventTable/DtEvent/DailyTimeReward` ×10 durationTime(10,4,+0T03:00:00/+0T01:00:00/+0T02:00:00)
- `/DtEventTable/DtEvent/DailyTimeReward/RewardItems` ×10 
- `/DtEventTable/DtEvent/DailyTimeReward/RewardItems/ItemDelta` ×10 itemId(10,8,2.0489e+08~3.07001e+08) count(10,4,1~1000) expireDateDelta(2,2,d+7T00:00:00/d+2T00:00:00)
- `/DtEventTable/DtEvent/AccumCountReward` ×2 isRandom(1,1,true) accumCount(2,2,2~20)
- `/DtEventTable/DtEvent/AccumCountReward/RewardItems` ×2 
- `/DtEventTable/DtEvent/AccumCountReward/RewardItems/ItemDelta` ×4 itemId(4,4,2.0314e+08~3.07001e+08) count(4,2,1~2)
- `/DtEventTable/DtEvent/DtEventMsg` ×10 finished(10,9,열이 나고 있어요. 저를 다독여주세요.|(오른쪽 버튼을 눌러 아기별을 다독여줄 수 있습니다.)/응원의 힘이 모두 모였습니다. 기원구의 오른쪽 버튼을 눌러 갈무리를 하세요.|(갈무리를 하면 '대한민국 승리/충전이 완료되었습니다. '꿈 추적 장치' 에서 오른쪽 버튼을 눌러 아이템을 받아가세요.) finishedBalloon(10,6,도와주세요~|열이 나요!/자! 이제|갈무리 하라구~/충전 완료!|아이템 받아가~) gameBalloon(10,2,나랑 놀자!/너무 심심해..|나랑 놀아죠~) start(10,8,아기별을 가방에서 꺼내어 간호합니다./기원구를 꺼냈습니다. 1 시간 후에 기원구를 갈무리 하세요./꿈 추적 장치를 꺼냈습니다. 1 시간 후에 충전이 완료됩니다.) dailyOpenReward(10,2,일일 보상이 지급되었습니다./) dailyLimit(10,8,쉿! 지금은 아기별이 곤히 자고 있습니다.|다음날 아기별과 만날 수 있습니다./밤 12시가 지나야 다시 응원의 힘을 모을 수 있습니다./밤 12시가 지나야 다시 충전할 수 있습니다.) rewardItem(10,8,아기별이 고맙다고 별가루를 선물로 주었습니다.|다음날 아기별과 만날 수 있습니다./'대한민국 승리의 기원' 아이템이 지급되었습니다./'충전된 꿈 추적 장치' 아이템이 지급되었습니다.) accumCountRewardItem(10,2,아기별이 고맙다

## @kr/DunGuildFightTable.bml.xml  (root `DunGuildFightTable`, 8869 B xml)
- `/DunGuildFightTable` ×1 
- `/DunGuildFightTable/DunGuildFight` ×2 id(2,2,70~71) name(2,2,명예의 전장/명예의 전장 2인) baseMinLevel(2,1,0~0) baseMaxLevel(2,1,100~100) entranceMapId(2,1,n8:1) fightType(2,2,2~5) minGuildCount(2,2,1~4)
- `/DunGuildFightTable/DunGuildFight/CallReactors` ×2 startReactor(2,1,1.50809e+07~1.50809e+07) endReactor(2,1,1.50809e+07~1.50809e+07)
- `/DunGuildFightTable/DunGuildFight/EachDifficultyDatas` ×2 
- `/DunGuildFightTable/DunGuildFight/EachDifficultyDatas/EachDifficultyData` ×2 difficulty(2,1,1~1) optimumPlayerCount(2,1,5~5)
- `/DunGuildFightTable/DunGuildFight/EachDifficultyDatas/EachDifficultyData/DungeonDropTable` ×2 
- `/DunGuildFightTable/DunGuildFight/EachLayerMissions` ×2 
- `/DunGuildFightTable/DunGuildFight/EachLayerMissions/EachLayerMission` ×2 
- `/DunGuildFightTable/DunGuildFight/EachLayerMissions/EachLayerMission/EachMissions` ×2 
- `/DunGuildFightTable/DunGuildFight/EachLayerMissions/EachLayerMission/EachMissions/DunGuildFightMission` ×2 type(2,1,killMonster) id(2,1,3.00001e+06~3.00001e+06) goalCount(2,1,1~1) desc(2,1,전설의 황금 토토 처치)
- `/DunGuildFightTable/DunGuildFight/BattleRewardItems` ×2 text 
- `/DunGuildFightTable/DunGuildFight/BattleRewardItems/DungeonRewardItems` ×6 
- `/DunGuildFightTable/DunGuildFight/BattleRewardItems/DungeonRewardItems/DunGuildFightRewardItems` ×6 
- `/DunGuildFightTable/DunGuildFight/BattleRewardItems/DungeonRewardItems/DunGuildFightRewardItems/DungeonRewardItem` ×16 
- `/DunGuildFightTable/DunGuildFight/BattleRewardItems/DungeonRewardItems/DunGuildFightRewardItems/DungeonRewardItem/ItemDelta` ×16 itemId(16,12,2.01081e+08~2.06063e+08) expireDateDelta(10,1,d+2T22:00:00) count(16,1,1~1)
- `/DunGuildFightTable/DunGuildFight/AliveRewardItems` ×2 text 
- `/DunGuildFightTable/DunGuildFight/AliveRewardItems/DungeonRewardItems` ×6 
- `/DunGuildFightTable/DunGuildFight/AliveRewardItems/DungeonRewardItems/DunGuildFightRewardItems` ×6 
- `/DunGuildFightTable/DunGuildFight/AliveRewardItems/DungeonRewardItems/DunGuildFightRewardItems/DungeonRewardItem` ×15 
- `/DunGuildFightTable/DunGuildFight/AliveRewardItems/DungeonRewardItems/DunGuildFightRewardItems/DungeonRewardItem/ItemDelta` ×15 itemId(15,11,2.01141e+08~2.06063e+08) expireDateDelta(9,1,d+2T22:00:00) count(15,2,1~3)
- `/DunGuildFightTable/DunGuildFight/PlayRewardItems` ×2 
- `/DunGuildFightTable/DunGuildFight/PlayRewardItems/DungeonRewardItems` ×3 
- `/DunGuildFightTable/DunGuildFight/PlayRewardItems/DungeonRewardItems/DunGuildFightRewardItems` ×3 
- `/DunGuildFightTable/DunGuildFight/PlayRewardItems/DungeonRewardItems/DunGuildFightRewardItems/DungeonRewardItem` ×6 
- `/DunGuildFightTable/DunGuildFight/PlayRewardItems/DungeonRewardItems/DunGuildFightRewardItems/DungeonRewardItem/ItemDelta` ×6 itemId(6,6,2.03069e+08~3.02025e+08) count(6,2,1~3)

## @kr/DunHordeTable.bml.xml  (root `DunHordeTable`, 355040 B xml)
- `/DunHordeTable` ×1 
- `/DunHordeTable/DunHorde` ×4 id(4,4,35~61) name(4,4,멸망의 날 (상)/멸망의 날 (하)/모래의 길) baseMinLevel(4,2,10~30) baseMaxLevel(4,2,0~29) enterableCountPerDay(4,1,5~5) entranceMapId(4,1,n8:2) playTime(4,3,480000~720000) maxHordeSkillPoint(4,1,500~500) missionDesc(4,4,생명의 위상과 정령을 지켜라!/마지막 성소를 방어하며 적들을 파괴하라!/모래의 정령들을 지켜라!)
- `/DunHordeTable/DunHorde/EachDifficultyDatas` ×4 text 
- `/DunHordeTable/DunHorde/EachDifficultyDatas/EachDifficultyData` ×5 difficulty(5,2,1~2) optimumPlayerCount(5,3,1~4)
- `/DunHordeTable/DunHorde/EachDifficultyDatas/EachDifficultyData/DungeonDropTable` ×5 
- `/DunHordeTable/DunHorde/EachDifficultyDatas/EachDifficultyData/DungeonRewardTable` ×5 moneyMin(5,1,16~16) moneyMax(5,1,24~24) coinId(5,1,2.06061e+08~2.06061e+08) coinMin(5,1,1~1) coinMax(5,1,1~1) starSeedItemId(5,1,2.06061e+08~2.06061e+08) starSeedCountPerXp(5,1,3000~3000)
- `/DunHordeTable/DunHorde/EachDifficultyDatas/EachDifficultyData/DungeonRewardTable/RewardItems` ×5 
- `/DunHordeTable/DunHorde/EachDifficultyDatas/EachDifficultyData/DungeonRewardTable/RewardItems/DungeonRewardItem` ×50 pb(50,5,P1048/P1048576/P5242)
- `/DunHordeTable/DunHorde/EachDifficultyDatas/EachDifficultyData/DungeonRewardTable/RewardItems/DungeonRewardItem/ItemDelta` ×50 itemId(50,10,2.0604e+08~2.0608e+08)
- `/DunHordeTable/DunHorde/EachDifficultyDatas/EachDifficultyData/DungeonRewardTable/DungeonWorldDrops` ×5 
- `/DunHordeTable/DunHorde/EachDifficultyDatas/EachDifficultyData/DungeonRewardTable/DungeonWorldDrops/DungeonWorldDrop` ×5 pb(5,1,F0.00016) type(5,1,treasureHorde)
- `/DunHordeTable/DunHorde/EachDifficultyDatas/EachDifficultyData/DungeonRewardTable/GlobalWorldDrop` ×5 pb(5,1,P1048576)
- `/DunHordeTable/DunHorde/EachDifficultyDatas/EachDifficultyData/DungeonRewardTable/GlobalWorldDrop/RandomItemDrop` ×5 baseMinLevel(5,2,5~25) baseMaxLevel(5,2,34~75) jobClass(5,1,none)
- `/DunHordeTable/DunHorde/EachDifficultyDatas/EachDifficultyData/DungeonRewardTable/GlobalWorldDrop/RandomItemDrop/RiItemVector` ×5 
- `/DunHordeTable/DunHorde/EachDifficultyDatas/EachDifficultyData/DungeonRewardTable/GlobalWorldDrop/RandomItemDrop/RiItemVector/RiItemPb` ×95 itemClass(95,20,upper/lower/foot) pb(95,12,P99090/P151519/P213070)
- `/DunHordeTable/DunHorde/EachDifficultyDatas/EachDifficultyData/DungeonRewardTable/GlobalWorldDrop/RandomItemDrop/RiGradeVector` ×5 
- `/DunHordeTable/DunHorde/EachDifficultyDatas/EachDifficultyData/DungeonRewardTable/GlobalWorldDrop/RandomItemDrop/RiGradeVector/RiGradePb` ×10 itemGrade(10,2,uncommon/rare) pb(10,2,P1006632/P41943)
- `/DunHordeTable/DunHorde/EachDifficultyPlayDatas` ×4 text 
- `/DunHordeTable/DunHorde/EachDifficultyPlayDatas/DunHordeEachDifficultyPlayData` ×5 xpDivider(5,4,2~9)
- `/DunHordeTable/DunHorde/EachDifficultyPlayDatas/DunHordeEachDifficultyPlayData/Missions` ×5 
- `/DunHordeTable/DunHorde/EachDifficultyPlayDatas/DunHordeEachDifficultyPlayData/Missions/Mission` ×28 id(28,7,1~7) desc(28,21,생명의 정령을 지켜라/잠든 생명의 위상을 지켜라/생명의 위상을 깨워라) isEssential(28,2,true/false) isHidden(28,2,false/true) rewardMoney(28,6,0~50) rewardXp(28,3,0~6) rewardCoinCount(28,3,0~2) rewardBonusDice(26,6,0~0.1) targetSpGroups(11,9,boss2/boss3/king5)
- `/DunHordeTable/DunHorde/EachDifficultyPlayDatas/DunHordeEachDifficultyPlayData/Triggers` ×5 text 
- `/DunHordeTable/DunHorde/EachDifficultyPlayDatas/DunHordeEachDifficultyPlayData/Triggers/DunHordeTrigger` ×242 conditionType(242,6,missionStart/spawnGroupProtect/missionFailure) condSpGroups(242,17,/king1/king2) condIntValue(242,118,0~1.50803e+07) resultType(242,8,spawnGroupStart/missionSuccess/spawnGroupRemove) resultSpGroups(242,129,      king1, king2,      protector1,      protector2,      a//protector1,protector2) resultIntValue(242,17,0~6.08002e+06) validFrom(242,1,0~0) validUntil(242,5,0~480000)
- `/DunHordeTable/DunHorde/EachDifficultyPlayDatas/DunHordeEachDifficultyPlayData/Triggers/DunHordeTrigger/SimpleHandler` ×238 
- `/DunHordeTable/DunHorde/EachDifficultyPlayDatas/DunHordeEachDifficultyPlayData/Triggers/DunHordeTrigger/SimpleHandler/PiZoneEffect` ×11 msg(11,10,생명의 위상이 소멸되었습니다.|이제 생명의 정령을 지켜야 합니다./새로운 미션이 주어집니다!|서쪽 남쪽 북쪽에 있는 생명의 거석을 작동시켜 잠든 생명의 위상을 깨우세요./미션: 생명의 위상을 깨워라|시간을 초과해서 실패했습니다.) effectTarget(11,1,wholeZone)
- `/DunHordeTable/DunHorde/EachDifficultyPlayDatas/DunHordeEachDifficultyPlayData/Triggers/DunHordeTrigger/SimpleHandler/PiReactorCall` ×13 reactorId(13,6,1.508e+07~1.508e+07) callName(13,3,ready/fail/active) radius(13,1,0~0)
- `/DunHordeTable/DunHorde/EachDifficultyPlayDatas/DunHordeEachDifficultyPlayData/SpawnGroups` ×5 text 
- `/DunHordeTable/DunHorde/EachDifficultyPlayDatas/DunHordeEachDifficultyPlayData/SpawnGroups/SpawnGroup` ×561 name(561,200+,king1/king2/protector1) isEnemy(561,2,false/true) regionId(561,124,6.08e+06~6.08116e+06) targetSpGroups(499,11,king2,king1//king1) isForcedTarget(51,1,true) ignoreLimit(117,1,true) inbornBuffId(6,1,1.05114e+06~1.05114e+06)
- `/DunHordeTable/DunHorde/EachDifficultyPlayDatas/DunHordeEachDifficultyPlayData/SpawnGroups/SpawnGroup/SpawnVector` ×567 
- `/DunHordeTable/DunHorde/EachDifficultyPlayDatas/DunHordeEachDifficultyPlayData/SpawnGroups/SpawnGroup/SpawnVector/DunHordeSpawn` ×842 monsterId(842,72,3.08e+06~3.08517e+06) monsterRank(842,4,boss/normal/chief) count(842,22,0~100) spawnAfter(682,108,0~700000) interval(512,18,0~110000) inbornBuffId(833,53,1.051e+06~1.05117e+06) zoneMsg(35,3,강력한 강철 골렘이 몰려옵니다!/흑석 전사 군단이 몰려옵니다!/흙정령 군단이 몰려옵니다!)

## @kr/DunNormalTable.bml.xml  (root `DunNormalTable`, 631936 B xml)
- `/DunNormalTable` ×1 
- `/DunNormalTable/DunNormal` ×71 id(71,71,1~78) name(71,69,지붕 없는 동굴/유적에 세운 직업 훈련장/화살가시 둥지) baseMinLevel(71,34,0~90) baseMaxLevel(71,1,0~0) entranceMapId(71,44,n1:7/n2:4/n2:8) exceptPartyWanted(16,1,1~1) requiredDungeonId(4,4,7~33) isForGuild(1,1,1~1) enterableCountPerDay(6,2,1~5) isPersonal(11,1,1~1) baseTicketId(24,13,2.03054e+08~3.04008e+08) freelyEnterableDifficulty(4,2,2~4) baseIsForRaid(6,1,1~1) baseBuffIdToAllJobParty(5,2,1.01902e+06~1.01903e+06) usableQuickRebirth(1,1,1~1)
- `/DunNormalTable/DunNormal/EachDifficultyDatas` ×71 
- `/DunNormalTable/DunNormal/EachDifficultyDatas/EachDifficultyData` ×151 difficulty(151,4,1~4) optimumPlayerCount(136,6,1~8) layer(21,4,1~4) isNoCountNoTicket(3,1,1~1)
- `/DunNormalTable/DunNormal/EachDifficultyDatas/EachDifficultyData/DungeonDropTable` ×151 
- `/DunNormalTable/DunNormal/EachDifficultyDatas/EachDifficultyData/DungeonRewardTable` ×128 moneyMin(128,97,16~122660) moneyMax(128,100,24~203991) starSeedItemId(124,1,2.06061e+08~2.06061e+08) starSeedCountPerXp(58,1,3000~3000) coinId(101,6,2.0606e+08~2.0606e+08) coinMin(101,19,1~25) coinMax(101,24,1~37)
- `/DunNormalTable/DunNormal/EachDifficultyDatas/EachDifficultyData/DungeonRewardTable/RewardItems` ×127 text 
- `/DunNormalTable/DunNormal/EachDifficultyDatas/EachDifficultyData/DungeonRewardTable/RewardItems/DungeonRewardItem` ×3281 pb(3281,118,F0.044998/F0.018002/F0.036003) levelRange(28,4,0 24/0 36/0 47) levelRangeOuter(28,2,0 10/0 40) checkJobClass(121,1,1~1)
- `/DunNormalTable/DunNormal/EachDifficultyDatas/EachDifficultyData/DungeonRewardTable/RewardItems/DungeonRewardItem/ItemDelta` ×3281 itemId(3281,200+,2.01012e+08~2.53081e+08) expireDateDelta(28,1,nw0:5:0:0:0)
- `/DunNormalTable/DunNormal/EachDifficultyDatas/EachDifficultyData/DungeonRewardTable/DungeonWorldDrops` ×108 
- `/DunNormalTable/DunNormal/EachDifficultyDatas/EachDifficultyData/DungeonRewardTable/DungeonWorldDrops/DungeonWorldDrop` ×108 level(108,33,9~90) pb(108,72,F1.000000/F0.016762/F0.083532) type(108,2,treasureHighClass/treasureLowClass)
- `/DunNormalTable/DunNormal/EachDifficultyDatas/EachDifficultyData/DungeonRewardTable/GlobalWorldDrop` ×127 
- `/DunNormalTable/DunNormal/EachDifficultyDatas/EachDifficultyData/DungeonRewardTable/GlobalWorldDrop/RandomItemDrop` ×127 
- `/DunNormalTable/DunNormal/EachLayerMissions` ×63 
- `/DunNormalTable/DunNormal/EachLayerMissions/EachLayerMission` ×116 
- `/DunNormalTable/DunNormal/EachLayerMissions/EachLayerMission/EachMissions` ×95 
- `/DunNormalTable/DunNormal/EachLayerMissions/EachLayerMission/EachMissions/DunNormalMission` ×111 type(111,2,killMonster/triggerReactor) id(106,99,3.00001e+06~1.50807e+07) goalCount(106,6,1~11) desc(111,94,큰 발 물고기 처치/화살가시 사령관 처치/피위 짱 처치)
- `/DunNormalTable/DunNormal/EachDifficultyDatas/EachDifficultyData/ClearSimpleHandler` ×100 
- `/DunNormalTable/DunNormal/EachDifficultyDatas/EachDifficultyData/ClearSimpleHandler/PiQuestAchieve` ×115 target(115,1,b) questId(115,94,299~5333) isContinueWhenNotAchieved(115,1,1~1) missionIdx(1,1,1~1) isToAllPartyMemberInZone(4,1,1~1)
- `/DunNormalTable/DunNormal/EachDifficultyDatas/EachDifficultyData/DungeonDropTable/ItemDrops` ×97 text 
- `/DunNormalTable/DunNormal/EachDifficultyDatas/EachDifficultyData/DungeonDropTable/ItemDrops/DungeonItemDrop` ×904 itemId(904,120,2.0302e+08~2.06081e+08) pb(904,42,F0.009999/F0.040000/F0.003500)
- `/DunNormalTable/DunNormal/EachDifficultyDatas/EachDifficultyData/DungeonRewardTable/FixedRewardList` ×5 
- `/DunNormalTable/DunNormal/EachDifficultyDatas/EachDifficultyData/DungeonRewardTable/FixedRewardList/FixedRewardByRank` ×5 rank(5,1,s)
- `/DunNormalTable/DunNormal/EachDifficultyDatas/EachDifficultyData/DungeonRewardTable/FixedRewardList/FixedRewardByRank/RewardItems` ×5 
- `/DunNormalTable/DunNormal/EachDifficultyDatas/EachDifficultyData/DungeonRewardTable/FixedRewardList/FixedRewardByRank/RewardItems/ItemDelta` ×5 itemId(5,2,2.0306e+08~2.0306e+08)
- `/DunNormalTable/DunNormal/LastLayerByDifficulty` ×1 
- `/DunNormalTable/DunNormal/LastLayerByDifficulty/LasterLayer` ×2 v(2,2,1 1/2 1)
- `/DunNormalTable/DunNormal/EachDifficultyDatas/EachDifficultyData/ClearSimpleHandler/PiReactorCall` ×6 failMsg_piFailReactorNotFound(6,1,*) failMsg_piFailReactorNotInState(6,1,*) failMsg_piFailReactorNotOwner(6,1,*) reactorId(6,3,1.5e+07~1.50809e+07) callName(6,2,die/clear) radius(6,1,0~0) reqState(6,1,Birth) minLimit(4,1,1~1) maxLimit(4,1,1~1)

## @kr/DunTowerTable.bml.xml  (root `DunTowerTable`, 46724 B xml)
- `/DunTowerTable` ×1 
- `/DunTowerTable/DunTower` ×1 id(1,1,38~38) name(1,1,의지와 시련의 탑) baseMinLevel(1,1,60~60) baseMaxLevel(1,1,0~0) baseTicketId(1,1,2.0609e+08~2.0609e+08) enterableCountPerDay(1,1,4~4) entranceMapId(1,1,n8:1) usableQuickRebirth(1,1,1~1)
- `/DunTowerTable/DunTower/EachDifficultyDatas` ×1 
- `/DunTowerTable/DunTower/EachDifficultyDatas/EachDifficultyData` ×1 difficulty(1,1,1~1) optimumPlayerCount(1,1,4~4)
- `/DunTowerTable/DunTower/EachDifficultyDatas/EachDifficultyData/DungeonDropTable` ×1 
- `/DunTowerTable/DunTower/EachLayerDataVector` ×1 
- `/DunTowerTable/DunTower/EachLayerDataVector/DunTowerEachLayerData` ×25 basePlayTime(25,2,60000~120000) baseRecoveryRatio(25,1,0.1~0.1) autoTransferTime(4,1,30000~30000)
- `/DunTowerTable/DunTower/EachLayerDataVector/DunTowerEachLayerData/SpawnVector` ×25 
- `/DunTowerTable/DunTower/EachLayerDataVector/DunTowerEachLayerData/SpawnVector/DunTowerSpawn` ×218 regionId(218,16,6.081e+06~6.08102e+06) monsterId(218,40,3.086e+06~3.08604e+06) monsterLv(218,1,60~60) monsterRank(218,3,normal/miniBoss/boss) inbornBuffId(218,12,1.05111e+06~1.05113e+06)
- `/DunTowerTable/DunTower/EachLayerDataVector/DunTowerEachLayerData/Reward` ×8 xpBaseLevel(5,1,60~60) xpAsMonsterCount(5,1,50~50)
- `/DunTowerTable/DunTower/EachLayerDataVector/DunTowerEachLayerData/Reward/DungeonRewardItems` ×8 
- `/DunTowerTable/DunTower/EachLayerDataVector/DunTowerEachLayerData/Reward/DungeonRewardItems/DungeonRewardItem` ×103 pb(103,24,F0.099999/F0.460000/F0.040000)
- `/DunTowerTable/DunTower/EachLayerDataVector/DunTowerEachLayerData/Reward/DungeonRewardItems/DungeonRewardItem/ItemDelta` ×103 itemId(103,39,2.0104e+08~2.07e+08) count(34,4,2~5)
- `/DunTowerTable/DunTower/EachLayerDataVector/DunTowerEachLayerData/Reward/DungeonWorldDrop` ×2 level(2,1,60~60) pb(2,2,F0.599998/F0.662012) type(2,1,treasureHighClass)

## @kr/EieldDataTable.bml.xml  (root `EieldDataTable`, 2551 B xml)
- `/EieldDataTable` ×1 
- `/EieldDataTable/EieldData` ×16 id(16,16,1~16) type(16,3,oxQuiz/monkeyHouse/piestaPlanet) name(16,3,OX 퀴즈/몽키 하우스/피에스타 플래닛) minLevel(16,2,1~10) maxLevel(16,1,0~0) playerLimitCount(16,4,30~1200) instanceLimitCount(16,2,0~1) playTime(16,1,0~0)

## @kr/FunEventTableLocal.bml.xml  (root `FunEventTable`, 2796 B xml)
- `/FunEventTable` ×1 
- `/FunEventTable/FunEventGroup` ×2 isTestOverwrite(1,1,1~1)
- `/FunEventTable/FunEventGroup/FunEvent` ×8 tag(8,7,[상시] 비린내 훈장 드롭/[상시]몬스터컬렉션npc등장/[상시]몬스터컬렉션퀘스트활성화) id(8,8,900001~900008) type(8,3,ItemDrop/Spawner/QuestActivate) startTime(8,6,2012-05-24T09:00:00/2013-05-23T10:00:00/2012-09-20) endTime(8,5,2020-06-21T09:00:00/2020-12-31T23:59:56/2022-01-01)
- `/FunEventTable/FunEventGroup/FunEvent/Param` ×8 questId(1,1,65~65)
- `/FunEventTable/FunEventGroup/FunEvent/Param/DungeonReward` ×2 id(2,2,2.0604e+08~2.0604e+08) pb(2,1,F0.0001)
- `/FunEventTable/FunEventGroup/FunEvent/Param/Spawn` ×17 id(17,5,4.00004e+06~1.50803e+07) mapId(17,12,n1:7/n8:1/n2:2) pos(17,17,105 129 0/164.5 198.0 0/189 178 0)
- `/FunEventTable/FunEventGroup/FunEvent/Param/DungeonRewardEntity` ×1 id(1,1,2.03056e+08~2.03056e+08) pb(1,1,P41)

## @kr/GameConstDb.bml.xml  (root `GameConstDb`, 58117 B xml)
- `/GameConstDb` ×1 text hpModRate_Veteran(1,1,2~2) hpModRate_Chief(1,1,4~4) hpModRate_MiniBoss(1,1,9~9) hpModRate_Boss(1,1,12~12) hpModRate_DungeonDifficulty1(1,1,1~1) hpModRate_DungeonDifficulty2(1,1,2~2) hpModRate_DungeonDifficulty3(1,1,5~5) hpModRate_DungeonDifficulty4(1,1,10~10) damageModRate_Veteran(1,1,2~2) damageModRate_Chief(1,1,3~3) damageModRate_MiniBoss(1,1,3~3) damageModRate_Boss(1,1,3~3) damageModRate_DungeonDifficulty1(1,1,1~1) damageModRate_DungeonDifficulty2(1,1,1.3~1.3) damageModRate_DungeonDifficulty3(1,1,1.5~1.5) damageModRate_DungeonDifficulty4(1,1,3.5~3.5) xpModRate_Veteran(1,1,2~2) xpModRate_Chief(1,1,4~4) xpModRate_MiniBoss(1,1,6~6) xpModRate_Boss(1,1,10~10) xpModRate_DungeonDifficulty1(1,1,2
- `/GameConstDb/EnhanceConst` ×1 
- `/GameConstDb/EnhanceConst/GradeEntity` ×6 grade(6,6,common/uncommon/rare) safetyMinCount(6,2,1~2) safetyMaxCount(6,2,4~5) starDustBaseCost(6,5,100~1500)
- `/GameConstDb/EnhanceConst/GradeEntity/Effect` ×19 level(19,4,5~20)
- `/GameConstDb/EnhanceConst/GradeEntity/LevelEntity` ×120 successProb(120,23,F1.0/F0.7/F0.6) enhanceValueWeapon(120,16,0.6~11) enhanceValueArmor(120,17,1.2~22) starDustRatio(120,11,0.5~4) feeRatio(120,10,0.3~6) reduceLevel(120,5,1~5) destructionProb(120,8,F0.0/F0.3/F0.5)
- `/GameConstDb/CoinToMoneyRate` ×1 count(1,1,4~4)
- `/GameConstDb/CoinToMoneyRate/CoinToMoney` ×6 coinId(6,6,2.0606e+08~2.06061e+08) rate(6,5,20~300)
- `/GameConstDb/ChatNameDefault` ×1 
- `/GameConstDb/ChatNameDefault/Style` ×8 type(8,8,generalChat/partyChat/guildChat) fontColor(8,1,250 215 187 255)
- `/GameConstDb/MsgDefault` ×1 
- `/GameConstDb/MsgDefault/Style` ×15 type(15,15,default/generalChat/partyChat) fontColor(15,10,white/0 255 240 255/64 255 64 255)
- `/GameConstDb/ChannelMaxUserCount` ×1 defaultCount(1,1,500~500)
- `/GameConstDb/ChannelMaxUserCount/EachMapGroup` ×7 mapGroupId(7,7,n1/n2/n3) count(7,4,100~300)
- `/GameConstDb/GemSocket` ×1 text 
- `/GameConstDb/GemSocket/CountRange` ×1 
- `/GameConstDb/GemSocket/CountRange/ItemGrade` ×6 grade(6,6,common/uncommon/rare)
- `/GameConstDb/GemSocket/CountRange/ItemGrade/Entity` ×60 type(60,10,cap/ear/upper) range(60,5,0 0/0 1/1 2)
- `/GameConstDb/GemSocket/ProbOnAttach` ×1 
- `/GameConstDb/GemSocket/ProbOnAttach/Entity` ×5 existCount(5,5,0~4) prob(5,4,F1.0/F0.7/F0.5)
- `/GameConstDb/GemSocket/StarDustOnDetach` ×1 
- `/GameConstDb/GemSocket/StarDustOnDetach/Entity` ×6 grade(6,6,common/uncommon/rare) ratio(6,4,1~2.5)
- `/GameConstDb/GemSocket/RepairCost` ×1 
- `/GameConstDb/GemSocket/RepairCost/Entity` ×6 grade(6,6,common/uncommon/rare) ratio(6,4,0.1~0.75)
- `/GameConstDb/GemSocket/GemBackProbOnDecompose` ×1 
- `/GameConstDb/GemSocket/GemBackProbOnDecompose/Entity` ×6 grade(6,6,common/uncommon/rare) ratio(6,1,F0.0)
- `/GameConstDb/gemSynthVector` ×1 text 
- `/GameConstDb/gemSynthVector/GemSynth` ×14 gradeSpecified(1,1,13~13) gradeDiff(13,13,0~12)
- `/GameConstDb/gemSynthVector/GemSynth/Result` ×98 gradeChange(98,7,-3~3) pb(98,34,F0.01/F0.11/F0.46)
- `/GameConstDb/gemSynthCostVector` ×1 
- `/GameConstDb/gemSynthCostVector/Cost` ×13 grade(13,13,1~13) starDust(13,12,1~373) money(13,13,500~160000)
- `/GameConstDb/UnbindConst` ×1 text unbindCostConst(1,1,75~75)
- `/GameConstDb/UnbindConst/UnbinderItemMin` ×1 
- `/GameConstDb/UnbindConst/UnbinderItemMin/Entity` ×6 grade(6,6,common/uncommon/rare) minCount(6,5,1~10)
- `/GameConstDb/LuckyRewardTable` ×1 text 
- `/GameConstDb/LuckyRewardTable/LuckyReward` ×1 text modrateMoney(1,1,50~50) dropPosScale(1,1,2~2) dropPosGap(1,1,2~2) dropAniType(1,1,2~2) dropFx(1,1,Fx/Etc/coinBlast) dropSound(1,1,Sound/Fx/BlessB)
- `/GameConstDb/LuckyRewardTable/LuckyReward/RankProb` ×5 rank(5,5,normal/veteran/chief) pb(5,4,F0.002/F0.003/F0.004)
- `/GameConstDb/MonsterDmgVfxConfig` ×1 
- `/GameConstDb/MonsterDmgVfxConfig/MonsterDmgVfxWhite` ×1 rgba(1,1,255 255 255 200) tick(1,1,30~30)
- `/GameConstDb/MonsterDmgVfxConfig/MonsterDmgVfxRed` ×1 rgba(1,1,255 0 0 200) tick(1,1,20~20)
- `/GameConstDb/MonsterDmgVfxConfig/MonsterDmgVfxIdle` ×1 tick(1,1,150~150)
- `/GameConstDb/OptionConst` ×1 ignoreDefenceRate(1,1,1~1) ignoreDodgeRate(1,1,1~1) reflectDamageRate(1,1,0.5~0.5) skillIssueCoolTime(1,1,1000~1000)
- `/GameConstDb/OptionConst/SkillIssueJobWeight` ×1 default(1,1,1~1)
- `/GameConstDb/StatConst` ×1 maxExtraStat(1,1,25~25)
- `/GameConstDb/WorldChatLimit` ×1 countLimit(1,1,2~2) timeLimit(1,1,10~10)
- `/GameConstDb/RemoteShopVendibleItemList` ×1 text 
- `/GameConstDb/RemoteShopVendibleItemList/Value` ×7 v(7,7,2.03069e+08~2.03069e+08)
- `/GameConstDb/ChaCreateJobClassInfo` ×1 text 
- `/GameConstDb/ChaCreateJobClassInfo/jobClassInfo` ×28 jobClass(28,28,regularFighter/warrior/knight)
- `/GameConstDb/ChaCreateJobClassInfo/jobClassInfo/combatStyle` ×28 attack(28,4,2~5) defence(28,5,1~5) difficulty(28,4,1~4)
- `/GameConstDb/ChaCreateJobClassInfo/jobClassInfo/avatarItem` ×28 
- `/GameConstDb/ChaCreateJobClassInfo/jobClassInfo/avatarItem/skinItem` ×28 itemId(28,5,2.5111e+08~2.5111e+08)
- `/GameConstDb/ChaCreateJobClassInfo/jobClassInfo/avatarItem/hairItem` ×28 itemId(28,23,2.511e+08~2.51102e+08)
- `/GameConstDb/ChaCreateJobClassInfo/jobClassInfo/avatarItem/hairTone` ×28 toneId(28,9,black/red/chocolate)
- `/GameConstDb/ChaCreateJobClassInfo/jobClassInfo/avatarItem/faceItem` ×28 itemId(28,21,2.5113e+08~2.51132e+08)
- `/GameConstDb/ChaCreateJobClassInfo/jobClassInfo/avatarItem/faceTone` ×28 toneId(28,6,blue/red/brown)
- `/GameConstDb/ChaCreateJobClassInfo/jobClassInfo/avatarItem/equipItem` ×175 itemId(175,170,2.01011e+08~2.51092e+08)
- `/GameConstDb/GuildFight` ×1 guildJoinDayLimit(1,1,3~3) fightApplyTimeLimit(1,1,5~5)
- `/GameConstDb/GuildFight/Cycle` ×2 id(2,2,1~2) day(2,2,thu/sun) hour(2,1,20~20) min(2,1,0~0)

## @kr/GameConstDbLocal.bml.xml  (root `GameConstDbLocal`, 49680 B xml)
- `/GameConstDbLocal` ×1 text 
- `/GameConstDbLocal/ChaCreateLimit` ×1 levelLimit(1,1,15~15)
- `/GameConstDbLocal/ChaCreateLimit/JobRootClass` ×2 class(2,2,aron/bomby)
- `/GameConstDbLocal/ChaCreateNewMark` ×1 text 
- `/GameConstDbLocal/ChaCreateNewMark/JobRootClass` ×1 class(1,1,bomby)
- `/GameConstDbLocal/ChaCreateSelectedJobRootClass` ×1 selectedJobRootClass(1,1,bomby)
- `/GameConstDbLocal/Couple` ×1 coupleId(1,1,3.5e+07~3.5e+07)
- `/GameConstDbLocal/NameMbcsLength` ×1 
- `/GameConstDbLocal/NameMbcsLength/Len` ×2 type(2,2,base/guild) min(2,1,4~4) max(2,2,12~16)
- `/GameConstDbLocal/ChaItemList` ×1 text 
- `/GameConstDbLocal/ChaItemList/DefaultItems` ×1 text 
- `/GameConstDbLocal/ChaItemList/DefaultItems/UpperItem` ×1 maleId(1,1,2.0101e+08~2.0101e+08) femaleId(1,1,2.0101e+08~2.0101e+08)
- `/GameConstDbLocal/ChaItemList/DefaultItems/LowerItem` ×1 maleId(1,1,2.0102e+08~2.0102e+08) femaleId(1,1,2.0102e+08~2.0102e+08)
- `/GameConstDbLocal/ChaItemList/SkinItems` ×6 job(6,6,none/vampire/guarder)
- `/GameConstDbLocal/ChaItemList/SkinItems/Item` ×8 skinId(8,4,2.5111e+08~2.5111e+08)
- `/GameConstDbLocal/ChaItemList/FaceItems` ×6 job(6,6,none/vampire/guarder)
- `/GameConstDbLocal/ChaItemList/FaceItems/Item` ×10 maleId(10,10,2.5113e+08~2.51132e+08) femaleId(10,9,2.5113e+08~2.51132e+08)
- `/GameConstDbLocal/ChaItemList/FaceTones` ×6 job(6,6,none/vampire/guarder)
- `/GameConstDbLocal/ChaItemList/FaceTones/Item` ×10 maleId(10,3,blue/black/red) femaleId(10,3,red/black/blue)
- `/GameConstDbLocal/ChaItemList/HairItems` ×6 job(6,6,none/vampire/guarder)
- `/GameConstDbLocal/ChaItemList/HairItems/Item` ×10 maleId(10,10,2.51101e+08~2.51102e+08) femaleId(10,10,2.51101e+08~2.51102e+08)
- `/GameConstDbLocal/ChaItemList/HairTones` ×6 job(6,6,none/vampire/guarder)
- `/GameConstDbLocal/ChaItemList/HairTones/Item` ×7 toneId(7,5,black/brown/gold)
- `/GameConstDbLocal/WorldDropCountProbList` ×1 text 
- `/GameConstDbLocal/WorldDropCountProbList/WorldDropCountProb` ×1 mapGroupId(1,1,n0)
- `/GameConstDbLocal/WorldDropCountProbList/WorldDropCountProb/Prob` ×90 difficulty(90,5,0~4) rank(90,3,normal/veteran/chief) count(90,6,0~5) value(90,13,F0.964/F0.036/F0.0)
- `/GameConstDbLocal/WorldItemDropTableList` ×1 text 
- `/GameConstDbLocal/WorldItemDropTableList/WorldItemDropTable` ×8 mapGroupId(8,8,n1/n2/n3)
- `/GameConstDbLocal/WorldItemDropTableList/WorldItemDropTable/WorldItemDropType` ×56 type(56,7,rankNormal/rankVeteran/rankChief)
- `/GameConstDbLocal/WorldItemDropTableList/WorldItemDropTable/WorldItemDropType/Prob` ×518 weaponGrade(163,4,common/uncommon/rare) pb(518,72,F0.0922/F0.0526/F0.0042) armorGrade(171,4,common/uncommon/rare) ornamentGrade(144,3,uncommon/rare/epic) itemClass(40,2,potion/food)
- `/GameConstDbLocal/WorldItemDropNeGradeProb` ×1 
- `/GameConstDbLocal/WorldItemDropNeGradeProb/Prob` ×6 grade(6,6,common/uncommon/rare) value(6,5,F0.950/F0.035/F0.010)
- `/GameConstDbLocal/WorldDropLevelRange` ×1 
- `/GameConstDbLocal/WorldDropLevelRange/LevelRange` ×20 weaponGrade(6,6,common/uncommon/rare) levelRange(20,2,5 5/3 3) armorGrade(6,6,common/uncommon/rare) ornamentGrade(6,6,common/uncommon/rare) itemClass(2,2,potion/food)
- `/GameConstDbLocal/OverlayDecomposeConst` ×1 text expireSetCheck(1,1,true)
- `/GameConstDbLocal/OverlayDecomposeConst/MagicStoneCountPbTable` ×1 
- `/GameConstDbLocal/OverlayDecomposeConst/MagicStoneCountPbTable/CountPb` ×2 count(2,2,1~2) pb(2,2,F1.0/F0.0)
- `/GameConstDbLocal/OverlayDecomposeConst/MagicStoneGradePbTable` ×1 text 
- `/GameConstDbLocal/OverlayDecomposeConst/MagicStoneGradePbTable/OrderGroup` ×2 orderIdx(2,2,0~1)
- `/GameConstDbLocal/OverlayDecomposeConst/MagicStoneGradePbTable/OrderGroup/GradePb` ×4 grade(4,3,1~3) pb(4,4,F0.86/F0.22/F0.02)
- `/GameConstDbLocal/OverlayDecomposeConst/MagicStoneDustCountPbTable` ×1 
- `/GameConstDbLocal/OverlayDecomposeConst/MagicStoneDustCountPbTable/CountPb` ×3 count(3,3,4~6) pb(3,3,F0.5/F0.3/F0.2)
- `/GameConstDbLocal/MagicStoneUpgrade` ×1 
- `/GameConstDbLocal/MagicStoneUpgrade/UpgradePb` ×9 grade(9,9,1~9) pbUp(9,9,F0.92/F0.87/F0.82) pbSame(9,7,F0.08/F0.0845/F0.099) pbDown(9,9,F0.0/F0.0455/F0.081) pbBreak(9,4,F0.0/F0.28/F0.375) downLv(9,5,0~5) requireItemId(9,1,2.0489e+08~2.0489e+08) requireItemCount(9,1,1~1)
- `/GameConstDbLocal/DecomposeMagicStone` ×1 rewardItem(1,1,2.0489e+08~2.0489e+08)
- `/GameConstDbLocal/DecomposeMagicStone/CountPb` ×3 count(3,3,3~5) pb(3,2,F0.4/F0.3)
- `/GameConstDbLocal/GuildBonusList` ×1 buffGid(1,1,1.018e+06~1.018e+06)
- `/GameConstDbLocal/GuildBonusList/GuildBonus` ×5 memberCount(5,5,10~50) buffId(5,5,1.018e+06~1.018e+06) gnameColor(5,5,137 255 173 255/172 174 255 255/237 164 255 255)
- `/GameConstDbLocal/MonsterInvasionInfo` ×1 randomPlayCountInDay(1,1,0 2) randomPlayChannelCount(1,1,1 1) expectPlayTime(1,1,30~30) reactorLifeTime(1,1,600000~600000) spawnChannelId(1,1,3~3) spawnBossRadius(1,1,0~0) spawnMiniBossRadius(1,1,50~50) spawnVeteranRadius(1,1,100~100)
- `/GameConstDbLocal/MonsterInvasionInfo/PlayTime` ×1 totalStartTime(1,1,+0T19:00:00) totalEndTime(1,1,+0T22:00:00)
- `/GameConstDbLocal/MonsterInvasionInfo/PlayTime/TimeInSet` ×2 playId(2,2,1~2) startTime(2,2,+0T10:00:00/+0T14:00:00) endTime(2,2,+0T13:00:00/+0T17:00:00)
- `/GameConstDbLocal/MonsterInvasionInfo/SpawnTable` ×1 
- `/GameConstDbLocal/MonsterInvasionInfo/SpawnTable/each` ×7 userCount(7,7,0~1200) boss(7,1,1~1) miniBoss(7,7,1~7) veteran(7,7,1~11)

## @kr/GameConstDb_StarDrop.bml.xml  (root `GameConstDb_StarDrop`, 44612 B xml)
- `/GameConstDb_StarDrop` ×1 text 
- `/GameConstDb_StarDrop/StarItemDropTableList` ×1 
- `/GameConstDb_StarDrop/StarItemDropTableList/StarItemDropTable` ×8 text isAllStar(1,1,true) mapGroupId(7,7,n1/n2/n3)
- `/GameConstDb_StarDrop/StarItemDropTableList/StarItemDropTable/StarItemDrop` ×36 text minLevel(36,11,10~78) minLevelPb(36,12,F0.0002/F0.0000001/F0.002) maxLevel(36,8,36~100) maxLevelPb(36,14,F0.0002/F0.0000001/F0.002) countryCode(18,1,kr)
- `/GameConstDb_StarDrop/StarItemDropTableList/StarItemDropTable/StarItemDrop/Item` ×1150 id(1150,200+,2.0101e+08~2.53102e+08)

## @kr/HdUnlimitedArenaTable.bml.xml  (root `HdUnlimitedArenaTable`, 3633 B xml)
- `/HdUnlimitedArenaTable` ×1 
- `/HdUnlimitedArenaTable/HdUnlimitedArena` ×1 id(1,1,1~1) name(1,1,무제한 투기장) minLevel(1,1,1~1) maxLevel(1,1,0~0) playerLimitCount(1,1,300~300) instanceLimitCount(1,1,0~0) playTime(1,1,0~0) respawnTime(1,1,5000~5000) immobilityDurationRatio(1,1,0.5~0.5) levelAdjust(1,1,0~0) enemyTeamFxOpacity(1,1,0.6~0.6) cancelActivityWhenDamaged(1,1,true)
- `/HdUnlimitedArenaTable/HdUnlimitedArena/JobDamageVector` ×1 
- `/HdUnlimitedArenaTable/HdUnlimitedArena/JobDamageVector/JobDamage` ×54 jobClass(54,54,cadetFighter/cadetMagician/cadetArcher) ratio(54,3,0.04~0.05)
- `/HdUnlimitedArenaTable/HdUnlimitedArena/LevelDamageVector` ×1 
- `/HdUnlimitedArenaTable/HdUnlimitedArena/LevelDamageVector/LevelDamage` ×3 level(3,3,1~200) ratio(3,1,1~1)
- `/HdUnlimitedArenaTable/HdUnlimitedArena/PlayDataVector` ×1 
- `/HdUnlimitedArenaTable/HdUnlimitedArena/PlayDataVector/HdUnlimitedArenaData` ×1 countryCode(1,1,kr)

## @kr/IllustBookTable.bml.xml  (root `IllustBookTable`, 20 B xml)
- `/IllustBookTable` ×1 

## @kr/ItemStatCalcDb.bml.xml  (root `ItemStatCalcDb`, 10822 B xml)
- `/ItemStatCalcDb` ×1 physDefenseIncrement_Metal(1,1,12.16~12.16) physDefenseIncrement_Cloth(1,1,3.8~3.8) physDefenseIncrement_SoftLeather(1,1,5.7~5.7) physDefenseIncrement_HardLeather(1,1,7.6~7.6) physDefenseInit_Metal(1,1,63.84~63.84) physDefenseInit_Cloth(1,1,19.2~19.2) physDefenseInit_SoftLeather(1,1,29.3~29.3) physDefenseInit_HardLeather(1,1,39.4~39.4) spellDefenseIncrement_Metal(1,1,0~0) spellDefenseIncrement_Cloth(1,1,5.7~5.7) spellDefenseIncrement_SoftLeather(1,1,1.9~1.9) spellDefenseIncrement_HardLeather(1,1,0~0) spellDefenseInit_Metal(1,1,0~0) spellDefenseInit_Cloth(1,1,24.3~24.3) spellDefenseInit_SoftLeather(1,1,8.1~8.1) spellDefenseInit_HardLeather(1,1,0~0) defenseModRateEquipSlot_Cap(1,1,0.25~0.25) d
- `/ItemStatCalcDb/DamageModRate` ×1 dpsModRate_Onehand(1,1,1~1) dpsModRate_Twohand(1,1,1.3~1.3) dpsModRate_Subhand(1,1,0.3~0.3) dpsModRate_Throw(1,1,0.9~0.9) dpsModRate_Longbow(1,1,1~1) dpsModRate_LevelPlusConst(1,1,28.8~28.8) spellDamageModRate_LevelPlusConst(1,1,14.032~14.032)
- `/ItemStatCalcDb/DamageModRate/DamageModRate_LevelMulti` ×4 type(4,2,dps/spellDamage) levelRange(4,2,0 66/66 200) value(4,4,1.0556~3.9)
- `/ItemStatCalcDb/ItemValueModRate` ×1 itemValueModRateEquipSlot_Cap(1,1,0.75~0.75) itemValueModRateEquipSlot_Upper(1,1,1~1) itemValueModRateEquipSlot_Lower(1,1,0.75~0.75) itemValueModRateEquipSlot_Foot(1,1,0.5~0.5) itemValueModRateEquipSlot_Glove(1,1,0.5~0.5) itemValueModRateEquipSlot_Back(1,1,0.2~0.2) itemValueModRateEquipSlot_SubHand(1,1,0.5~0.5) itemValueModRate_Onehand(1,1,0.5~0.5) itemValueModRate_Twohand(1,1,1~1) itemValueModRate_Subhand(1,1,0.5~0.5) itemValueModRate_Throw(1,1,1~1) itemValueModRate_Longbow(1,1,1~1) itemValueModRate_Necklace(1,1,0.3~0.3) itemValueModRate_Ring(1,1,0.3~0.3) itemValueModRate_Ear(1,1,0.3~0.3) itemValue_StatInit_AllEquip(1,1,5.6~5.6) itemValueModRate_Common(1,1,0~0) itemValueModRate_Uncommon(1,1
- `/ItemStatCalcDb/ItemValueModRate/ItemValue_StatIncrement` ×2 levelRange(2,2,0 66/66 200) value(2,2,6.4~7.7)
- `/ItemStatCalcDb/ItemDefaultPriceModRate` ×1 text 
- `/ItemStatCalcDb/ItemDefaultPriceModRate/ItemRange` ×77 startId(77,77,2.01011e+08~2.01538e+08) endId(77,77,2.01012e+08~2.01538e+08) rate(77,1,0.4~0.4)

## @kr/JobClassDb.bml.xml  (root `JobClassDb`, 541177 B xml)
- `/JobClassDb` ×1 
- `/JobClassDb/AttrTable` ×1 
- `/JobClassDb/AttrTable/AttrTable_fighter` ×1 maxHpFactor(1,1,8~8)
- `/JobClassDb/AttrTable/AttrTable_fighter/AttrTable` ×200 str(200,200+,52~486) itl(200,84,9~92) dex(200,195,28~268) agi(200,167,21~201) sta(200,169,22~209)
- `/JobClassDb/AttrTable/AttrTable_magician` ×1 maxHpFactor(1,1,5~5)
- `/JobClassDb/AttrTable/AttrTable_magician/AttrTable` ×200 str(200,166,19~184) itl(200,200+,54~502) dex(200,193,28~268) agi(200,143,17~159) sta(200,128,15~142)
- `/JobClassDb/AttrTable/AttrTable_archer` ×1 maxHpFactor(1,1,5.5~5.5)
- `/JobClassDb/AttrTable/AttrTable_archer/AttrTable` ×200 str(200,176,26~243) itl(200,84,9~92) dex(200,200+,51~478) agi(200,186,27~251) sta(200,166,20~192)
- `/JobClassDb/AttrTable/AttrTable_rogue` ×1 maxHpFactor(1,1,6~6)
- `/JobClassDb/AttrTable/AttrTable_rogue/AttrTable` ×200 str(200,185,27~251) itl(200,84,9~92) dex(200,194,28~268) agi(200,200+,51~478) sta(200,150,18~167)
- `/JobClassDb/AttrTable/AttrTable_vampire` ×1 maxHpFactor(1,1,8~8)
- `/JobClassDb/AttrTable/AttrTable_vampire/AttrTable` ×200 str(200,200+,52~486) itl(200,84,9~92) dex(200,195,28~268) agi(200,167,21~201) sta(200,169,22~209)
- `/JobClassDb/AttrTable/AttrTable_guarder` ×1 maxHpFactor(1,1,8~8)
- `/JobClassDb/AttrTable/AttrTable_guarder/AttrTable` ×200 str(200,200+,52~486) itl(200,84,9~92) dex(200,195,28~268) agi(200,167,21~201) sta(200,169,22~209)
- `/JobClassDb/AttrTable/AttrTable_erif` ×1 maxHpFactor(1,1,8~8)
- `/JobClassDb/AttrTable/AttrTable_erif/AttrTable` ×200 str(200,169,22~209) itl(200,84,9~92) dex(200,195,28~268) agi(200,167,21~201) sta(200,200+,52~486)
- `/JobClassDb/AttrTable/AttrTable_aron` ×1 maxHpFactor(1,1,8~8)
- `/JobClassDb/AttrTable/AttrTable_aron/AttrTable` ×200 str(200,200+,52~486) itl(200,84,9~92) dex(200,195,28~268) agi(200,167,21~201) sta(200,169,22~209)
- `/JobClassDb/AttrTable/AttrTable_bomby` ×1 maxHpFactor(1,1,6~6)
- `/JobClassDb/AttrTable/AttrTable_bomby/AttrTable` ×200 str(200,128,15~142) itl(200,200+,54~502) dex(200,193,28~268) agi(200,166,19~184) sta(200,143,17~159)
- `/JobClassDb/SkillLearn` ×1 
- `/JobClassDb/SkillLearn/SkillSchool_fighter` ×1 text 
- `/JobClassDb/SkillLearn/SkillSchool_fighter/LearnSkillClass` ×68 reqJobClass(68,6,cadetFighter/regularFighter/warrior) sclass(68,68,2.01e+06~2.0111e+06) reqSpentSkillPoint(63,12,3~146) reqSkId(10,10,2010002 4/2010003 4/2010108 3) exclusiveSclass(4,4,2.0111e+06~2.0111e+06)
- `/JobClassDb/SkillLearn/SkillSchool_fighter/LearnSkillClass/SkillLearnReq` ×1111 skillPoint(1111,3,0~2) level(1111,100,1~100)
- `/JobClassDb/SkillLearn/SkillSchool_magician` ×1 text 
- `/JobClassDb/SkillLearn/SkillSchool_magician/LearnSkillClass` ×73 reqJobClass(73,6,cadetMagician/regularMagician/sorcerer) sclass(73,72,2.02e+06~2.0211e+06) reqSpentSkillPoint(68,11,3~146) reqSkId(22,22,2020003 4/2020005 4/2020010 4) exclusiveSclass(4,4,2.0211e+06~2.0211e+06)
- `/JobClassDb/SkillLearn/SkillSchool_magician/LearnSkillClass/SkillLearnReq` ×1144 skillPoint(1144,3,0~2) level(1144,100,1~100)
- `/JobClassDb/SkillLearn/SkillSchool_archer` ×1 text 
- `/JobClassDb/SkillLearn/SkillSchool_archer/LearnSkillClass` ×74 reqJobClass(74,6,cadetArcher/regularArcher/hunter) sclass(74,74,2.03e+06~2.05e+06) reqSpentSkillPoint(66,11,2~146) reqSkId(14,12,2030004 4/2030009 5/2030125 1) exclusiveSclass(4,4,2.0311e+06~2.0311e+06)
- `/JobClassDb/SkillLearn/SkillSchool_archer/LearnSkillClass/SkillLearnReq` ×1064 skillPoint(1064,3,0~2) level(1064,100,1~100)
- `/JobClassDb/SkillLearn/SkillSchool_rogue` ×1 text 
- `/JobClassDb/SkillLearn/SkillSchool_rogue/LearnSkillClass` ×71 reqJobClass(71,6,cadetRogue/regularRogue/thief) sclass(71,71,2.04e+06~2.0411e+06) reqSpentSkillPoint(66,11,3~146) reqSkId(11,11,2040002 4/2040003 3/2040006 1) exclusiveSclass(4,4,2.0411e+06~2.0411e+06)
- `/JobClassDb/SkillLearn/SkillSchool_rogue/LearnSkillClass/SkillLearnReq` ×1190 skillPoint(1190,3,0~2) level(1190,97,1~100)
- `/JobClassDb/SkillLearn/SkillSchool_vampire` ×1 text 
- `/JobClassDb/SkillLearn/SkillSchool_vampire/LearnSkillClass` ×32 reqJobClass(32,3,cadetVampire/regularVampire/magnumVampire) sclass(32,32,2.15e+06~2.15101e+06) reqSpentSkillPoint(27,7,3~60)
- `/JobClassDb/SkillLearn/SkillSchool_vampire/LearnSkillClass/SkillLearnReq` ×344 skillPoint(344,2,0~1) level(344,70,1~70)
- `/JobClassDb/SkillLearn/SkillSchool_guarder` ×1 text 
- `/JobClassDb/SkillLearn/SkillSchool_guarder/LearnSkillClass` ×27 reqJobClass(27,3,cadetGuarder/regularGuarder/thunderGuarder) sclass(27,27,2.16e+06~2.161e+06) reqSpentSkillPoint(22,7,3~60)
- `/JobClassDb/SkillLearn/SkillSchool_guarder/LearnSkillClass/SkillLearnReq` ×287 skillPoint(287,2,0~1) level(287,70,1~70)
- `/JobClassDb/SkillLearn/SkillSchool_erif` ×1 text 
- `/JobClassDb/SkillLearn/SkillSchool_erif/LearnSkillClass` ×26 reqJobClass(26,3,cadetErif/regularErif/masterErif) sclass(26,26,2.17e+06~2.171e+06) reqSpentSkillPoint(21,8,2~60)
- `/JobClassDb/SkillLearn/SkillSchool_erif/LearnSkillClass/SkillLearnReq` ×285 skillPoint(285,2,0~1) level(285,70,1~70)
- `/JobClassDb/SkillLearn/SkillSchool_aron` ×1 text 
- `/JobClassDb/SkillLearn/SkillSchool_aron/LearnSkillClass` ×14 reqJobClass(14,1,roseAron) sclass(14,14,2.18e+06~2.181e+06) reqSpentSkillPoint(12,3,0~8)
- `/JobClassDb/SkillLearn/SkillSchool_aron/LearnSkillClass/SkillLearnReq` ×303 skillPoint(303,2,0~1) level(303,71,30~100)
- `/JobClassDb/SkillLearn/SkillSchool_bomby` ×1 text 
- `/JobClassDb/SkillLearn/SkillSchool_bomby/LearnSkillClass` ×14 reqJobClass(14,1,blastBomby) sclass(14,14,2.19e+06~2.191e+06) reqSpentSkillPoint(12,3,0~8) reqSkId(1,1,2190004 5)
- `/JobClassDb/SkillLearn/SkillSchool_bomby/LearnSkillClass/SkillLearnReq` ×303 skillPoint(303,2,0~1) level(303,71,30~100)
- `/JobClassDb/InitInven` ×1 
- `/JobClassDb/InitInven/Inven_fighter` ×1 text 
- `/JobClassDb/InitInven/Inven_fighter/Equip` ×4 male(4,4,2.01011e+08~2.01381e+08) female(4,4,2.01011e+08~2.01381e+08)
- `/JobClassDb/InitInven/Inven_fighter/Bag` ×5 itemId(5,5,2.0301e+08~2.0601e+08) count(5,3,1~5)
- `/JobClassDb/InitInven/Inven_magician` ×1 text 
- `/JobClassDb/InitInven/Inven_magician/Equip` ×4 male(4,4,2.01012e+08~2.01402e+08) female(4,4,2.01012e+08~2.01402e+08)
- `/JobClassDb/InitInven/Inven_magician/Bag` ×5 itemId(5,5,2.0301e+08~2.0601e+08) count(5,3,1~5)
- `/JobClassDb/InitInven/Inven_archer` ×1 text 
- `/JobClassDb/InitInven/Inven_archer/Equip` ×4 male(4,4,2.01013e+08~2.01333e+08) female(4,4,2.01013e+08~2.01333e+08)
- `/JobClassDb/InitInven/Inven_archer/Bag` ×6 itemId(6,6,2.0301e+08~2.0601e+08) count(6,4,1~600)
- `/JobClassDb/InitInven/Inven_rogue` ×1 text 
- `/JobClassDb/InitInven/Inven_rogue/Equip` ×4 male(4,4,2.01014e+08~2.01414e+08) female(4,4,2.01014e+08~2.01414e+08)
- `/JobClassDb/InitInven/Inven_rogue/Bag` ×5 itemId(5,5,2.0301e+08~2.0601e+08) count(5,3,1~5)
- `/JobClassDb/InitInven/Inven_vampire` ×1 text 
- `/JobClassDb/InitInven/Inven_vampire/Equip` ×10 male(10,10,2.01015e+08~2.5112e+08) female(10,10,2.01015e+08~2.5112e+08)
- `/JobClassDb/InitInven/Inven_vampire/Bag` ×5 itemId(5,5,2.0301e+08~2.0601e+08) count(5,3,1~5)
- `/JobClassDb/InitInven/Inven_guarder` ×1 text 
- `/JobClassDb/InitInven/Inven_guarder/Equip` ×10 male(10,10,2.01016e+08~2.5112e+08) female(10,10,2.01016e+08~2.5112e+08)
- `/JobClassDb/InitInven/Inven_guarder/Bag` ×5 itemId(5,5,2.0301e+08~2.0601e+08) count(5,3,1~5)
- `/JobClassDb/InitInven/Inven_erif` ×1 text 
- `/JobClassDb/InitInven/Inven_erif/Equip` ×8 male(8,8,2.01017e+08~2.5104e+08) female(8,8,2.01017e+08~2.5104e+08)
- `/JobClassDb/InitInven/Inven_erif/Bag` ×5 itemId(5,5,2.0301e+08~2.0601e+08) count(5,3,1~5)
- `/JobClassDb/InitInven/Inven_aron` ×1 text 
- `/JobClassDb/InitInven/Inven_aron/Equip` ×8 male(8,8,2.01011e+08~2.51091e+08) female(8,8,2.01011e+08~2.51091e+08)
- `/JobClassDb/InitInven/Inven_aron/Bag` ×5 itemId(5,5,2.0301e+08~2.0601e+08) count(5,3,1~5)
- `/JobClassDb/InitInven/Inven_bomby` ×1 text 
- `/JobClassDb/InitInven/Inven_bomby/Equip` ×10 male(10,10,2.01012e+08~2.51391e+08) female(10,10,2.01012e+08~2.51391e+08)
- `/JobClassDb/InitInven/Inven_bomby/Bag` ×5 itemId(5,5,2.0301e+08~2.0601e+08) count(5,3,1~5)
- `/JobClassDb/InitialQuickSlot` ×1 
- `/JobClassDb/InitialQuickSlot/QuickSlotList_fighter` ×1 
- `/JobClassDb/InitialQuickSlot/QuickSlotList_fighter/QuickSlot` ×8 slotIdx(8,8,0~11) type(8,2,skill/item) cmdId(8,8,2.01e+06~2.03021e+08)
- `/JobClassDb/InitialQuickSlot/QuickSlotList_magician` ×1 
- `/JobClassDb/InitialQuickSlot/QuickSlotList_magician/QuickSlot` ×8 slotIdx(8,8,0~11) type(8,2,skill/item) cmdId(8,8,2.02e+06~2.03021e+08)
- `/JobClassDb/InitialQuickSlot/QuickSlotList_archer` ×1 
- `/JobClassDb/InitialQuickSlot/QuickSlotList_archer/QuickSlot` ×8 slotIdx(8,8,0~11) type(8,2,skill/item) cmdId(8,8,2.03e+06~2.03021e+08)
- `/JobClassDb/InitialQuickSlot/QuickSlotList_rogue` ×1 
- `/JobClassDb/InitialQuickSlot/QuickSlotList_rogue/QuickSlot` ×8 slotIdx(8,8,0~11) type(8,2,skill/item) cmdId(8,8,2.04e+06~2.03021e+08)
- `/JobClassDb/InitialQuickSlot/QuickSlotList_vampire` ×1 
- `/JobClassDb/InitialQuickSlot/QuickSlotList_vampire/QuickSlot` ×8 slotIdx(8,8,0~11) type(8,2,skill/item) cmdId(8,8,2.15e+06~2.03021e+08)
- `/JobClassDb/InitialQuickSlot/QuickSlotList_guarder` ×1 
- `/JobClassDb/InitialQuickSlot/QuickSlotList_guarder/QuickSlot` ×8 slotIdx(8,8,0~11) type(8,2,skill/item) cmdId(8,8,2.16e+06~2.03021e+08)
- `/JobClassDb/InitialQuickSlot/QuickSlotList_erif` ×1 
- `/JobClassDb/InitialQuickSlot/QuickSlotList_erif/QuickSlot` ×8 slotIdx(8,8,0~11) type(8,2,skill/item) cmdId(8,8,2.17e+06~2.03021e+08)
- `/JobClassDb/InitialQuickSlot/QuickSlotList_aron` ×1 
- `/JobClassDb/InitialQuickSlot/QuickSlotList_aron/QuickSlot` ×8 slotIdx(8,8,0~11) type(8,2,skill/item) cmdId(8,8,2.18e+06~2.03021e+08)
- `/JobClassDb/InitialQuickSlot/QuickSlotList_bomby` ×1 
- `/JobClassDb/InitialQuickSlot/QuickSlotList_bomby/QuickSlot` ×8 slotIdx(8,8,0~11) type(8,2,skill/item) cmdId(8,8,2.19e+06~2.03021e+08)
- `/JobClassDb/EquipableItemsList` ×1 
- `/JobClassDb/EquipableItemsList/EquipableItems` ×54 jobClass(54,54,cadetFighter/regularFighter/warrior) mainWeapons(54,13,sword/sword, axe/sword, axe, mace, sword2, axe2, mace2, polearm, spear)
- `/JobClassDb/StartPoint` ×1 
- `/JobClassDb/StartPoint/StartPoint_aron` ×1 jobClass(1,1,roseAron) stop(1,1,10~10) level(1,1,30~30)
- `/JobClassDb/StartPoint/StartPoint_bomby` ×1 jobClass(1,1,blastBomby) stop(1,1,10~10) level(1,1,30~30)

## @kr/LatentAbilityDb.bml.xml  (root `LatentAbilityDb`, 59556 B xml)
- `/LatentAbilityDb` ×1 enableCc(1,1,kr;th;jp;aa)
- `/LatentAbilityDb/EnableSlotType` ×1 cc(1,1,kr;th;no) part(1,1,cap;glove;upper;lower;back;foot;mainHand)
- `/LatentAbilityDb/UpgradeTable` ×1 text cc(1,1,kr;jp;th;no)
- `/LatentAbilityDb/UpgradeTable/Pb` ×2 value(2,2,F0.3/F0.2)
- `/LatentAbilityDb/AcquireTable` ×1 text cc(1,1,kr;jp;th)
- `/LatentAbilityDb/AcquireTable/GradeGroup` ×3 text value(3,3,c/b/a)
- `/LatentAbilityDb/AcquireTable/GradeGroup/Step` ×6 text value(6,3,1~3)
- `/LatentAbilityDb/AcquireTable/GradeGroup/Step/option` ×539 type(539,24,str/itl/dex) equipLevel(539,11,0~10/11~20/21~30) acquireValue(539,68,11~19/13~22/15~25) activeWeight(539,1,1~1) part(259,7,upper;cap;glove;lower;foot/mainHand/upper;lower)

## @kr/LevelDb.bml.xml  (root `LevelDb`, 11169 B xml)
- `/LevelDb` ×1 
- `/LevelDb/xp` ×200 level(200,200+,1~200) maxMobXp(200,200+,5~703185) ev(200,200+,17~5000) wd(200,11,0.8~1)

## @kr/MapDb.bml.xml  (root `MapDb`, 77054 B xml)
- `/MapDb` ×1 
- `/MapDb/MapGroup` ×104 id(104,104,n1/n2/n3) name(104,90,에버그린/이타카/리버런) desc(104,83,이타카의 달. 모든 여행자들의 고향./늘 푸른 하늘이 아름다운 별. 하지만 무서운 화산의 별./산과 운하와 왕의 별. 사람들이 그 모습을 바꾸어버린 별.) wayPointLimitLevel(5,5,7~64)
- `/MapDb/MapGroup/Map` ×455 id(224,41,1~41) name(455,200+,별내림 천문대/겸손한 사원/붙박이 야영지) path(455,200+,Map/Evergreen/A1/Map/Evergreen/A2/Map/Evergreen/T1) rebirthMapId(454,25,n1:3/n1:7/n2:1) levelRange(112,83,1 2/1 3/3 5) openMapType(356,3,always/veil/visit) cannotMoveByWarpItem(102,1,true) town(14,1,true) openMapFlagIdx(147,138,1~141) linkMapId(153,57,n1:7/n2:1/n2:5) layer(231,25,1~25) variant(231,4,1~4) mapBuffId(2,2,1.01307e+06~1.02301e+06) cannnotMoveByWarpItem(14,1,true) openMapTyle(1,1,veil)

## @kr/MonsterCardSetup.bml.xml  (root `MonsterCardSetup`, 6055 B xml)
- `/MonsterCardSetup` ×1 text enableCc(1,1,aa;kr;jp;th) defaultMaxLevel(1,1,7 10) dropDisabledMapId(1,1,i50;i51;i52;i53;i54;i55;i56;i58;i59;i60;i61;i70;i71;n8:5) maxInvenCount(1,1,75~75)
- `/MonsterCardSetup/DeckSlots` ×1 text 
- `/MonsterCardSetup/DeckSlots/DeckSlot` ×8 idx(8,8,0~7) type(8,1,star) pos(8,8,9 55/19 138/80 75) starId(8,8,1~8) openLevel(7,7,10~80)
- `/MonsterCardSetup/EnhanceCostPerLevel` ×1 defaultCost(1,1,5000~5000)
- `/MonsterCardSetup/EnhanceCostPerLevel/Cost` ×5 rank(5,5,normal/veteran/chief) value(5,5,5000~30000)
- `/MonsterCardSetup/EnhanceInfo` ×1 bigSuccessPb(1,1,F0.07) bigSuccessAcquireRatio(1,1,1.5~1.5) consumeXpRateSame(1,1,0.5~0.5) consumeXpRateDiff(1,1,0.05~0.05)
- `/MonsterCardSetup/EnhanceInfo/XpTable` ×5 cardRank(5,5,normal/veteran/chief)
- `/MonsterCardSetup/EnhanceInfo/XpTable/xp` ×105 lv(105,21,0~20) accumXp(105,97,50~109750)

## @kr/MonsterCardTable.bml.xml  (root `MonsterCardTable`, 178085 B xml)
- `/MonsterCardTable` ×1 
- `/MonsterCardTable/MonsterCard` ×101 id(101,101,1~101) name(101,101,파란슬라임/흘기기 뱀/하얀 피위) monsterId(101,101,3.01e+06~3.08804e+06) rank(101,5,normal/boss/miniBoss) dropPb(95,17,P10485/P14680/P31457) goldPb(101,2,P52428/P62914) monsterStory(101,101,보자마자 젤리가 먹고 싶어지는 마력의 몬스터. 하지만 슬라임은 먹을 수 없습니다./흘기기 뱀의 눈빛은 팔뚝에 소름을 돋게 합니다. 연구에 따르면 자신보다 몸집이 작은 짐승을 눈빛으로 움직일 /하얀 피위는 위협적인 적이 나타나면 뒤통수에서 자라는 굵고 붉은 깃털을 던져 적을 무찌릅니다. 다만 너무 많) devComment(101,13,20130523/한국/몬스터카드/20130620/한국/몬스터카드2차/20130620/한국/몬스터카드2차 ) statsLink(26,13,1~67) naxLevel(2,2,4~5) gaxLevel(2,2,5~7) skillStatsLink(1,1,14~14)
- `/MonsterCardTable/MonsterCard/Stats` ×75 
- `/MonsterCardTable/MonsterCard/Stats/CardStat` ×915 level(915,20,1~20)
- `/MonsterCardTable/MonsterCard/Stats/CardStat/Stats` ×915 
- `/MonsterCardTable/MonsterCard/Stats/CardStat/Stats/S` ×1588 t(1588,13,sta/agi/dex) v(1588,76,-15~200)
- `/MonsterCardTable/MonsterCard/SkillStats` ×35 
- `/MonsterCardTable/MonsterCard/SkillStats/CardSkillStat` ×120 sclass(85,70,2.01e+06~2.19e+06) base(85,9,0.01~0.1) increment(85,5,0 0.01/0.01 0.01/0 0.02) pb(120,25,P20971/P985661/P31457)

## @kr/MonsterInvasionTable.bml.xml  (root `MonsterInvasionTable`, 5037 B xml)
- `/MonsterInvasionTable` ×1 
- `/MonsterInvasionTable/MonsterInvasion` ×21 id(21,21,7~27) name(21,21,이타카 신음하는 농장/이타카 하얀바다자리/이타카 잿가루 언덕) mapId(21,21,n2:7/n2:9/n2:14) difficulty(21,3,1~3) spawnBossReactorId(21,3,1.50002e+07~1.50002e+07) spawnMiniBossReactorId(21,3,1.50002e+07~1.50002e+07) spawnVeteranReactorId(21,3,1.50002e+07~1.50002e+07) spawnFxReactorId(21,1,1.50002e+07~1.50002e+07) spawonPos(21,21,54 47/156 105/137 145)

## @kr/NewbieGuild.bml.xml  (root `NewbieGuild`, 434 B xml)
- `/NewbieGuild` ×1 gid(1,1,2.14748e+09~2.14748e+09) master(1,1,에버플래닛) gname(1,1,초보자 길드) notice(1,1,레벨 5~30이면 누구나 가입할 수 있는 초보자 길드입니다.) promote(1,1,레벨 5~30이면 누구나 가입할 수 있는 초보자 길드입니다.) enableCc(1,1,kr;jp;th;aa;)
- `/NewbieGuild/JoinCondition` ×1 minMaxLev(1,1,5 30) freeDays(1,1,3~3)
- `/NewbieGuild/BuffList` ×1 
- `/NewbieGuild/BuffList/Value` ×1 v(1,1,1.01801e+06~1.01801e+06)
- `/NewbieGuild/Etc` ×1 helperTooltipPopLevel(1,1,5~5)

## @kr/OxQuizTable.bml.xml  (root `OxQuizTable`, 19205 B xml)
- `/OxQuizTable` ×1 
- `/OxQuizTable/Q` ×90 question(90,90,신석기 시대에는 빗살무늬 토기를 만들어 사용하였다./강원도 양양과 서울 암사동에서는 신석기 시대 유적과 유물이 발견되었다./한반도에서는 구석기 시대부터 농사를 짓기 시작하였다.) answer(90,3,0~2) answerText(90,90,빗살무늬 토기는 바닥이 뾰족해서, 모래에 꽂아 고정해 사용하기 편했을 거야./유적지를 찾아가, 옛 사람들이 살던 흔적을 구경해 보는 건 어때?/농사는 신석기 시대가 끝날 무렵부터 시작됐어.)

## @kr/PartyEventTable.bml.xml  (root `PartyEventTable`, 2235 B xml)
- `/PartyEventTable` ×1 text 
- `/PartyEventTable/PartyEvent` ×5 id(5,5,801~10003) name(5,4,파티파티/2인파티 보너스/태국 파티경험치이벤트) devComment(5,5,테스트/파티시 붙는 경험치 버프/2014 01 23 발렌타인 데이)
- `/PartyEventTable/PartyEvent/PartyBonuses` ×5 
- `/PartyEventTable/PartyEvent/PartyBonuses/PartyBonus` ×8 text memberRange(8,6,2 3/2 2/3 3) pb(8,1,F1.0)
- `/PartyEventTable/PartyEvent/PartyBonuses/PartyBonus/MapIds` ×1 
- `/PartyEventTable/PartyEvent/PartyBonuses/PartyBonus/MapIds/Value` ×1 v(1,1,n1:1)
- `/PartyEventTable/PartyEvent/PartyBonuses/PartyBonus/BuffIds` ×8 
- `/PartyEventTable/PartyEvent/PartyBonuses/PartyBonus/BuffIds/Value` ×9 v(9,9,1.01802e+06~1.99971e+06)

## @kr/PcCafeDbLocal.bml.xml  (root `PcCafeDb`, 559 B xml)
- `/PcCafeDb` ×1 text 
- `/PcCafeDb/PcCafePremium` ×3 level(3,3,1~3) buffId(3,3,1.01903e+06~1.01903e+06)
- `/PcCafeDb/PcCafePremium/Item` ×3 itemId(3,2,2.03065e+08~2.03065e+08) count(3,1,1~1) expireDateDelta(3,1,d+0T01:00:00)

## @kr/PetDb.bml.xml  (root `PetDb`, 8710 B xml)
- `/PetDb` ×1 maxLevel(1,1,82~82) reviveItemId(1,1,2.03056e+08~2.03056e+08) sleepPb(1,1,F0.3) feedXpGainRatioByItemValue(1,1,0.8~0.8) maxMyPetsSize(1,1,12~12)
- `/PetDb/Life` ×1 text 
- `/PetDb/Life/PetTimer1` ×1 interval(1,1,257000~257000) param1(1,1,10~10) param2(1,1,20~20) param3(1,1,1~1) param4(1,1,3~3)
- `/PetDb/Life/PetTimer2` ×1 interval(1,1,40000~40000) param1(1,1,10~10) param2(1,1,30~30) param3(1,1,1~1) param4(1,1,2~2) param5(1,1,10~10)
- `/PetDb/Life/PetTimer3` ×1 interval(1,1,72000~72000) param1(1,1,2~2) param2(1,1,-1~-1)
- `/PetDb/Ability` ×1 text 
- `/PetDb/Ability/Normal` ×1 text 
- `/PetDb/Ability/Normal/none` ×1 
- `/PetDb/Ability/Normal/none/PetAbilityPb` ×8 type(8,2,itemPickUp/buffSupport) pb(8,2,F0.1/F0.2) param(7,7,1.0185e+06~1.01851e+06)
- `/PetDb/Ability/Normal/normal` ×1 
- `/PetDb/Ability/Normal/reinforce` ×1 
- `/PetDb/Ability/Normal/produce` ×1 
- `/PetDb/Ability/Cash` ×1 text 
- `/PetDb/Ability/Cash/none` ×1 
- `/PetDb/Ability/Cash/none/PetAbilityPb` ×8 type(8,2,itemPickUp/buffSupport) pb(8,2,F0.2/F0.15) param(7,7,1.0185e+06~1.01851e+06)
- `/PetDb/Ability/Cash/normal` ×1 
- `/PetDb/Ability/Cash/reinforce` ×1 
- `/PetDb/Ability/Cash/produce` ×1 
- `/PetDb/HunterGrow` ×1 xpGainRatio(1,1,0.9~0.9) limitLevel(1,1,82~82)
- `/PetDb/Compose` ×1 text 
- `/PetDb/Compose/PriceTable` ×1 text 
- `/PetDb/Compose/PriceTable/ReqStarDustForGrade` ×1 
- `/PetDb/Compose/PriceTable/ReqStarDustForGrade/Value` ×9 k(9,9,1~9) v(9,9,100~1400)
- `/PetDb/Compose/PriceTable/ReqStarDustForLevel` ×1 
- `/PetDb/Compose/PriceTable/ReqStarDustForLevel/Value` ×14 k(14,14,1~85) v(14,14,100~4500)
- `/PetDb/Compose/PriceTable/ReqMarbleForGrade` ×1 
- `/PetDb/Compose/PriceTable/ReqMarbleForGrade/Value` ×9 k(9,9,1~9) v(9,9,1000~46000)
- `/PetDb/Compose/PriceTable/ReqMarbleForLevel` ×1 
- `/PetDb/Compose/PriceTable/ReqMarbleForLevel/Value` ×14 k(14,14,1~85) v(14,14,300~260000)
- `/PetDb/Compose/XpGainTable` ×1 text bigSuccessPb(1,1,F0.3) bigSuccessRatio(1,1,2~2) xpGainBase(1,1,10000~10000) defaultXpGain(1,1,0.5~0.5)
- `/PetDb/Compose/XpGainTable/XpGain` ×9 materialGrade(9,9,1~9) ratio(9,9,0.5~0.8)
- `/PetDb/Compose/GradePbTable` ×1 defaultChancePb(1,1,F0.1) defaultBonusPb(1,1,F0)
- `/PetDb/Compose/GradePbTable/GradePb` ×9 grade(9,9,1~9) chancePb(8,8,F0.7/F0.65/F0.4) bonusPb(9,9,F0/F0.05/F0.1)
- `/PetDb/PlayWith` ×1 
- `/PetDb/PlayWith/Skills` ×1 
- `/PetDb/PlayWith/Skills/Skill` ×5 skId(5,5,2059824 1/2059825 1/2059826 1)
- `/PetDb/PlayWith/RewardItems` ×1 
- `/PetDb/PlayWith/RewardItems/PlayWithReward` ×4 requiredIntimacy(4,4,8~100)
- `/PetDb/PlayWith/RewardItems/PlayWithReward/ItemDelta` ×4 itemId(4,4,2.03065e+08~2.03065e+08) count(4,1,1~1)
- `/PetDb/PetEgg` ×1 petFoodItemId(1,1,2.0613e+08~2.0613e+08)
- `/PetDb/GoodByeMsg` ×1 title(1,1,버디몬이 보내는 작별 편지)
- `/PetDb/GoodByeMsg/entity` ×4 value(4,4,%1$s님, 나 너무 배가 고파...|.|.|.|.|.|아무래도 안되겠어.|우리는 안 맞는 거 같아.|그러니/아, 허기진다.||풀이라도 뜯어 먹을까?|재주껏 사냥이라도 해 볼까?||이대로는 안 되겠어.|%1$s! 내가/눈 앞이 핑핑 돈다!|날 이렇게 방치하다니!||그래, 인생은 혼자, 내 앞길은 내가 챙긴다!||난 먹이를 찾)

## @kr/PetTable.bml.xml  (root `PetTable`, 178149 B xml)
- `/PetTable` ×1 
- `/PetTable/Pet` ×60 id(60,60,1~20035) name(60,14,토토군/파랑 앵무새/꿀곰) monsterId(60,13,3.001e+06~3.07001e+06) description(60,54,1등급 토마토에게만 주어지는 특별한 힘을 받아 탄생한 토토군입니다.특히 이 토토는 요리의 재주가 뛰어납니다./1등급 토마토에게만 주어지는 특별한 힘을 받아 탄생한 토토군입니다./1등급 토마토에게만 주어지는 특별한 힘을 받아 탄생한 토토군입니다. 강력한 힘을 발휘하는데 재능이 있는 토토) devComment(60,37,생산(재료)2013 10 24/한국/pet/일반 2013 10 24//pet/강화형 2013 10 24//pet) type(52,2,produce/reinforce) produceableIntimacy(9,4,10~60) actWaitMs(17,4,120000 600000/1000 5000/120000 300000)
- `/PetTable/Pet/ProduceList` ×11 
- `/PetTable/Pet/ProduceList/PetProduceItem` ×87 grade(87,9,1~9) consumeIntimacy(81,11,5~60)
- `/PetTable/Pet/ProduceList/PetProduceItem/Item` ×87 itemId(87,59,2.03012e+08~2.04719e+08) forcibleBind(6,1,1~1) count(29,7,2~15)
- `/PetTable/Pet/ProduceList/PetProduceItem/Material` ×50 
- `/PetTable/Pet/ProduceList/PetProduceItem/Material/SimpleIdPresetCount` ×52 id(52,31,2.03011e+08~2.04719e+08) count(52,2,1~30)
- `/PetTable/Pet/BuffList` ×41 
- `/PetTable/Pet/BuffList/PetBuff` ×365 grade(365,9,1~9) passiveBuff(365,59,1.01821e+06~1.01827e+06) battleBuff(360,9,1.0182e+06~1.01821e+06)
- `/PetTable/Pet/ActPacks` ×16 
- `/PetTable/Pet/ActPacks/PetActPack` ×481 
- `/PetTable/Pet/ActPacks/PetActPack/PetActOneselfs` ×481 
- `/PetTable/Pet/ActPacks/PetActPack/PetActOneselfs/PetActOneself` ×662 speech(662,200+,그거 알고 있습니까? 모르면 됐습니다./날 굶기면..저주하겠습니다./날 소재로 쓰면..저주하겠습니다.) skId(662,4,0 1/2059830 1/2059829 1) waitTime(185,4,2000~5000)
- `/PetTable/Pet/ActPacks/PetActPack/PetActCondition` ×124 minGrade(34,5,1~9) maxGrade(34,7,1~9) minSatiety(25,8,1~95) maxSatiety(23,7,2~100) minChaLevel(21,4,1~98) maxChaLevel(21,6,30~100) minLevel(19,5,1~90) maxLevel(19,6,10~100) minChaHp(1,1,100~100) isCombat(30,2,0~1)

## @kr/PlanetDb.bml.xml  (root `PlanetDb`, 89683 B xml)
- `/PlanetDb` ×1 
- `/PlanetDb/General` ×1 startPosOffset(1,1,10 7) resetHour(1,1,0~0) charLevelForMakePlanet(1,1,3~3)
- `/PlanetDb/FloorList` ×1 
- `/PlanetDb/FloorList/Floor` ×6 path(6,6,Map/Planet/Template001/Map/Planet/Template002/Map/Planet/Template003)
- `/PlanetDb/SkyList` ×1 
- `/PlanetDb/SkyList/Sky` ×8 farTex(8,8,Sky/RiverRun/RiverC2_F/Sky/Evergreen/EverB3_F/Sky/RiverRun/RiverA1_F) nearTex(8,6,Sky/Planet/Planet01//Sky/RiverRun/RiverT2_N) nearFlowSpeed(3,2,0.5~1)
- `/PlanetDb/HouseModelList` ×1 defaultSafeId(1,1,4e+06~4e+06)
- `/PlanetDb/HouseModelList/HouseModel` ×29 id(29,29,0~28)
- `/PlanetDb/AreaTemplateList` ×1 
- `/PlanetDb/AreaTemplateList/AreaTemplate` ×5 text type(5,5,house/hill/field) path(5,5,Map/Planet/House/Map/Planet/Hill/Map/Planet/Field) furniRegionId(5,5,6.0002e+06~6.00021e+06)
- `/PlanetDb/AreaTemplateList/AreaTemplate/AreaObject` ×8 id(8,8,4e+06~1.5e+07) dummyId(8,8,#post/#well/#redleaf) type(8,2,npc/reactor)
- `/PlanetDb/FurniTemplateList` ×1 
- `/PlanetDb/FurniTemplateList/FurniTemplate` ×397 furniId(397,200+,2.5e+07~2.50101e+07) itemId(397,200+,2.07e+08~2.0701e+08) furniRadius(397,32,0.2~4.6) deployOffset(14,11,1.2~4.2) regionId(1,1,6.0003e+06~6.0003e+06) regionRadius(1,1,3~3)
- `/PlanetDb/FurniTemplateList/FurniTemplate/FurniProp` ×411 path(411,200+,Gadget/Furni/Evergreen/Ston01/Gadget/Furni/Evergreen/Ston03/Gadget/Furni/Evergreen/StarFish01) isTranslucent(14,1,true)
- `/PlanetDb/FurniTrampolineList` ×1 
- `/PlanetDb/FurniTrampolineList/FurniTrampoline` ×3 furniId(3,3,2.50002e+07~2.50101e+07) isTriggerByFoothold(3,1,0~0) isFixedVel(3,1,0~0) xyVelRatio(3,3,0.2~1.1) zVelRatio(3,3,1.1~1.8)
- `/PlanetDb/PlanetGradeList` ×1 initialGrade(1,1,1~1) maxGrade(1,1,2~2)
- `/PlanetDb/PlanetGradeList/PlanetGrade` ×5 size(5,5,10 12/14 12/14 14) gradeUpLevel(4,4,40~80) gradeUpSeedCount(4,4,400~1500) gradeUpSeedItemId(4,1,2.06061e+08~2.06061e+08) bonusAreaType(3,2,lake/hill) bonusAreaChunkPos(3,2,9 3/1 1)
- `/PlanetDb/FurniActionList` ×1 
- `/PlanetDb/FurniActionList/FurniAction` ×30 furniId(30,30,2.50002e+07~2.50101e+07)
- `/PlanetDb/FurniActionList/FurniAction/FurniState` ×30 
- `/PlanetDb/FurniActionList/FurniAction/FurniState/FurniProp` ×32 path(32,29,Gadget/Furni/Special/207000190_01/Gadget/Furni/Cash/207000217_01/Gadget/Furni/Cash/207000218_01) isTranslucent(2,1,true)
- `/PlanetDb/FurniActionList/FurniAction/FurniState/FurniSound` ×3 path(3,3,Sound/Furni/e_jin_001/Sound/Furni/e_joy_001/Sound/Furni/e_sil_001)
- `/PlanetDb/WellList` ×1 
- `/PlanetDb/WellList/WellLevel` ×15 level(15,15,1~79) wellItemId(15,15,2.03024e+08~2.03024e+08)
- `/PlanetDb/WellAdditionalList` ×1 
- `/PlanetDb/WellAdditionalList/WellItem` ×4 pb(4,3,F1.0/F0.3/F0.5) itemId(4,2,2.0604e+08~2.06062e+08) count(3,2,1~2) expireDateDelta(3,1,d+5T00:00:00)
- `/PlanetDb/PlanetLevel` ×1 initialLevel(1,1,5~5) maxLevel(1,1,80~80)
- `/PlanetDb/PlanetLevel/xp` ×80 level(80,80,1~80) maxFurniCount(80,80,1~800) seedCount(80,75,1~788) seedItemId(80,1,2.06061e+08~2.06061e+08) bonusBuffId(76,15,1.013e+06~1.01305e+06) alerts(76,30,Furni/Buff02Up;Furni/Well02Up;Furni)
- `/PlanetDb/PlanetAreaAcquireList` ×1 
- `/PlanetDb/PlanetAreaAcquireList/PlanetAreaAcquire` ×2 type(2,2,field/lava)
- `/PlanetDb/PlanetAreaAcquireList/PlanetAreaAcquire/Param` ×17 seedCount(17,11,5~400) seedItemId(17,1,2.06061e+08~2.06061e+08) requiredLevel(17,11,10~60)
- `/PlanetDb/PlanetBgmList` ×1 seedCount(1,1,1~1) seedItemId(1,1,2.06061e+08~2.06061e+08)
- `/PlanetDb/PlanetBgmList/PlanetBgm` ×17 id(17,17,0~19) openMapId(17,17,n1:3/n1:1/n2:1) path(17,17,Sound/Bgm/Evergreen/EverGreenCity/Sound/Bgm/Evergreen/EvergreenField/Sound/Bgm/Ithaca/IthacaCity)

## @kr/ProfessionDb.bml.xml  (root `ProfessionDb`, 6045 B xml)
- `/ProfessionDb` ×1 
- `/ProfessionDb/Grade` ×4 id(4,4,1~4) name(4,4,초보/숙련/전문) levelCap(4,4,30~200) reqPlayerLevel(4,4,1~100) learnCost(4,4,100~600000)
- `/ProfessionDb/XpTable` ×1 
- `/ProfessionDb/XpTable/Xp` ×7 level(7,7,2~200) xp(7,7,100~1400)
- `/ProfessionDb/ResourceGatherPb` ×1 
- `/ProfessionDb/ResourceGatherPb/GatherPb` ×11 levelDiff(11,11,0~10) pb(11,6,F1.0/F0.8/F0.6)
- `/ProfessionDb/Profession` ×9 type(9,9,herbalism/mining/blacksmithing) name(9,9,약초학/광물학/무기대장술) primary(9,2,true/false) isGathering(2,1,true) xp(9,1,100~100) xpCorrection(9,1,10~10) levelGap(9,1,-9 5) desc(9,9,제약기술이나 재봉술에 쓰이는 약초를 채집할 수 있습니다/대장기술의 재료가 되는 아이템을 채집할 수 있습니다/방어구와 무기를 제작할 수 있습니다) isProduction(8,2,true/false)
- `/ProfessionDb/Profession/Learn` ×24 grade(24,3,1~3) questId(15,15,526~3517)
- `/ProfessionDb/Profession/Activity` ×12 category(12,2,gathering/production) visual(12,5,Fx/Etc/operate/Fx/Etc/OperateDig/Fx/Etc/OperateSmelt) sound(12,6,Sound/Surround/Herbalism/Sound/Surround/Mining/Sound/Fx/Operation) anchor(10,1,hand) sfxLoopCount(12,1,-1~-1) action(12,4,operateSitDown/operateDig/operateHammer) reqTool(3,3,miningPick/blacksmithHammer/metalsmithKnife) regionId(6,6,6e+06~6.00001e+06)

## @kr/RdDuelTable.bml.xml  (root `RdDuelTable`, 15597 B xml)
- `/RdDuelTable` ×1 
- `/RdDuelTable/RdDuel` ×1 id(1,1,2~2) name(1,1,겨루기) minLevel(1,1,60~60) maxLevel(1,1,0~0) minPlayerCount(1,1,2~2) maxPlayerCount(1,1,6~6) isSameTeamPlayerCount(1,1,true) enterableCountPerDay(1,1,30~30) levelAdjust(1,1,0~0) immobilityDurationRatio(1,1,0.5~0.5) respawnTime(1,1,5000~5000) myTeamFxOpacity(1,1,0.2~0.2) enemyTeamFxOpacity(1,1,0.6~0.6) loseRecordScore(1,1,-1~-1) quitRecordScore(1,1,-4~-4) limitedZoneEnterTime(1,1,180000~180000)
- `/RdDuelTable/RdDuel/MapDataVector` ×1 
- `/RdDuelTable/RdDuel/MapDataVector/RoomMapData` ×1 id(1,1,1~1) name(1,1,하네아 콜로세움) desc(1,1,하네아의 진정한 영웅들이 모여 서로의 힘을 겨루는 장소 입니다.) mapPath(1,1,Map/Rhodon/G102) rebirthMapId(1,1,n8:2)
- `/RdDuelTable/RdDuel/QuestAchieveVector` ×1 
- `/RdDuelTable/RdDuel/QuickSlotOverrideVector` ×1 
- `/RdDuelTable/RdDuel/JobDamageVector` ×1 
- `/RdDuelTable/RdDuel/JobDamageVector/JobDamage` ×54 jobClass(54,54,cadetFighter/cadetMagician/cadetArcher) ratio(54,11,0.3~2)
- `/RdDuelTable/RdDuel/LevelDamageVector` ×1 
- `/RdDuelTable/RdDuel/LevelDamageVector/LevelDamage` ×3 level(3,3,1~200) ratio(3,3,0.1~0.7)
- `/RdDuelTable/RdDuel/PlayDataVector` ×1 
- `/RdDuelTable/RdDuel/PlayDataVector/RdDuelPlayData` ×9 countryCode(9,3,kr/jp/th) playerCount(9,3,2~6) playTime(9,1,300000~300000) startPlayTimeForRewardItem(9,1,30000~30000) endPlayTimeForRewardItem(9,1,150000~150000) startPlayTimeForRewardXpMoney(9,1,30000~30000) endPlayTimeForRewardXpMoney(9,1,180000~180000) levelLimitForHalfRewardXpMoney(9,1,1~1) startPlayTimeForRecordScore(9,1,30000~30000) endPlayTimeForRecordScore(9,1,120000~120000) monsterCountPerScore(9,1,1~1) maxTotalScoreForReward(9,1,70~70) winnerBonusScore(9,1,10~10) killScore(9,1,3~3) killAssistScore(9,1,1~1) damagePerScore(9,3,5000~9000)
- `/RdDuelTable/RdDuel/PlayDataVector/RdDuelPlayData/RecordScoreTable` ×9 
- `/RdDuelTable/RdDuel/PlayDataVector/RdDuelPlayData/RecordScoreTable/Value` ×27 v(27,1,3~3)
- `/RdDuelTable/RdDuel/PlayDataVector/RdDuelPlayData/DuelABuffIdVector` ×9 
- `/RdDuelTable/RdDuel/PlayDataVector/RdDuelPlayData/DuelABuffIdVector/Value` ×27 v(27,3,1.01911e+06~1.01912e+06)
- `/RdDuelTable/RdDuel/PlayDataVector/RdDuelPlayData/DuelBBuffIdVector` ×9 
- `/RdDuelTable/RdDuel/PlayDataVector/RdDuelPlayData/DuelBBuffIdVector/Value` ×27 v(27,3,1.01911e+06~1.01912e+06)
- `/RdDuelTable/RdDuel/PlayDataVector/RdDuelPlayData/RewardItemTrials` ×3 text 
- `/RdDuelTable/RdDuel/PlayDataVector/RdDuelPlayData/RewardItemTrials/RdDuelRewardItemTrial` ×9 rank(9,2,1~2) pb(9,1,F1.0)
- `/RdDuelTable/RdDuel/PlayDataVector/RdDuelPlayData/RewardItemTrials/RdDuelRewardItemTrial/CandidateItems` ×9 text 
- `/RdDuelTable/RdDuel/PlayDataVector/RdDuelPlayData/RewardItemTrials/RdDuelRewardItemTrial/CandidateItems/RdDuelRewardItem` ×9 pb(9,1,F0.1)
- `/RdDuelTable/RdDuel/PlayDataVector/RdDuelPlayData/RewardItemTrials/RdDuelRewardItemTrial/CandidateItems/RdDuelRewardItem/Items` ×9 
- `/RdDuelTable/RdDuel/DefaultTitleVector` ×1 
- `/RdDuelTable/RdDuel/DefaultTitleVector/Value` ×4 v(4,4,어서오세요/빛나는 컨트롤!/넌 이미 누워있다)

## @kr/RdFlagTable.bml.xml  (root `RdFlagTable`, 41087 B xml)
- `/RdFlagTable` ×1 
- `/RdFlagTable/RdFlag` ×1 id(1,1,3~3) name(1,1,K.O 목장의 결투) minLevel(1,1,1~1) maxLevel(1,1,0~0) minPlayerCount(1,1,6~6) maxPlayerCount(1,1,10~10) isSameTeamPlayerCount(1,1,true) enterableCountPerDay(1,1,10~10) levelAdjust(1,1,5~5) immobilityDurationRatio(1,1,1~1) respawnTime(1,1,20000~20000) coinItemId(1,1,2.06063e+08~2.06063e+08) chaKillLastHitCoin(1,1,6~6) chaKillAssistCoin(1,1,3~3) monKillLastHitCoin(1,1,1~1) flagGetCoin(1,1,3~3) flagGoalCoin(1,1,10~10) timeCoin(1,1,1~1) coinTimer(1,1,5000~5000) cancelActivityWhenDamaged(1,1,true) myTeamFxOpacity(1,1,0.2~0.2) enemyTeamFxOpacity(1,1,0.5~0.5) loseRecordScore(1,1,-1~-1) quitRecordScore(1,1,-4~-4) limitedZoneEnterTime(1,1,300000~300000)
- `/RdFlagTable/RdFlag/FlagBuff` ×1 
- `/RdFlagTable/RdFlag/FlagBuff/Value` ×2 v(2,2,1.01904e+06~1.01904e+06)
- `/RdFlagTable/RdFlag/FlagReactor` ×1 
- `/RdFlagTable/RdFlag/FlagReactor/Value` ×2 v(2,2,1.50001e+07~1.50001e+07)
- `/RdFlagTable/RdFlag/FlagMovingReactor` ×1 
- `/RdFlagTable/RdFlag/FlagMovingReactor/Value` ×2 v(2,2,1.50001e+07~1.50001e+07)
- `/RdFlagTable/RdFlag/FlagAcceptReactor` ×1 
- `/RdFlagTable/RdFlag/FlagAcceptReactor/Value` ×2 v(2,2,1.50001e+07~1.50001e+07)
- `/RdFlagTable/RdFlag/MapDataVector` ×1 
- `/RdFlagTable/RdFlag/MapDataVector/RoomMapData` ×1 id(1,1,1~1) name(1,1,K.O 목장의 결투) desc(1,1,두 계절이 공존하는 K.O 목장. 젖소를 세 번 옮기면 승리합니다.) mapPath(1,1,Map/Rhodon/KOCOW) rebirthMapId(1,1,n8:2)
- `/RdFlagTable/RdFlag/QuestAchieveVector` ×1 
- `/RdFlagTable/RdFlag/QuickSlotOverrideVector` ×1 
- `/RdFlagTable/RdFlag/QuickSlotOverrideVector/QuickSlotOverride` ×4 
- `/RdFlagTable/RdFlag/QuickSlotOverrideVector/QuickSlotOverride/QuickSlotOverrideEachVector` ×4 
- `/RdFlagTable/RdFlag/QuickSlotOverrideVector/QuickSlotOverride/QuickSlotOverrideEachVector/QuickSlotOverrideEach` ×24 slotIdx(24,6,0~8) type(24,2,skill/item) data(24,21,2.0598e+06~2.03026e+08)
- `/RdFlagTable/RdFlag/ShopItems` ×1 
- `/RdFlagTable/RdFlag/ShopItems/RdFlagShop` ×3 
- `/RdFlagTable/RdFlag/ShopItems/RdFlagShop/Items` ×3 
- `/RdFlagTable/RdFlag/ShopItems/RdFlagShop/Items/Item` ×22 buffId(21,18,1.1185e+06~1.11853e+06) price(22,8,1~20) playerType(12,4,0~3) itemId(1,1,2.03026e+08~2.03026e+08)
- `/RdFlagTable/RdFlag/JobDamageVector` ×1 
- `/RdFlagTable/RdFlag/JobDamageVector/JobDamage` ×54 jobClass(54,54,cadetFighter/cadetMagician/cadetArcher) ratio(54,11,0.3~5)
- `/RdFlagTable/RdFlag/LevelDamageVector` ×1 
- `/RdFlagTable/RdFlag/LevelDamageVector/LevelDamage` ×2 level(2,2,1~200) ratio(2,1,1~1)
- `/RdFlagTable/RdFlag/PlayerBuffIds` ×1 
- `/RdFlagTable/RdFlag/PlayerBuffIds/RdFlagBuffVector` ×4 playerType(4,4,0~3)
- `/RdFlagTable/RdFlag/PlayerBuffIds/RdFlagBuffVector/Common` ×4 
- `/RdFlagTable/RdFlag/PlayerBuffIds/RdFlagBuffVector/Common/Value` ×12 v(12,3,1.01912e+06~1.01912e+06)
- `/RdFlagTable/RdFlag/PlayerBuffIds/RdFlagBuffVector/TeamA` ×4 
- `/RdFlagTable/RdFlag/PlayerBuffIds/RdFlagBuffVector/TeamA/Value` ×8 v(8,5,1.01911e+06~1.01912e+06)
- `/RdFlagTable/RdFlag/PlayerBuffIds/RdFlagBuffVector/TeamB` ×4 
- `/RdFlagTable/RdFlag/PlayerBuffIds/RdFlagBuffVector/TeamB/Value` ×8 v(8,5,1.0191e+06~1.01911e+06)
- `/RdFlagTable/RdFlag/PlayDataVector` ×1 
- `/RdFlagTable/RdFlag/PlayDataVector/RdFlagPlayData` ×9 countryCode(9,3,kr/jp/th) playerCount(9,3,6~10) flagScoreGoal(9,1,3~3) playTime(9,1,720000~720000) startPlayTimeForRewardItem(9,1,180000~180000) endPlayTimeForRewardItem(9,1,420000~420000) startPlayTimeForRewardXpMoney(9,1,0~0) endPlayTimeForRewardXpMoney(9,1,420000~420000) levelLimitForHalfRewardXpMoney(9,1,10~10) startPlayTimeForRecordScore(9,1,60000~60000) endPlayTimeForRecordScore(9,1,420000~420000) monsterCountPerScore(9,1,1~1) maxTotalScoreForReward(9,1,120~120) winnerBonusScore(9,1,10~10) killScore(9,1,4~4) killAssistScore(9,1,2~2) damagePerScore(9,1,1500~1500) damagedPerScore(9,1,3000~3000) healPerScore(9,1,1200~1200) flagGetScore(9,1,2~2) flagGoalScore(9,1,12~12)
- `/RdFlagTable/RdFlag/PlayDataVector/RdFlagPlayData/RecordScoreTable` ×9 
- `/RdFlagTable/RdFlag/PlayDataVector/RdFlagPlayData/RecordScoreTable/Value` ×36 v(36,3,3~5)
- `/RdFlagTable/RdFlag/PlayDataVector/RdFlagPlayData/RewardItemTrials` ×9 text 
- `/RdFlagTable/RdFlag/PlayDataVector/RdFlagPlayData/RewardItemTrials/RdFlagRewardItemItemTrial` ×36 rank(36,5,1~5) pb(36,1,F1.0)
- `/RdFlagTable/RdFlag/PlayDataVector/RdFlagPlayData/RewardItemTrials/RdFlagRewardItemItemTrial/CandidateItems` ×36 text 
- `/RdFlagTable/RdFlag/PlayDataVector/RdFlagPlayData/RewardItemTrials/RdFlagRewardItemItemTrial/CandidateItems/RdFlagRewardItem` ×63 pb(63,7,F0.9/F0.1/F0.87)
- `/RdFlagTable/RdFlag/PlayDataVector/RdFlagPlayData/RewardItemTrials/RdFlagRewardItemItemTrial/CandidateItems/RdFlagRewardItem/Items` ×63 
- `/RdFlagTable/RdFlag/PlayDataVector/RdFlagPlayData/RewardItemTrials/RdFlagRewardItemItemTrial/CandidateItems/RdFlagRewardItem/Items/ItemDelta` ×90 itemId(90,4,2.06063e+08~2.06063e+08) count(90,3,1~3)
- `/RdFlagTable/RdFlag/DefaultTitleVector` ×1 
- `/RdFlagTable/RdFlag/DefaultTitleVector/Value` ×6 v(6,6,K.O목장의 결투/사랑이 넘치는 방/신나는 메너게임!)

## @kr/RdZombieTable.bml.xml  (root `RdZombieTable`, 47724 B xml)
- `/RdZombieTable` ×1 
- `/RdZombieTable/RdZombie` ×1 id(1,1,1~1) name(1,1,좀비 모드) minLevel(1,1,5~5) maxLevel(1,1,0~0) minPlayerCount(1,1,6~6) maxPlayerCount(1,1,8~8) enterableCountPerDay(1,1,30~30)
- `/RdZombieTable/RdZombie/MapDataVector` ×1 
- `/RdZombieTable/RdZombie/MapDataVector/RoomMapData` ×6 id(6,6,1~6) name(6,6,고왕국 미로/잊혀진 정원/개방된 수용소) desc(6,6,(중급)고왕국에서 감옥으로 사용하던 미로. 죄수 수감을 목적으로 사용했기 때문에 어둡고 음산한 분위기를 풍긴/(초급)좀비의 등장으로 잊혀진 비운의 정원. 중앙에 흐르는 온천수는 몸을 나른하게 하여 이동 속도를 감소 시/(초급)특별한 능력을 가지고 있는 죄수들만 골라서 수감 했다던 수용소. 지금은 일반인들에게도 개방되어 일종의) mapPath(6,6,Map/Rhodon/Zombi04/Map/Rhodon/Zombi05/Map/Rhodon/Zombi06) rebirthMapId(6,1,n8:2)
- `/RdZombieTable/RdZombie/QuestAchieveVector` ×1 
- `/RdZombieTable/RdZombie/QuestAchieveVector/QuestAchieve` ×3 questId(3,3,2500~3406) missionIdx(3,1,0~0)
- `/RdZombieTable/RdZombie/QuickSlotOverrideVector` ×1 
- `/RdZombieTable/RdZombie/QuickSlotOverrideVector/QuickSlotOverride` ×5 
- `/RdZombieTable/RdZombie/QuickSlotOverrideVector/QuickSlotOverride/QuickSlotOverrideEachVector` ×5 
- `/RdZombieTable/RdZombie/QuickSlotOverrideVector/QuickSlotOverride/QuickSlotOverrideEachVector/QuickSlotOverrideEach` ×27 slotIdx(27,7,0~13) type(27,3,skill/custom/item) data(27,15,1~2.02089e+08)
- `/RdZombieTable/RdZombie/PlayDataVector` ×1 
- `/RdZombieTable/RdZombie/PlayDataVector/RdZombiePlayData` ×12 countryCode(12,4,kr/jp/th) playerCount(12,3,6~8) playTime(12,1,240000~240000) startPlayTimeForRewardItem(12,1,90000~90000) endPlayTimeForRewardItem(12,1,180000~180000) startPlayTimeForRewardXpMoney(12,1,0~0) endPlayTimeForRewardXpMoney(12,1,180000~180000) levelLimitForHalfRewardXpMoney(12,1,10~10) monsterCountPerScore(12,1,0.4~0.4) maxTotalScoreForReward(12,1,100~100) winnerBonusScoreForHuman(12,1,12~12) winnerBonusScoreForZombie(12,1,6~6) humanSurvivalTimePerScore(12,2,8000~15000) killCountBonusForKillingZombieKing(12,1,1~1) humanDamagePerScore(12,1,3000~3000) humanScorePerKill(12,1,5~5) zombieDamagePerScore(12,1,1000~1000) zombieScorePerKill(12,1,4~4)
- `/RdZombieTable/RdZombie/PlayDataVector/RdZombiePlayData/ZombieKingBuffIdVector` ×12 
- `/RdZombieTable/RdZombie/PlayDataVector/RdZombiePlayData/ZombieKingBuffIdVector/Value` ×36 v(36,5,1.019e+06~1.01902e+06)
- `/RdZombieTable/RdZombie/PlayDataVector/RdZombiePlayData/InfestedZombieBuffIdVector` ×12 
- `/RdZombieTable/RdZombie/PlayDataVector/RdZombiePlayData/InfestedZombieBuffIdVector/Value` ×36 v(36,5,1.019e+06~1.01902e+06)
- `/RdZombieTable/RdZombie/PlayDataVector/RdZombiePlayData/HumanBuffIdVector` ×12 
- `/RdZombieTable/RdZombie/PlayDataVector/RdZombiePlayData/HumanBuffIdVector/Value` ×24 v(24,2,1.01901e+06~1.01901e+06)
- `/RdZombieTable/RdZombie/PlayDataVector/RdZombiePlayData/RewardItemTrials` ×12 text 
- `/RdZombieTable/RdZombie/PlayDataVector/RdZombiePlayData/RewardItemTrials/RdZombieRewardItemTrial` ×28 rank(28,3,1~3) pb(28,1,F1.0)
- `/RdZombieTable/RdZombie/PlayDataVector/RdZombiePlayData/RewardItemTrials/RdZombieRewardItemTrial/CandidateItems` ×28 text 
- `/RdZombieTable/RdZombie/PlayDataVector/RdZombiePlayData/RewardItemTrials/RdZombieRewardItemTrial/CandidateItems/RdZombieRewardItem` ×64 pb(64,5,F0.35/F0.45/F0.08)
- `/RdZombieTable/RdZombie/PlayDataVector/RdZombiePlayData/RewardItemTrials/RdZombieRewardItemTrial/CandidateItems/RdZombieRewardItem/Items` ×64 
- `/RdZombieTable/RdZombie/PlayDataVector/RdZombiePlayData/RewardItemTrials/RdZombieRewardItemTrial/CandidateItems/RdZombieRewardItem/Items/ItemDelta` ×152 itemId(152,3,2.03034e+08~2.06063e+08) count(120,2,1~2)
- `/RdZombieTable/RdZombie/DefaultTitleVector` ×1 
- `/RdZombieTable/RdZombie/DefaultTitleVector/Value` ×6 v(6,6,초보 좀비의 신명나는 몽둥이질/초보 좀비만 오세요!/제대로 한 번 놀아 보아요!)

## @kr/SpecifiedDifficultyDb.bml.xml  (root `SpecifiedDifficultyDb`, 5639 B xml)
- `/SpecifiedDifficultyDb` ×1 
- `/SpecifiedDifficultyDb/HeroDungeon` ×1 text 
- `/SpecifiedDifficultyDb/HeroDungeon/EnableDungeonId` ×3 cc(3,2,kr;jp/kr) dungeonId(3,3,1~9) difficultyId(3,3,hero001/hero002/hero003) rewardId(3,3,hero001/hero002/hero003)
- `/SpecifiedDifficultyDb/HeroDungeon/Difficulty` ×3 cc(3,2,kr;jp/kr) id(3,3,hero001/hero002/hero003) chaMinLevel(3,1,70~70) chaMaxLevel(3,1,100~100) optimumPlayerCount(3,1,5~5) hpModRate(3,1,10~10) damageModRate(3,1,5~5) xpModRate(3,1,15~15) moneyModRate(3,1,6~6) monsterMinLevel(3,1,80~80) monsterMaxLevel(3,2,82~83)
- `/SpecifiedDifficultyDb/HeroDungeon/RewardTable` ×3 cc(3,2,kr;jp/kr) id(3,3,hero001/hero002/hero003) dungeonId(3,3,1~9) minMoney(3,2,75000~100000) maxMoney(3,2,175000~200000)
- `/SpecifiedDifficultyDb/HeroDungeon/RewardTable/RewardItems` ×3 text 
- `/SpecifiedDifficultyDb/HeroDungeon/RewardTable/RewardItems/DungeonRewardItem` ×8 pb(8,4,F0.12/F0.2/F0.02)
- `/SpecifiedDifficultyDb/HeroDungeon/RewardTable/RewardItems/DungeonRewardItem/ItemDelta` ×8 itemId(8,4,2.03065e+08~2.0308e+08) expireDateDelta(8,3,d+5T00:00:00/d+21T00:00:00/d+7T00:00:00)
- `/SpecifiedDifficultyDb/HeroDungeon/RewardTable/DungeonWorldDrops` ×3 
- `/SpecifiedDifficultyDb/HeroDungeon/RewardTable/DungeonWorldDrops/DungeonWorldDrop` ×3 level(3,1,80~80) pb(3,1,F1.0) type(3,1,treasureHighClass)
- `/SpecifiedDifficultyDb/HeroDungeon/RewardTable/GlobalWorldDrop` ×3 
- `/SpecifiedDifficultyDb/HeroDungeon/RewardTable/GlobalWorldDrop/RandomItemDrop` ×3 

## @kr/StringBag.bml.xml  (root `StringBag`, 273120 B xml)
- `/StringBag` ×1 
- `/StringBag/S` ×561 k(561,200+,GameName/selectWorld/connectWorld) v(561,200+,에버플래닛/월드선택/접속하기)
- `/StringBag/Group` ×140 k(140,140,AppErr/NexonLogin/NmcoErr)
- `/StringBag/Group/S` ×2977 k(2977,200+,1~24) v(2977,200+,9~9)
- `/StringBag/Group/Group` ×17 k(17,16,ToolTip/Focus/Simple)
- `/StringBag/Group/Group/S` ×265 k(265,176,str/itl/dex) v(265,200+, * 근접 공격으로 입히는 피해가 늘어납니다./ * 최대 마나가 증가합니다.| * 마법으로 입히는 피해가 늘어납니다.| * 마법의 명중률, 치명타율이 높아/ * 원거리 공격으로 입히는 피해가 늘어납니다.| * 근접 공격으로 입히는 피해가 늘어납니다.(궁수 계열만 )
- `/StringBag/Import` ×4 path(4,4,StringBagLocal/StringBag_GameMsg/StringBag_MvGui)

## @kr/StringBagLocal.bml.xml  (root `StringBag`, 3999 B xml)
- `/StringBag` ×1 
- `/StringBag/Group` ×4 k(4,4,GamePlayBlock/DevComment/FeRecommend)
- `/StringBag/Group/S` ×20 k(20,19,name/desc/authFailed) v(20,20,게임 접속 차단/게임 접속이 차단되었습니다./사용자 정보 조회 실패)
- `/StringBag/Group/Group` ×2 k(2,2,Shutdown/SafeLogin)
- `/StringBag/Group/Group/S` ×12 k(12,10,name/mainMsg/forcedStart) v(12,12,셧다운제/셧다운제 대상자입니다/셧다운제 시행 안내)

## @kr/StringBag_CutScene.bml.xml  (root `StringBag`, 5304 B xml)
- `/StringBag` ×1 k(1,1,CutScene)
- `/StringBag/S` ×55 k(55,55,introCancel/opening01/opening02) v(55,49,ESC: 건너뛰기/하네아|여행자의 별들이 빛나는 작은 태양계/별을 먹는 물고기|흘러온 공포와 절망)

## @kr/StringBag_GameMsg.bml.xml  (root `StringBag`, 63173 B xml)
- `/StringBag` ×1 k(1,1,GameMsg)
- `/StringBag/S` ×663 k(663,200+,fail/pin2ErrorParam/pin2Mismatch) v(663,200+,/캐릭터 비밀번호 관련 패킷 처리가 잘못 되었습니다./캐릭터 비밀번호가 일치하지 않습니다.)

## @kr/StringBag_MvGui.bml.xml  (root `StringBag`, 615 B xml)
- `/StringBag` ×1 k(1,1,MvGui)
- `/StringBag/S` ×19 k(19,19,Ok/OkEsc/Cancel) v(19,19,확인/확인 (ESC)/취소)

## @kr/TextFilter.bml.xml  (root `TextFilter`, 99099 B xml)
- `/TextFilter` ×1 text 
- `/TextFilter/RestrictedWordList` ×1 
- `/TextFilter/RestrictedWordList/Word` ×3035 text(3035,200+,18금/18년/18놈)
- `/TextFilter/ReservedWordList` ×1 
- `/TextFilter/ReservedWordList/Word` ×234 text(234,200+,개발/검찰/게시판)

## @kr/ZoneFxPresetDb.bml.xml  (root `ZoneFxPresetDb`, 2082 B xml)
- `/ZoneFxPresetDb` ×1 
- `/ZoneFxPresetDb/ZoneFxPreset` ×19 name(19,19,cameraShock1/cameraShock2/cameraShock3) cameraShockType(7,6,1~6)
- `/ZoneFxPresetDb/ZoneFxPreset/FxParam` ×13 visual(12,9,Fx/Item/FireWork001/Fx/Item/FireWork002/Fx/Item/FireWork003) anchor(12,1,body) isWorldSpace(8,1,1~1) sound(5,3,Sound/Fx/summonDecoy/Sound/Fx/BlessB/Sound/Fx/MonsterRoar)

## CcMerger.bml.xml  (root `Config`, 95 B xml)
- `/Config` ×1 DbConnectionString(1,1,server=ever-b1;port=3306;database=ever{0};uid=root;pwd=1122q)
