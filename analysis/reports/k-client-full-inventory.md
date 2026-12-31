# K (한국 서비스판) 클라이언트 전 파일 재점검 (2026-10-10)

질문: "실제 서비스된 원본 K 클라이언트의 모든 파일이 분석되었는가?"
→ **복호·추출은 100% 였지만, 내용 분석은 일부였다.** 이번 점검에서 원본 파일 464개 + 추출본 63,817개를 전부 다시 읽고, 기존 기록에 없던 파일·형식을 이 문서에 남긴다.

- 도구: `tools/k_client_inventory.py` (전 파일 SHA256·매직·PE·추출본 형식 분포), `tools/k_gamedb_schema.py` (GameDb bml 46개 스키마)
- 산출물: `analysis/k-inventory/` — `source-files.json` (원본 464개 개별 기록), `extracted-official.json` (확장자·폴더·bml 루트 분포), `gamedb-schema.json/.md`, `logs.json`, `Gsxs.dat.raw`
- 원본은 읽기만 함. 상태 표기는 기존 규칙 (CONFIRMED / LIKELY / UNKNOWN).

## 1. 범위: "원본 K 클라" 에 해당하는 파일

저장소 루트 = K 원본 클라. 작업용 항목 (analysis, tools, docs, extracted, devdata, Download(빈 폴더), Free_Server_1~3, .idea, README/WORK.md, Run*.bat, 아이템코드 txt, `설정하지`) 은 제외.

| 묶음 | 파일 수 | 크기 | 비고 |
|---|---|---|---|
| 루트 | 16 | 31.5 MB | 실행 파일, DLL, 설정, 런처류 |
| HShield/ | 113 | 31.6 MB | AhnLab HackShield 5.6.0.0 |
| Data/ | 335 | 2.03 GB | `aaa.pk` + `.chi` 334개 (2010-01-14 ~ 2015-11-26) |
| **합계** | **464** | | |

**배포 목록 대조 (CONFIRMED)**: `wt.game_seed_info` (zlib → P2P 배포 매니페스트, §2.3) 의 파일 목록 = `.chi` 334 + `aaa.pk` + 루트 파일 + HShield 전체 + 빈 `Download` 폴더. 로컬 구성과 이름 단위로 일치한다. **`GameClient.CT`·`GameClient_DP.exe` 는 매니페스트에 없다** → 서비스 배포물이 아니라 외부 산출물이다 (CT = 2020 치트 테이블, DP = 2025 언패킹 덤프).

## 2. 루트 파일 (16)

