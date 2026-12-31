# CHI 접근 — 라이브 동적 추적 결과 (PHASE D)

Date: 2026-09-28
대상: T1 `EverPlanet_Free_Server\GameClient.exe` 직접 실행 (`--as-invoker`, Frida)
도구: `tools/ftrace.py`  로그: `analysis/trace/t1-chi.jsonl`, `t1-decrypt.jsonl`, `t1-chiopen.jsonl`

## 요약

정적 역분석으로 재구성한 CHI 복호 경로가 **실행 중인 클라이언트에서 그대로 관측됨** → 재구현이 실제 코드와 일치함을 라이브로 검증. [CONFIRMED]

주의: T1 GameClient.exe를 **직접** 실행하면 초기화 도중 태국판 nmcogame.dll의 검사에 걸려
`GameClient.dmp`를 남기고 종료됨. .chi 로딩과 종료가 경합하여, 실행마다 종료 시점이 달라짐.
따라서 개별 `pk_*.chi`의 **완전한** 소비 체인(parse→game data consumer)까지는 아직 미포착. [UNKNOWN]
정상 실행(런처 경유 또는 CT 적용 또는 T2)에서 재확인 필요.

## 관측된 호출 순서 (직접 실행, 초기화 단계)

```
File_OpenForRead(0xae4c80)  CreateFileW("GameClient.pin")            [열림]
  └─ SmartInStream[9] (0xae5a50) → SContainer_Parse(0xae5af0)
        └─ Chi_Checksum(0xaf34f0)                                    ; pin = S컨테이너(암호화X/체크섬)
File_OpenForRead  CreateFileW("GameClient.xml")                      [없음, rv=-1]
File_OpenForRead  CreateFileW("Data/aaa.pk")                         [열림]
  └─ SContainer_Parse(0xae5af0)
        ├─ Chi_Decrypt(0xaf38e0)  (len=55160, key=0x0)              ; aaa.pk 본문 복호
        ├─ Qlz_Decompress(0xaf3000) rv=0xd76f (=55151 압축해제)
        └─ Chi_Checksum(0xaf34f0)
[일부 실행에서 여기까지 진행:]
ChiFs_OpenArchive(0xaffc10)
  ├─ Chi_Decrypt(len=128, key=<ChiFroup.key>)                        ; 0x80 헤더 128B 복호  ★ chi.py와 일치
  └─ Chi_Decrypt(len=32, key=K+0), (len=32, key=K+1), (len=32,K+2)…  ; 32B 엔트리, 순차 키  ★ chi.py와 일치
CreateFileW("GameClient.dmp")                                        ; nmcogame 검사 → 크래시 덤프 → 종료
```

## 라이브로 확인된 사실

| 항목 | 값 | 상태 |
|---|---|---|
| pin/aaa.pk를 여는 함수 | `File_OpenForRead` 0xae4c80 (CreateFileW 래퍼) | CONFIRMED |
| aaa.pk 는 S컨테이너 | Chi_Decrypt→Qlz_Decompress→Chi_Checksum 순 | CONFIRMED (라이브) |
| aaa.pk 복호 키/길이 | live key=0x0, len=55160 = 파일에서 읽은 값과 일치 | CONFIRMED |
| .chi 헤더 복호 | 0x80에서 **128바이트**, key=ChiFroup.key | CONFIRMED (chi.py와 동일) |
| .chi 엔트리 테이블 | **32바이트**씩, key=(entKeyXor^key)+i **순차 증가** | CONFIRMED (chi.py와 동일) |
| 복호 함수 caller | SContainer_Parse(aaa.pk/pin), ChiFs_OpenArchive(.chi 헤더/엔트리) | CONFIRMED |

→ `tools/chi.py`/`tools/epcrypt.py`의 헤더·엔트리·복호 로직이 실제 클라이언트 동작과 일치. [CONFIRMED]
   (정적 검증(Unicorn)에 이어 동적 검증까지 완료)

## 아직 미확인 [UNKNOWN]
- 개별 `pk_*.chi` 의 flag별 처리(xor_pad/QuickLZ/checksum)와 **소비 함수(consumer)** 의 라이브 경로
  (T1 직접 실행은 그 전에 종료됨)
- DTTB(NpcTable 등)가 실제 로드되는 라이브 시점 (게임 진입 필요)

## 다음 후보
- 정상 실행에서 재확인: (a) 런처 경유(현재 관리자권한/게이팅 문제), (b) CT 적용본, (c) T2(HShield)
- 또는 관찰 목적의 최소 keep-alive(nmcogame MessageBox 억제)로 T1을 초기화 통과시켜 pk_*.chi 소비까지 관측 — **사용자 승인 필요**
