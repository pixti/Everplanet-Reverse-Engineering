# NPC 대화 상태 머신 (Localhost)

구현 2026-10-05: `tools/local_server/npc_dialog.py`, selftest part25. K 실기: 그레이시아스 행성 생성 대화 전 과정 확인.

- NpcTable **b11** = 대화 상태 머신 (1,164 NPC 전부 해석): 상태 `[flags][0x01 이름][0x02 본문][0x04 int][0x08 선택지 수, (flags, 0x01 다음 상태, 0x02 라벨, 0x04 퀘스트, 0x08, 0x10 아이템, 0x20 개수, 0x40)…][0x10 1, 행동 수, 행동…][0x20 Lua 스크립트][0x40 int]`. **b12** = 문자열 묶음 (`#sb(키)`).
- Lua 스크립트 43 개, 함수 10 여 종 (isPlanetExists, isQuestActive, getLevel, getItemCountInBag, random, npcResAddSelection, npcResSay, npcResSetQuery, npcResClearSelection …) → 부분 해석기 (if/elseif/else/end).
- PdNpcInteractResponse `[1][npc][-1][0][1][1][query wstr][본문 wstr][0][선택지 수][라벨 wstr…][0][0][1][상태 이름 9 B]` — T1 빈 응답 50 B · Create 102 B 바이트 동일.
- PuNpcInteractSelect `[npc][번호]` → 현재 상태 선택지의 다음 상태 (질의 `$PlanetCreate` 가 걸려 있으면 성공/실패 분기). 선택지 라벨의 `#sb()` 는 서버가 풀어서 보냄 (T1), npcResSay 본문은 표식 그대로 (클라가 풀음).
- 시작 상태에 선택지나 스크립트가 있는 NPC 만 새 엔진으로 응답, 나머지는 기존 응답. 퀘스트 선택지 ('[진행] …') 는 클라가 따로 붙임.