| 파일 | 형식 / 판독 결과 | 이전 기록 | 이번 결과 |
|---|---|---|---|
| GameClient.exe | PE, 2015-11-26 06:23:42, NEXTORIC "GameClient 1.0.0.1842", 서명 있음. 섹션 이름이 무작위 (`fshejews`, `bsvurumk`) + import 2개 → 패킹됨 | 분석됨 (DP 덤프로) | 변화 없음 |
| GameClient_DP.exe | 같은 타임스탬프의 언패킹 덤프 (import 201, `.Tut4you`·`PE_ADS` 섹션) | 분석 기준 | **배포물 아님** (매니페스트에 없음) |
| GameClient.pin | `PIN1` + S 컨테이너 → bxml `<Pin>`: countryCode kr, packageVersion 680, clientVersion 1842, Nexon-KR 서버 211.39.129.201/202 : 3431/3432, 레지스트리 `Software\Nexon\EverPlanet\M02`, 광고 URL, **pollFileName="Poll.exe" + pollParamFormat (설문 URL)** | 분석됨 | Poll.exe 용도의 근거 확보 |
| Gsxs.dat | **이번에 해독.** `"GS11" u32 ? u32 1 u32 291` + S 컨테이너 (flags 3) → 1,521 B 바이너리 | UNKNOWN | §2.1 |
| wt.game_seed_info | zlib → 80,935 B. WtPlay 용 P2P (BitTorrent 계열) 시드. 트래커 `tracker1/2.eastwt.com:6969`, 파일 트리 (긴 이름 + 8.3 이름, 앞부분 공유 압축), 뒤쪽 ≈55 KB 는 조각 해시로 추정 | UNKNOWN | §2.3 |
| wt.games.run.cfg | UTF-16 "EverPlanet" (20 B) | UNKNOWN | WtPlay 가 읽는 게임 이름 |
| WtPlay.exe | PE 2012-02-17, Delphi (`.itext/.didata`), 서명 없음, 버전 정보 비어 있음. 문자열 `wt.games.run.cfg`, `CreateProcessW`, `ShellExecuteW`, "CreateProcess fail! ErrCode:" | UNKNOWN | **LIKELY**: cfg 의 게임 이름으로 게임을 실행하는 배포사 (eastwt) 런처 스텁. 넘기는 인자는 UNKNOWN |
| Poll.exe | PE 2012-10-29, "Nextoric.Common.UserPoll" (pdb `D:\Project\POLL\...`) | UNKNOWN | **CONFIRMED (용도)**: PIN 의 `pollFileName`·`pollParamFormat` 으로 실행되는 사용자 설문 프로그램 (게임과 무관) |
| GameClient.bmp | BMP 300×210 24bit | 언급만 | 시작 스플래시 이미지 |
| GameClient.CT | Cheat Engine 테이블 | 분석됨 (ct-analysis.md) | 배포물 아님 |
| nmcogame.dll | Nexon "NexonMessenger Game Service 2.5.26.0", 2012-06-25, 서명 있음 | 분석됨 | 변화 없음 |
| bdvid32.dll | Bandisoft Bandivideo 2.0.0.5 (2009) | 언급만 | 동영상 녹화 기능용 서드파티 |
| d3dx9_31.dll / dbghelp.dll | Microsoft D3DX 9.15.779 / Image Helper 6.11 | 언급만 | 런타임 |
| fmodex.dll / fmod_event.dll | FMOD Ex 4.32.3 | 언급만 | 사운드 |

### 2.1 Gsxs.dat = 서버가 내려준 출석 달력 캐시 (LIKELY)
- 해독 결과 안의 정수가 전부 출석 보상 아이템이다: 203069296 출석체크 보상 주머니, 203054023 탈것 먹이(10일), 301008308~311 에플포인트 교환권 200/500/800/1100, 203031003 신속 물약 III (×10), 253240001 카오스 스크롤 (×10).
- 일차 값 (1), 4, 7, 11, 14, 18, 21, 25, 28 이 반복되고, 같은 묶음이 index 1~12 로 12번 나온다. 이는 GameDb `AttendanceCalendarTable` (`AttendanceCalendar id=1..12`, `DefaultReward 203069296`, `accum=4/7/11/14/18/21/25/28`) 과 같다.
- 클라 문자열: `PqGsxsData`/`PrGsxsData` 메시지, "Gsxs: duplicate item at '%s' (id=%d)", "Gsxs: duplicate map (path='%s')", 로그인 실패 시 `Gsxs.dat` 삭제 (ct-analysis.md).
- → 서버가 `PrGsxsData` 로 GameDb 보충 데이터를 보내고, 클라가 그것을 S 컨테이너로 저장하는 캐시 파일. 바이트 단위 레코드 레이아웃 (u8 태그, u32 count 12, …) 은 LIKELY 수준까지만 확인했다. **localhost 서버 영향**: 출석 UI 를 쓰려면 PrGsxsData 를 재현해야 할 수 있음 (UNKNOWN).

