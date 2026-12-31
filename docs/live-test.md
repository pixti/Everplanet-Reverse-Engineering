# K 클라 실기 확인

정적 분석과 자동 테스트만으로 정한 값은 실기에서 자주 틀린다. **여기서 확인하기 전까지는 LIKELY** 다.
한눈에 볼 때는 [요약 체크리스트](live-test-checklist.md). 확인한 항목은 두 곳에서 지우고, 결과를 WORK 4장 해당 절과 [STATUS](STATUS.md) 2장 표에 반영한다.
(무인 파이프라인이 만드는 `automation/board/LIVE_TEST.md` 의 항목도 확인할 때 여기로 합친다.)

## 1. 절차
**사용자가 PC 를 쓰는 중이면 Claude 는 실기 조작을 하지 않는다.** 사용자가 직접 할 때는 `run-server.bat` → `RunKShimClient.bat`.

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

## 2. 확인할 것 (최근 구현부터)

### 가장 먼저 — 4.102 이후와 구조 변경
- [ ] 4.102 / 4.117 마법 부여 · 강화 주문서 · 보호 증가 (강화 단계 상한), 강화 실패 시 보호 횟수, 재판별은 거절되고 창이 멈추지 않는지
- [ ] 4.103 이름 변경, 2차 비번 변경, 거절 응답들 (창이 멈추지 않는지)
- [ ] 4.104 순간이동 장치, `!` 채팅 명령
- [ ] 4.105 금고 비번. 5회 틀린 뒤 잠김 → 재접속해도 잠김 → 초기화로 풀림 (4.110)
- [ ] 4.106 모코 (n1:7), 시튼 (n8:1), 장비린내 NPC, 스쿨플래닛 포털
- [ ] 4.107 칭호 주문서, 재접속 뒤 칭호 · 전문기술 창
- [ ] 4.108 시련의 탑 전체 흐름 (대부분 GUESS). 가방이 가득 찬 채 보상 받기 → 비우고 다시 받을 수 있는지, 재접속 뒤에도 되는지 (4.117)
- [ ] 4.113 보너스 목록 (sub 0x20) · 줄 구간 (sub 0x700) 이 있는 장비의 강화 · 소켓 · 마법 부여, 강화 뒤 툴팁 능력치
- [ ] 4.114 광역 스킬로 여러 마리 타격 · 버프 · 끌어오기, 넉백 방향과 거리
- [ ] 게임 락 (4.115) · Lua 격리 (4.116) 뒤 회귀 (진입, 저장, 보스전)

### 4.75 ~ 4.101
- [ ] 보스방 (선장 크로우, 트럼프 킹/퀸 원더랜드, 수호자): 전투 시작 대사, HP 구간 소환 · 버프, 사망 시 문 열림, 스킬 선택 · 접근 · 정지, 경보 문구, 소환 수명 (4.75–4.77)
- [ ] 플래닛: 가구 집기 · 옮기기 · 회수 · 사용, 플래닛 키우기, 방명록 삭제 (4.80–4.84)
- [ ] 던전 난이도 2–4 (4.83)
- [ ] 기력 게이지 · '기력 +N', 부활 · 순간이동 하루 충전 (4.85–)
- [ ] 거절 문구: 플래닛/던전 입장, 가방 가득 줍기, 운송 요금, 장비 레벨, 보석
- [ ] 위탁 · 우편의 기간제 제한 (4.97)
- [ ] 치장 분해 결과 문구 495 (4.101)

### 4.51 ~ 4.69
- [ ] 타니 · 아론 생성 → 리버런 롱다이크 시작, 퀘스트 1702/1706, 새 캐릭터 비행선 인트로
- [ ] 소환수 (황제 독수리 L1–6), 흑 · 백마법사 가디언 구슬, 끌어오기 4종, 평온 회복, 괴성 버프 2개
- [ ] 염화 · 뇌격 폭발, 정의 용감무쌍, 번개 방패 반사, 타격 발동 (4.56/4.57)
- [ ] 탈것 피격 하차, 의자 이동 해제, 단축키 · 옵션 재접속 유지, 같은 NPC 겹침 해소
- [ ] 퀘스트 도구 회수, 반복 퀘스트 다음 날 재수락, 전문기술 필요 XP · 제조법 레벨 차, 경로 NPC 대사, 출석 뒤 튕김 없음

### 그 이전
- [ ] 강화 · 보석 (4.14), 캐시샵, 위탁판매, 우편 보내기, 좀비모드 룸, 경작, 마이플래닛 설정, 몬스터 예비동작, 퀵슬롯 교환, 칭호, 업적 창
