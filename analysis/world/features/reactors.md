# 리액터 상태 머신 (Localhost 엔진)

구현 2026-10-05: `tools/local_server/reactor_machine.py` (ReactorTable b7 파서) + `reactor_engine.py` (서버 실행), selftest part22.

## b7 문법 (K GameDb 2,861 행 중 2,694 해석, 맵 배치 리액터 98.3 %)
- `[상태 수, 상태…]`, 상태 `[flags][0x01 이름][0x02 모델][0x04 애니][0x08 int][0x10 int][0x20 이펙트][0x40 사운드][0x80 int][0x100 int][0x400 트리거 수, 트리거…]`
- 트리거 `[flags][0x01|0x02 int][0x01 int][0x04 시전 ms][0x08 종류, 문구][0x10 문자열][0x20 문자열][0x40 문자열][0x80 반경][0x100 1, ms (타이머)][0x200 int, 신호 이름][0x400 전이 수, 전이…][0x800 int][0x1000 int]`
- 전이 `[flags][0x01 다음 상태][0x02 확률 /1,048,576][0x04 1, 행동 수, 행동…]`, 다음 상태 'Death' = 사라짐 (b1 ms 뒤 재등장)

## 패킷 (T1-20261004-013539 40 회 대조)
- PrReactorTrigger 성공 26 B `[1][inst][리액터][요청 arg][0][0][1]` · 실패 36 B `[0]…[0][메시지][ff][0][0]`
- PdReactorChangeState `[inst][상태 번호][서버 tick]` (상태 번호 = b7 정의 순서)
- 순서: 성공 → 상태 변경 → 행동 (인벤토리는 한 아카이브) → 'Death' 면 PcZoRemove + PdReactorRemovedNotify

## 구현한 행동
PiQuestFilter · PiItemCheck · PiItemTake · PiItemGive · PiRandomItemGive · PiItemDrop · PiQuestAchieve · PiZoneEffect · PiMonsterSpawn (0x500Bxxxx 소환 + PdZoSay + 이펙트) · PiMonsterAwake · PiReactorCall (신호) · PiWarpZone / PiWarpPos (맵 파일 MoDummy) · PiBuffAttach (HP/MP 틱 버프만) · PiPlanetDailyGift.
T1 시나리오 재현: 젖소 (교환), 고사리 (채집 → 사라짐), 화로 (1 s 뒤 몬스터 2 소환), 묘목 (미션 직접 달성), 샘물 (일일 선물). 미구현 행동은 서버 로그에 'not generated'.