### 2.2 HShield/ (113) — 전부 서드파티 보안 모듈
- PE 48개: EhSvc.dll (HackShield Interface 5.7.19.610, 패킹), HSUpdate/HSInst/AhnUpGS (2015-01), V3Hunt/V3InetGS/v3pro32s, asc_*/fse_*/gfs_* (AhnLab Security Core 2.17.1), ahnrpt.exe (AhnReport), hslogmgr.exe, Update/autoup.exe (UPX).
- `*.scd`, `temp.cfg`: 헤더 "AhnLab, Inc.'s Security Core Data" + 암호화 본문 (15개). `3n.mhe` ("SM" 헤더), `hei.msd` ("FIEH"), `HShield.dat`, `HSUpdate.env` ("VH"), `Update/user.dat`: 암호화·서명 데이터.
- **Update/ 의 `*.dl-`, `*.ex-`, `*.sc-` 등 38개 = bzip2.** 풀어서 SHA256 비교 → **35개가 설치된 파일과 바이트 단위로 동일** (CONFIRMED). 다른 3개: `hs_nexon_dmo_all/ehsvc.dl-` (풀면 4,107,416 B ≠ 설치본 4,144,496 B), `hshield.da-`, `hs_heuristic/3n.mh-` → 설치본이 패치 39 이후 버전이다. `b_sign_all/0sgame.sc-` 는 `asc/0sgame.scd` 가 아니라 `asc/3/0sgame.scd` 와 같다.
- 로그: `HSUpChk.log` 평문 519줄, 2014-05-15 ~ 2015-12-10 업데이트 기록 (태그 AHNHSUPDA/W/EXA/EXW). `hshield.log`, `supdate.log` 는 레코드 단위로 암호화되어 있음 (`u32 len` + 암호문). 이 로그들도 배포 매니페스트에 포함되어 있다 → **배포자 PC 의 실행 흔적이 그대로 배포됨** (LIKELY).
- 게임 프로토콜·데이터와 관계 없음. localhost 재현에는 불필요 (KShim 실험에서 이미 우회).

### 2.3 wt.game_seed_info / WtPlay — 서비스 후 재배포 흔적 (LIKELY)
- 시드 파일 시각 2016-06-28, 마지막 클라 빌드 2015-11-26 이후. Nexon 정식 런처 (PIN 의 nexoncdn 패치) 와 별개인 `eastwt.com` P2P 배포 → 서비스 말기 또는 종료 후 묶음 배포본으로 추정. 이 저장소의 K 파일 세트가 그 배포 단위와 정확히 일치한다 (§1).

## 3. Data/ (335) — 복호·추출 상태
- `aaa.pk` (S 컨테이너, 아카이브 키 표) + `.chi` 334개 → **57,621 파일, 실패 0** (`analysis/chi/extract-log.txt`: ok 334, fail 0). 추출본 = 57,621 + bml→xml 6,196 = **63,817** (전부 존재 확인).
- 각 아카이브는 한 개의 최상위 폴더만 담는다 (여러 폴더에 걸친 아카이브 0). 아카이브 수: Avatar 104, Prop 70, Gadget 29, Fx 25, Sound 20, Map 13, Icon/Stuff/Layer/Sky/Npc 각 10, Monster 9, Stage 8, Gui 2, Vehicle/MonsterCard/GameDb/Grand 각 1.

## 4. 추출본 63,817 — 형식별 판독·분석 상태

매직 검사 결과 (전 파일): png 18,363 / dds 6,522 / wav 792 / ogg 48 / avi 7 / jpg 6 / ttf 3 / xs 12,280 (`XDICSCENE001`) / smy 447 / trn 447 / dttb 23 (`DTTB`) — **모두 단일 매직, 이상 파일 0**. bml→xml 6,196개 **XML 파싱 실패 0**.

