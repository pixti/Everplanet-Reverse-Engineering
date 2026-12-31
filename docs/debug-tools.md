# 디버깅 / 분석 도구 (사용자 목표 2)

Date: 2026-09-28

기준 바이너리: `EverPlanet_Free_Server/GameClient.exe` (태국, 보호 없음). 공식 한국 exe는 패킹돼 있어 정적 분석 불가,
`GameClient_DP.exe`는 덤프라 섹션 구성이 다름. 모든 도구는 `--pe`/첫 인자로 다른 exe 지정 가능.

## 1. 정적: tools/callgraph.py  — Status: TESTED

최초 1회 색인(약 25초) → `analysis/callgraph/*.pkl` 캐시. 함수 25,205개 / 직접 호출 263,168개 / 데이터 참조 116,750개.

```
python tools/callgraph.py EverPlanet_Free_Server/GameClient.exe info    8c45f0     # 참조 문자열, import, 호출자/피호출자
python tools/callgraph.py EverPlanet_Free_Server/GameClient.exe callers af38e0 3   # 누가 호출하나 (트리)
python tools/callgraph.py EverPlanet_Free_Server/GameClient.exe callees affc10 2   # 무엇을 호출하나
python tools/callgraph.py EverPlanet_Free_Server/GameClient.exe strref  "dttb"      # 문자열을 쓰는 함수
python tools/callgraph.py EverPlanet_Free_Server/GameClient.exe import  "connect|send|recv"
python tools/callgraph.py EverPlanet_Free_Server/GameClient.exe vtable  "NpcTable"  # RTTI 클래스 메서드
python tools/callgraph.py EverPlanet_Free_Server/GameClient.exe name    8c29b0 NpcRecord_Deserialize
```
- 함수 이름은 `tools/names.json`에 저장되어 모든 출력에 표시됨 (세션 간 지식 누적).
- 가상 함수는 `{Class::[slot]}`로 표시.
- 한계: 간접 호출(가상/함수포인터)은 정적으로 안 보임 → 아래 동적 추적으로 보완.

## 2. 동적: tools/ftrace.py (Frida 17) — Status: TESTED on 64-bit test process / **NOT TESTED on GameClient.exe**

```
# 실행 중인 클라이언트에 붙기
python tools/ftrace.py --attach GameClient.exe --name "^Chi" --strings
# 특정 함수 + 인자 4개, 백트레이스
python tools/ftrace.py --attach GameClient.exe --func 8c29b0:1 --backtrace
# 한 함수에서 정적으로 도달 가능한 함수 전체(깊이 2) 추적
python tools/ftrace.py --attach GameClient.exe --tree 8c45f0:2 --max 50
# import 추적 (파일/네트워크)
python tools/ftrace.py --attach GameClient.exe --import "ws2_32.dll!send:3" --import "ws2_32.dll!recv:3" --hexdump 64
```
- 로그: `analysis/trace/trace-*.jsonl` (ecx=this, args, 문자열, 반환값, 호출 함수, 백트레이스)
- 관측된 `호출자함수->피호출자` 간선은 `analysis/trace/edges.json`에 누적 → 가상 호출 관계 확보.
- VA는 ImageBase 0x400000 기준으로 자동 재배치.
- 주의: 한국 공식 클라이언트는 HackShield 존재 → 디버거/후킹 차단 가능. 태국 자료는 `nmcogame.dll.stub` 등이 있어 차이가 있을 수 있음 (UNKNOWN).

## 3. 기타
| 도구 | 용도 |
|---|---|
| tools/disasm.py | `dis/func/xref/str` 빠른 디스어셈블 |
| tools/pe_strings.py | 문자열 검색 (VA 표시) |
| tools/rtti.py | RTTI → vtable |
| tools/emu.py | Unicorn으로 exe 내부 함수 단독 실행 (재구현 검증) |

## 4. 지금까지 이름 붙인 함수 (tools/names.json)
Chi_Decrypt af38e0, Chi_Checksum af34f0, Chi_XorPad af33f0, Qlz_* af3000/af30a0/af2ac0, SContainer_Parse ae5af0,
Storage_Mount 484df0, ChiFs_OpenArchive affc10, ChiFs_Create afe600, ChiFroup_FromXml af67bd, ChiFs_ReadEntry b00070,
ChiFile_ctor afd620, ChiFile5_ctor afdad0, ChiFroup_FindFile afe470, StrHashTyped ae91e0,
NpcTable_LoadDttb 8c45f0, NpcRecord_Deserialize 8c29b0, DttbReader_ctor af30e0, Reader_ReadWString adc820
