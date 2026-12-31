# 캐릭터 생성 · 삭제 · 여러 캐릭터 (2026-10-07)

구현: `tools/local_server/account_store.py` (계정 명단 + 와이어 형식 + 새 캐릭터), `ep_server.py` on_PqChaList / CheckName / Create / Delete / Restore / PuChaDeleteComplete(Error) / PqChaSelect, selftest part35.
저장: `saves/account-local.json` (명단: char_id, slot, delete) + 캐릭터마다 `saves/character-<id>.json`. 삭제 확정 시 파일은 `saves/deleted/`로 옮깁니다(지우지 않음).
멀티 방향: 계정 ↔ 캐릭터 파일이 이미 분리돼 있습니다. 지금은 선택한 캐릭터 하나를 Shared에 올리는 단일 세션 구조이고, 멀티 세션은 연결마다 캐릭터 객체를 두는 다음 단계입니다.

| 항목 | 형식 | 근거 |
|---|---|---|
| 캐릭터 id (선택/삭제/복구/삭제완료) | 4바이트, `out[i] = SBOX[(b[i] + i) & 0xff]` (T1 0x939300, 표 T1 0xe7b080 = K 0xe614c0) | CONFIRMED 7/7 캡처 쌍 |
| PqChaCheckName → PrChaCheckName | [wstr] → [u32 0 = 사용 가능 / 그 외 'notAvailableAlreadyUsed'] | CONFIRMED (T1 정적 0x58a680 + 캡처 4건) |
| PqChaCreate | [32B 토큰][wstr 이름][u32 직업선택 1~9][u8 성별][u32 얼굴][u32 피부][u8 피부색][u32 머리][u8 머리색] (u32/u8 모두 같은 S-box 인코딩) | CONFIRMED 5/5 |
| PrChaCreate | [u32 결과][목록 항목]; −2/−3 = 'failedSameName' | T1 2/2 **바이트 동일** 재구성 |
| 목록 항목 | [u32 id][u16 slot][wstr][u32 0][u8 상태][u32 시각][u8 직업][u8 성별][u32 레벨][u32 1][u8][u8][10B] + 착용 30 | 상태 2 = 삭제 대기 (T1 1/1) |
| 삭제 | PqChaDelete → PrChaDelete [0][0x20cbb4d8] → 다음 목록에서 상태 2 → 클라 PuChaDeleteComplete → 제거 | T1 1/1 흐름 |
| 직업 번호 | 수습: 전사 1 마법사 2 궁수 3 도적 4 뱀파이어 17 나린 31 에리프 37 아론 43 봄비 49 | ItemTable b40 시작 장비 직업 목록 (CONFIRMED) |
| 새 캐릭터 | JobClassDb InitInven(성별 열) · InitialQuickSlot · 1레벨 스킬(skillPoint 0 level 1), HP/MP 공식, 시작 맵 257 | T1 궁수 178/60 · 스킬 4개 일치, 시작 맵 T1 2/2 · T3 3/3 |

미확인: 슬롯 최대 수(클라 데이터에 없음, localhost 8), 삭제 대기 시각의 단위, 성별 1(남성) 실제 값, 목록 [u8][u8](생성 시 1 1).
금고: 금고 레코드는 PrChaSelect 인벤토리 안(캐릭터마다 24칸)에 있습니다 → 이 구조에서는 **캐릭터별**입니다(원본 공유 여부 UNKNOWN).
