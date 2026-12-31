# 캡처 세션 목록 (수동 기록 — 세션 폴더는 절대 덮어쓰지 않음)

| 세션 | 세트 | 방식 | 실험 | 내용 요약 | 비고 |
|---|---|---|---|---|---|
| T1-20260928-203622 | T1 | launcher | 초기 시도 | 패킷 0 | |
| T1-20260928-203916 | T1 | launcher | 초기 시도 | 패킷 0 | |
| T1-20260928-204328 | T1 | launcher | 로그인 | 86 pkt, WorldSelect 정원초과(-1) 반복 | ChaList 이후 없음 |
| T2-20260928-205605 | T2 | wait | 로그인→월드 진입→전투 | 843 pkt, mark 5 | 기준 T2 캡처, 보존 |
| T1-20260929-030325 | T1 | launcher | **T1-1** 로그인→캐릭터 목록→UI 조작→게임 진입→플레이 | 1876 pkt, 104 클래스, decode 1876/1876 | mark 0개 (사용자 mark 미입력), events sha256 = analysis/net/.T1-20260929-030325.events.sha256 |
| T2-20260929-031614 | T2 | wait | T2-A 시도 (사용자가 실행 직후 X로 정상 종료) | 24 pkt (로그인 구간), code-match OK, 정상 end | 보존, 분석 대상 아님 |
| T2-20260929-031832 | T2 | wait | **T2-A** 캐릭터 선택→월드 진입 (+사용자 플레이: 전투·리액터·NPC) | 1554 pkt, decode 1548/1554 (실패 6 = PrChangeQuickSlot, 기존과 동일), mark 3 | mark 가 실제 행동보다 늦게 기록됨(아래 WORK.md), events sha256 = analysis/net/.T2-20260929-031832.events.sha256 |
| T2-20260929-191400 | T2 | wait | **T2-B** NPC 대화·열기구·퀘스트 보고/수락·채집·줍기·포털 | 3257 pkt, decode 3245/3257, mark 7 (mark 늦음, 보고/수락 순서 반대) | events sha256 = analysis/net/.T2-20260929-191400.events.sha256 |
| T2-20260929-200603 | T2 | wait | **T2-C** 상점 구매/판매, 대화 닫기, 선택지, NPC 퀘스트 보고/수락 | 1715 pkt, decode 1703/1715, mark 12 | events sha256 = analysis/net/.T2-20260929-200603.events.sha256 |
| T1-20260929-221218 | T1 | launcher | **T1-2** 새 캐릭터 생성 → 257 → 258 → 257 (포털 0x70102020 ×2) → 259 (0x70102021) + 채팅 5 | 2975 pkt, decode 2973/2975, mark 2 | events sha256 = analysis/net/.T1-20260929-221218.events.sha256, 원본 사본 analysis/net/T1-2-portal-chat-raw.json |
| T1-20260929-224219 | T1 | launcher | T1-3 첫 시도 — GameClient attach 없음 | pkt 0, end 없음 | 보존, 분석 대상 아님 |
| T1-20260929-224433 | T1 | launcher | **T1-3** 채팅 hello, /test(클라 거부), /?, /누구 → PqWhoIs | 808 pkt, decode 808/808 | events sha256 = analysis/net/.T1-20260929-224433.events.sha256 |
