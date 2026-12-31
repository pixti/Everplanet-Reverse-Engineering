# K vs T1 — 전체 메시지 클래스 역직렬화 비교 (2026-09-30, 정적)

도구: `python tools/k_message_compare.py` → `analysis/catalog/korean-client-message-compare.json`. K 실행·수정 없음.
대상: K = `GameClient_DP.exe` (K 빌드 1842 의 메모리 덤프, sha256 0f10b538…), T1 = 현재 `EverPlanet_Free_Server/GameClient.exe` (build 1828, sha256 7ce14cdb… — 2026-09-29 런처 패치 이후 파일, `t1-launcher-patch-timeline.md` 참조).

## 1. 방법 (해시가 같다는 것만으로 동일 처리하지 않음)
1. **각 exe 의 자체 클래스 등록 코드**에서 클래스를 찾음 — 정적 초기화 `push parent; push factory; push size; push arg; mov ecx,"<이름>"; mov edi,info; call Register`. T1 Register 0xae8680, K Register 0xae9320 (명령어 서명으로 유일 탐색). 메시지 클래스에는 RTTI 가 없음 (두 exe 모두 `.?AV` 150 개, 메시지 0 개 — 첫 시도에서 확인).
2. 팩토리 → 생성자 → 마지막 vtable 저장 → **read = vtable+0xC, write = vtable+0x14**. T1 에서 이 정적 경로가 카탈로그 (proto-catalog, 에뮬레이션) 의 vtable 과 **859/862 일치** (3 개는 T1 에서도 정적으로 못 찾음).
3. read·write 함수를 명령어 단위 (주소 상수는 'A' 로 정규화) 로 비교하고, 같은 위치의 직접 호출 대상을 **깊이 2** 까지 쌍으로 비교.
4. 함수 경계: `ret`, 먼 `jmp` (꼬리 호출 — 대상도 비교), `ret/jmp` 뒤의 `push ebp`·`int3` 에서 끝. 점프 테이블 분기 (`jmp dword ptr [reg*4+표]`) 뒤 case 본문은 따라가지 않음 → **부분 비교**로 표시.
정확도 이력: 처음 실행은 경계 판정 오류로 거짓 DIFFERENT 가 나왔고 (C 런타임 `operator delete`·`memmove` 등 같은 함수를 다음 함수까지 읽음), 위 4 의 규칙으로 고친 뒤 재실행. 남은 차이는 0.

## 2. 결과 (862 클래스)
| 분류 | 수 | 내용 |
|---|---|---|
| **CONFIRMED_SAME** | **859** | read·write 함수와 깊이 2 까지의 피호출 함수가 명령어 동일, 객체 크기 859/859 동일, 주소는 전부 다름 (same_address 0). 이 중 18 개는 점프 테이블 뒤를 비교하지 않은 **부분 비교** |
| DIFFERENT | 0 | |
| K_ONLY | 0 | 등록 클래스 1,378 = 1,378, K 에만 등록된 클래스 없음 |
| T1_ONLY | 0 | T1 에만 등록된 클래스 없음 |
| UNKNOWN | 3 | PdDunFightResult, PhysicsProperty, PqGuildSearch — 팩토리에서 vtable 을 정적으로 못 찾음 (T1 에서도 같은 3 개 실패 → 도구 한계) |
접두사별 CONFIRMED_SAME: Pd 242 · Pq 184 · Pr 182 · Pu 151 · Pi 85 · Pc 11 · Pt 2 · Pa 1 · Po 1.
부분 비교 18: PdChaEsNotify, PdFeJumpUpNotify, PdFeReturnUserNotify, PdFunEventInit, PdFunEventParamChanged, PdNewUserEvent, PdNotifyDungeonRank, PdRoomScore, PdTitleExpired, PdVehicleExpired, PiAttrCapsule, PqCsItemSwapWithEp, PqEnhanceMonsterCard, PqPetFeedItemSet, PqPlanetFurniBatchRecall, PqPostSend, PuChaEsNotify, PuCharUseSkill_Heal (대부분 C 런타임 memmove 안의 점프 테이블).

**해시**: 862/862 에서 카탈로그 해시 = 이름으로 계산한 해시 (`h*0x1003f+ch`). K·T1 등록 이름 집합이 같으므로 해시도 같음 — 단 이 판정은 1 의 등록 코드와 3 의 함수 비교가 근거이고 해시 자체가 근거가 아님.
**필드 구조**: read 함수가 깊이 2 까지 같으므로 T1 카탈로그의 필드 골격 (proto-catalog skeleton, net-message-schema) 이 K 에도 그대로 적용됨 — 859 클래스 CONFIRMED (정적). 깊이 3 이하 공통 리더 (ReadWString, ReadVarInt, StatArchive 리더 등) 는 이 도구가 따로 비교하지 않음 (StatArchive 리더 0x975ab0 등은 T1 29 개 비교 때 포함된 하위 경로에서 같음).

## 3. 기존 29/29 결과와의 관계
모순 없음. 이전 29 개 (서명 검색) 가 찾은 K 주소가 이번 등록 경로의 K read 주소와 같음 — 예: PqLogin 0x636d70, PrLogin 0x636e60, PrChaSelect 0x637690, PdChaMoveZone 0x6107b0, PcFirstMessage 0x636c20, PdNpcAppear 0x612a80. (PrWorldList 는 이전에 내부 함수 0x638940 을, 이번엔 래퍼 0x6373c0 을 비교 — 둘 다 동일.)

## 4. 결론
K 1842 와 T1 1828 은 **메시지 클래스 집합·해시·역직렬화/직렬화 코드가 859/862 동일** (정적). 패킷 구조 면에서 K 를 위한 별도 해석기는 필요 없다고 판단할 근거가 있다. 단 이것은 **클라이언트가 같은 바이트를 같은 방식으로 읽고 쓴다**는 뜻일 뿐, K 서버가 보낸 응답 순서·값이 T1 과 같다는 뜻은 아니다 (K 캡처 없음, NOT_OBSERVED).

## 5. 기준점 반영 (2026-09-30)
사용자가 이 결과를 현재 분석 기준점으로 인정 → `analysis/catalog/catalog-baseline-v2.json` 의 `k_t1_static_reference` 에 JSON sha256 과 함께 기록 (v1 baseline 은 그대로).