| 폴더 | 내용 | 분석 상태 (이번 점검 후) |
|---|---|---|
| GameDb | dttb 23, bml 46, uset 1 | dttb 23 전 레코드 해독 (기존). bml 46 중 21개는 카탈로그·서버에서 사용. **나머지 25개는 이번에 스키마 기록** (§5). |
| Map | Map bml 446 (Globe, LayerTexture, Liquid, FogArea, TileRegion, MapObjectList), trn/smy/xs, dds 456 | 맵 카탈로그·충돌 분석에서 사용 (기존). 지형 텍스처 dds 는 렌더링 전용 |
| Monster / Npc | Model bml (`<Model><Actions>`) 195, nav 1,490, xs 952, png | 카탈로그는 GameDb 기준. **Model/Actions bml 과 nav 는 형식 미해독** (§6) |
| Avatar | ava 10,640, bml 950 (EnhanceEffect 462, WeaponEffect 381, WeaponFx 91), png 6,509 | **ava 이번에 헤더 수준 해독** (§6). bml 은 강화·무기 이펙트 (렌더링) |
| Fx | Fx bml 2,758 (FxItemParticle/Model/Ribbon/Ground/Straw), xs 1,230, dds/png | 렌더링 전용. 스킬 Fx 파일명이 SkillTable 참조 대상 (기존 카탈로그에서 일부 사용) |
| Prop / Gadget | RenderForm bml 1,332, xs 10,088, dds/png, nav 176 | 충돌은 `$` 프랍 CmMesh 만 사용 (기존). RenderForm 미분석 |
| Stage | UI bml 433 (Form/Panel/Button…; Game 413), 직업 생성 동영상 avi 7, 배경 jpg 4 | **미분석** — UI 레이아웃 (서버 무관) |
| Stuff | CutScene bml 19, TutorialDb (튜토리얼 168), Book 이미지, **Etc/battleSystem.lua** | **lua 는 이번에 처음 발견** (§7) |
| Gui | 폰트 ttf 3 (ds-digii, 맑은고딕 Bold, Tahoma Bold), FontInfo bml, Skin `.tai` 3 (텍스처 아틀라스: `이름, png, idx, 2D, u0, v0, u1, v1` 텍스트), ResNode bml | 렌더링 전용 |
| Grand | 셰이더 Globe*.fx 4, General.vsh/psh | HLSL 평문. 머리말 "Copyright (c) NCLIPSE Corporation" — 엔진 원 개발사 표기 (게임 배포사 Nextoric 과 다름) |
| Icon / Layer / Sky / MonsterCard / Vehicle | png 위주 (+nav 77) | 이미지 |
| Sound | wav 792, ogg 35 | 오디오 |

## 5. GameDb 에서 이번에 처음 기록한 표 (25)
전체 스키마: `analysis/k-inventory/gamedb-schema.md`. 서버 기능 관점의 요약:

