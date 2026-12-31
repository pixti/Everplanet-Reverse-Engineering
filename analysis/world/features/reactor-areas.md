# 리액터 자동 타이머 · 리액터 영역 피해 (2026-10-07)

구현: `reactor_engine.py` reactor_autostart / reactor_area, `ep_server.py` space_enter/leave (지역 디버프 기계 재사용), 옵션 `--reactor-auto safe|all|off`, selftest part36.

- K 실기: 516 머나먼 해안 간헐천(5020050)이 분출하지 않았습니다. 원인 = 서버 타이머가 상호작용 뒤에만 시작했기 때문입니다 (CONFIRMED).
- 5020050 상태: Birth 8초 → 3.3초 → **active 7초**(SteamSpurt, EventSpace 7020902 '매우 뜨거운 물' → 버프 1022002 '뜨거운 물' 1초마다 −20) → down 3.3초.
- 첫 타이머에 맵 파일 `firstTimeoutBonus` ms를 더합니다(간헐천마다 엇갈림, LIKELY).
- 상태 0에 타이머가 있는 리액터는 322개입니다. 그중 몬스터 소환·퀘스트·아이템 동작이 없는 순환만 자동 시작합니다('safe'). 나머지는 `--reactor-auto all`에서만 시작합니다(서버 규칙 UNKNOWN).
- 리액터 영역: 30개 상태(간헐천, 화산 폭발, 폭탄 구멍, 함정, 불길 등), b7 v80 = EventSpace id, v100 = f32 반경(0.5~8).
  - 캡처에서 클라가 리액터 영역을 PuChaEsNotify로 보고한 적이 없습니다(지역 id 60xxxxx만) → 서버가 판정합니다.
  - 판정: 0.2초 주기, x/y 반경 안 + |dz| ≤ 3 (LIKELY).
  - 상태가 끝나거나 밖으로 나가면 leave 스크립트를 실행합니다.
- 미확인: 원본의 판정 주기·높이 조건, PiHpMpChange 등 버프 외 동작(로그만).
