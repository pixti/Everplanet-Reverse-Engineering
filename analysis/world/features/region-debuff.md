# 지역 디버프 (이벤트 지역 → EventSpace → 버프 → 피해 틱)

작성 2026-10-06. 코드: `ep_server._regions_update / _region_script / _region_buff_on / _region_ticks / _buff_off`,
`world_state.region_scripts`, `messages.pd_stat_archive_dot_tick`, selftest **part33**.
표기: CONFIRMED / LIKELY / SUSPECTED / UNKNOWN · IMPLEMENTED / SELFTESTED / K-VERIFIED.

## 1. 데이터 경로
```
맵 파일 <MoRegion pos regionId radius>          (클라가 판정)
  → PuChaEsNotify [x,y,z][u8][-1][n][id…]       (클라 → 서버, 안에 있는 지역 전체 목록)
  → RegionTable[id].b4 = EventSpaceTable id
  → EventSpaceTable b3 = 진입 스크립트, b4 = 이탈 스크립트  [1, n, Pi액션 × n]
  → PiBuffAttach ['',0,0, 2, 버프, 0] / PiBuffDetach ['',0,0, 2, 버프, 0, 0]
  → BuffTable[버프]: b13 틱 간격, b21 [1, 17, 1(HP), f32 틱당 값], b12 지속 (없음 = 지역에 있는 동안)
```

| 항목 | 값 | 출처 | 판정 |
|---|---|---|---|
| 지역 (맵 515 쉬어가는 해안) | 6020901 '해저 화산 부근', RegionTable b7 = [0, 1, 515] | K 데이터 | CONFIRMED |
| 범위 | MoRegion **원** 중심 (147.58, 97.51, −7.99) 반경 3.14 (Ithaca/A1.bml.xml:2114). 같은 중심에 반경 4 인 6020336 (EventSpace 없음) 도 있음 | K 맵 파일 | CONFIRMED (모양) |
| 판정 주체 | 클라 (진입/이탈마다 PuChaEsNotify) | T1 72/72, T3 11/11 | CONFIRMED |
| 판정 규칙 (2D/3D, 경계 여유) | T3 진입 지점 2D 거리 2.6, 이탈 보고 지점 2D 2.69 (< 3.14) → 단순 2D 원으로 설명 안 됨 | T3 | **UNKNOWN** |
| EventSpace | 7020905 '좀 뜨거운 물': 진입 PiBuffAttach 1022003, 이탈 PiBuffDetach 1022003 | K 데이터 | CONFIRMED |
| 버프 | 1022003 '좀 뜨거운 물' — "{interval}초마다 {peHp}의 피해", b13 2000 ms, b21 −30.0, **b12 없음** | K 데이터 | CONFIRMED (데이터) |
| 지속 | b12 없음 → 이탈 스크립트가 끄기 전까지 | 데이터 | LIKELY (T3 은 ON 65.3 s 후 OFF, 이탈 1.7 s 뒤) |
| 이펙트·사운드 | BuffTable b24 `[1,1,4,26,"Fx/Buff/scratch","Sound/Fx/PoisonHit",0.6]` — 클라가 재생 | K 데이터 | 재생 조건 UNKNOWN (→ 실기 A/B) |
| 중첩 | 같은 그룹 (BuffTable b1, 없으면 id) 재부착 = 이전 OFF + 새 ON (기존 버프 규칙) | T1 소모품 | LIKELY |
| b16 [2, 0x400000001], b17 8 | 의미 | — | UNKNOWN |

같은 구조의 다른 피해 지역 (K 데이터, 지역 연결 있는 것): 527 '매우 뜨거운 온천수' 6020014 → 1022002 −20/1 s,
'화산 분화구' 6020004 → 1022004 (2 s). b21 형식이 17 (고정값) 이 아닌 49/57 (값 + f32 0.1 등) 버프는 **틱 미생성** (형식 UNKNOWN, 아이콘만).

## 2. 패킷
### T3 (데이터 경로 확인, 피해 없음) — 1/1
```
2700.077 C2S PuChaEsNotify [146.86, 95.00, −1.16][1][-1][1][6020901][0]
2700.096 S2C PdChaEsNotify [-1][1][6020901][0]
2700.096 S2C PdStatArchive 버프 원소 ON  serial 316, buff 1022003, tick   ← 같은 ms
         (피해 틱 0 개 — 사용자 메모 "2초마다 30의 피해 툴팁, 데미지·소리·이펙트 없음")
2763.666 C2S PuChaEsNotify [150.25, 96.72, −1.16][1][-1][0][0]       (이탈)
2763.682 S2C PdChaEsNotify [-1][0][0]
2765.378 S2C PdStatArchive 버프 원소 OFF serial 316 (꼬리에 tick 값 있음 = T1 OFF 와 다름)
```
### T1 피해 틱 (흘기기 뱀의 독 1040005, 몬스터 스킬로 부착)
- 부착 후 **첫 틱 26~100 ms**, 이후 **2 s 간격**, 5 틱 후 10 s 에 OFF (T1-20261004: 9 회 반복 모두 같음).
- 공격자 있음 (52 B): `[hit ms 0][103][u8 1][vint −3][0][1][kind 0x02][u16 3][u32 몬스터][0][u32 스킬][lvl][ff]`
- **공격자 없음 (41 B)**: `[0][39][u8 9][vint −3][0][1][kind 0x02][u16 3]` — 독을 건 몬스터가 죽은 뒤의 틱 (T1-20260930 318.1~326.1 s, 4/4).
  → 지역 피해 = 공격자 없음 → **41 B 형식 사용** (LIKELY: 원본 지역 피해 캡처 없음).