| 표 | 내용 | localhost 관련 |
|---|---|---|
| StringBag_GameMsg (663) | 서버 결과 코드별 메시지 (`pin2Mismatch`, `pin2ErrorParam` …) | 오류 응답 코드 ↔ 문구 대응 근거 |
| StringBagLocal (20+12) | 접속 차단·셧다운제·SafeLogin 문구 | 로그인 실패 처리 |
| StringBag_CutScene (55), StringBag_MvGui (19) | 컷신 자막, 공통 버튼 문구 | — |
| TextFilter | 금칙어 3,035, 예약어 234 | 캐릭터 이름·채팅 검사 |
| NameCharSet.uset | 헤더 2412 = 영숫자 62 + KS X 1001 한글 2,350, 이후 비트맵 (LIKELY) | 이름 허용 문자 |
| DtEventTable (10) | 기간 이벤트 (아기별, 승리 기원구, 꿈 추적 장치; 2010~2014) — 일일/누적 보상 | 이벤트 |
| FunEventTableLocal (8) | 상시 이벤트: 아이템 드롭, NPC 스폰 (mapId·pos), 퀘스트 활성화 (questId 65) | 스폰/퀘스트 활성화 조건 |
| PartyEventTable (5) | 파티 인원별 경험치 버프 | 파티 보너스 |
| PcCafeDbLocal (3) | PC방 등급별 버프·아이템 | — |
| DunHordeTable (4) | 방어 던전: 미션 28, 트리거 242 (spawnGroupStart/missionSuccess…), 보상·드롭 | 던전 |
| DunTowerTable (1) | 의지와 시련의 탑 25층: 층별 스폰 218 (regionId, monsterId, Lv60, rank, 태생 버프), 보상 | 던전 |
| DunGuildFightTable (2) | 명예의 전장 (길드전) | 던전 |
| SpecifiedDifficultyDb | 영웅 던전 3 난이도 (hp×10, dmg×5, xp×15, money×6, 몬스터 Lv80~83) | 던전 |
| RdDuelTable / RdFlagTable / RdZombieTable | 대전 모드: 겨루기 (하네아 콜로세움), K.O 목장의 결투, 좀비 모드 (맵 6) — 직업별·레벨별 데미지 비율, 보상 시간 | PvP |
| HdUnlimitedArenaTable | 무제한 투기장 (300명, 직업별 데미지 비율 54) | PvP |
| EieldDataTable (16) | OX 퀴즈 / 몽키 하우스 / 피에스타 플래닛 필드 정원 | 이벤트 필드 |
| OxQuizTable (90) | OX 퀴즈 문제·정답·해설 | 이벤트 |
| MonsterInvasionTable (21) | 몬스터 침공: 맵·난이도·보스/중간보스/정예 소환 리액터·좌표 | 이벤트 스폰 |
| MonsterCardSetup | 카드 덱 슬롯 8, 강화 비용·경험치 표 (105), 드롭 금지 맵 | 몬스터 카드 |
| LatentAbilityDb | 잠재 능력: 등급 c/b/a × 단계, 옵션 539 (부위·장비 레벨별 수치) | 카오스 스크롤 결과 |
| PetTable (60) / PetDb | 펫 60종: 생산 87, 버프 365, 대사 662 / 레벨 82, 타이머, 능력 확률 | 펫 |
| NewbieGuild | 초보자 길드 (Lv5~30, 3일, 버프 1018010) | 길드 |
| IllustBookTable | 빈 표 (루트만) | — |
| **CcMerger.bml (GameDb/ 직속)** | `<Config DbConnectionString="server=ever-b1;port=3306;database=ever{0};uid=root;pwd=…">` — **개발사 내부 MySQL 접속 문자열이 클라에 남은 것**. 서버 측 도구 설정 잔재 (CcMerger = 국가코드별 DB 병합 도구로 추정, LIKELY). 서버 DB 가 MySQL·국가별 DB (`ever{0}`) 였다는 간접 근거 | 서버 구조 참고 |

이미 쓰이던 표 중 이번에 처음 스키마를 정리한 표: BookTable (책 126권), CropTable (작물 57: 성장 단계, 수확 등급별 결과), EieldDataTable, PetDb.

## 6. 형식 판독 (렌더링·애니메이션)
- **.ava (10,640)**: `u32 0, u32 8, u32 n(2/11/12…), u32 0` (헤더 변형 29종) + `u32 size` + QuickLZ 블록 (flag 3, 예: 2350→5220 B; 파츠 표: 스프라이트 이름 `SmUpperM` + 좌표·인덱스) + 작은 QuickLZ 블록 + 프레임 오프셋 표 (`u32 offset, u32 id` …) + 프레임 데이터. 기존 `epcrypt.qlz_decompress` 로 풀림 (CONFIRMED, 샘플 E010001). 프레임 데이터 형식은 UNKNOWN. 아바타 장비 그래픽 → 서버 무관.
- **.nav (1,836)**: `u32 2, u32 n, f32 1.0, f32 1.0, …` + UTF-16 동작 이름 (`stop w`, `idle w` …) + 프레임 번호·시간 (ms) 표 → **동작 (애니메이션) 상태 표** (LIKELY). 헤더 변형 27종. 몬스터 공격 모션 길이 = 공격 주기의 근거가 될 수 있음 (UNKNOWN, 후속 후보).
- **Monster/Npc Model bml**: `<Model><Actions>` — 동작 이름 ↔ nav/xs 연결 (미분석).
- **.tai**: 텍스트 아틀라스 (CONFIRMED, 평문). **.fx/.vsh/.psh**: HLSL 평문. **.uset**: §5.

## 7. Stuff/Etc/battleSystem.lua — 실서비스에 쓰이지 않은 전투 공식 초안 (LIKELY)
- 평문 Lua 9,625 B: `ATTACKRESULT_HIT/CRIT/BLOCK/MISS/RESI`, `getMaxHp(level, isMonster)` = 이차식 (몬스터 0.8122L²+39.1878, 플레이어 1.5255L²+48.4745), 명중·회피·막기·치명 보정 (레벨 차 × 3/2/1 %), 무기 최대 피해 `dps × speed × 2 / (2 − balance%)`, 방어 흡수 `max(2, min(70, 100·AC/(AC+400+85·Lv_atk)) + 5·lvlDiff)`, 치명 ×2. 주석에는 C++ 원본 (`WeaponFactor`, `TextQueue::inst().pushText`, 깨진 cp949 한글) 이 들어 있다.
- **그러나 실서비스 값과 맞지 않는다**: 몬스터 최대 HP (CombatStatPresetDb DefaultPreset, 기존 CONFIRMED 663/667) 와 비교하면 L10 129 vs lua 120, L30 1,474 vs 770, L50 5,725 vs 2,070.
- 피해 감소 공식도 다르다: 원본 클라 함수 0xa030f0 실행으로 확정한 실제 공식 (`analysis/world/features/damage-formula.md`, 감소 = 0.25×방어도/(27×공격자L+150) + 흡수 + 0.05×레벨차) ≠ lua `AC/(AC+400+85·L)`.
- 클라 (K DP, T1) 에 Lua 엔진 흔적이 없다 (`Lua 5`, `luaL_`, `lua_pcall`, `battleSystem` 문자열 0). → 초기 개발 단계의 서버 측 프로토타입이 리소스에 남은 것으로 판단. **localhost 전투 공식으로 그대로 쓰면 안 됨.** 공식의 "구조" (명중→막기→치명 순서 판정, 흡수 공식 형태) 는 실서버 캡처로 검증할 가설로만 사용한다.

## 8. 결론
| 구분 | 상태 |
|---|---|
| 원본 464 파일 개별 기록 (크기·시각·SHA256·형식) | **완료** (`source-files.json`) |
| Data 복호·추출 | 완료 (기존, 실패 0, 이번에 재확인) |
| 서버·게임 로직 관련 데이터 (GameDb 70 + Gsxs + PIN + lua) | **전부 읽고 기록함** — 25개 표 + Gsxs + lua 는 이번에 처음 기록 |
| 런처·보안 모듈 (WtPlay, Poll, wt.*, HShield 113) | 용도 확인. HShield 패치 35/38 이 설치본과 동일. 암호화 데이터 (scd, 로그) 내부는 분석 대상 아님 |
| 렌더링 리소스 (ava/nav/xs/dds/png/Fx/UI/사운드) | 형식 식별 + 매직 검증 완료. ava 헤더·nav 개요만 해독, 세부 형식 UNKNOWN (서버 재현에는 불필요) |

후속 후보 (서버 재현 관점 우선순위):
1. StringBag_GameMsg 키 ↔ 서버 응답 결과 코드 연결 (오류 응답 재현).
2. PrGsxsData 직렬화와 Gsxs.dat 바이트 레이아웃 확정 → 출석 기능.
3. nav 동작 길이 ↔ 몬스터 공격 주기 (전투 타이밍).
4. FunEvent / MonsterInvasion / Dun* 표를 기존 맵·스폰 카탈로그와 교차 연결.