- 원본 리더가 41 B 를 끝까지 읽음 (selftest part33, 41/41).

## 3. 생명주기 (Localhost 구현)
| 단계 | 동작 | 근거 | 상태 |
|---|---|---|---|
| 진입 | PuChaEsNotify 목록에 새 지역 → 에코 + EventSpace 진입 스크립트 | T1/T3 | IMPLEMENTED · SELFTESTED |
| 부착 | 버프 원소 ON (기존 `_buff_on`, 서버 시리얼) | T3 바이트 동일 | IMPLEMENTED · SELFTESTED |
| 틱 | 0.1 s 후 첫 틱, 이후 b13 간격; HP −30 → `_player_damage` + 41 B 기록 (`--region-dot-record off` = HP 만, A/B 용) | T1 독 | IMPLEMENTED · SELFTESTED |
| 이탈 | 목록에서 빠짐 → 이탈 스크립트 PiBuffDetach → 원소 OFF (T1 만료 형식), 틱 정지 | 데이터 + T3 | IMPLEMENTED · SELFTESTED (OFF 시점: T3 1.7 s 지연은 따르지 않음) |
| 재진입 | 새 시리얼로 다시 ON | — | IMPLEMENTED · SELFTESTED |
| 겹친 지역 | 같은 버프를 붙이는 다른 지역 안에 있으면 OFF 안 함 / 다시 붙이지 않음 | — | IMPLEMENTED (localhost 선택) |
| 조건 스크립트 | Pi*Check / Pi*Filter 가 있는 스크립트 (OX 퀴즈 등) 는 실행 안 함 + 로그 | — | 규칙 UNKNOWN |
| 사망 | 틱 피해로 HP 0 → 필드 사망 (기존 경로). 버프는 남고 틱만 멈춤 | T1: 사망 시 해제되는 버프 규칙 UNKNOWN | IMPLEMENTED · SELFTESTED |
| 부활 · 맵 이동 | PuChaMoveZoneAck 때 모든 지역 = 이탈 처리 (OFF). 새 맵 안에서 클라가 다시 보고하면 다시 부착 | 원본 UNKNOWN | IMPLEMENTED (SUSPECTED 규칙) |
| 재접속 | 버프 저장 안 함 → 새 접속에서 클라가 지역 안이면 다시 보고 → 부착 | — | 2순위 작업 (버프 저장) 과 함께 |

## 4. UNKNOWN
- 원본 서버의 지역 피해 틱 존재 여부 자체는 캡처 없음 (T3 = 없음, T1/T2 = 지역 미방문). 데이터 텍스트 "2초마다 30의 피해" 와 BuffTable b21 이 근거.
- 첫 틱 시점 (T1 독은 즉시, 지역은 미관측), 이탈 후 OFF 지연 (T3 1.7 s), 맵 이동 시 처리, 사망 시 해제 여부.
- 41 B 형식의 플래그 비트 (103→39, 1→9) 중 어느 쪽이 "공격자 없음" 인지.
- b21 형식 49 / 57 (5 번째 f32) 의 의미 → 해당 버프 틱 미생성.
- 클라 범위 판정 규칙 (2D/3D, 높이 무시 여부).

## 5. K 실기 체크리스트 (사용자 조작)
서버: `--region-dot-record on` (기본). 이동: GameConsole (게임 채팅 `!콘솔`) → [맵 이동] 515 좌표 147.5 97.5 / [위치 · 지역] 에서 지역 선택 → 좌표로 이동, '바로 밖으로'. 실시간 X/Y/Z·보고된 지역 ID 표시.
1 진입 · 2 아이콘 · 3 HP 감소 · 4 피해 숫자 · 5 이펙트 · 6 사운드 · 7 틱 간격 (2 s) · 8 밖으로 · 9 아이콘 사라짐 · 10 재진입 ·
11 사망 (지역에서 HP 0 까지) · 12 부활 (마을 / 그 자리) · 13 맵 이동 후 아이콘 · 14 재접속.
A/B: 서버를 `--region-dot-record off` 로 다시 띄워 3~6 비교 (HP 만 vs HP + 41 B 기록).
