# Catalog 출처 (provenance) — locale / 빌드 / K 관계 (2026-09-30)

기록 위치: `analysis/catalog/catalog-baseline-v3.json` (`provenance`, `carried_from_v2.sources`), 각 `*-field-definitions.json` 의 `_provenance` (item, monster, world-drop).

## 1. 현재 Catalog 의 소스
| 구분 | 내용 |
|---|---|
| **SOURCE** | **T1 Thai GameDb** — `EverPlanet_Free_Server/Data/pk_24460834.chi` → `GameDb/@th` (`extracted/T1/GameDb/@th`, 2026-09-29 02:07 추출). 2026-09-29 22:43 런처 패치는 이 아카이브의 BuffTable 1018502 b5 만 바꿈 → 그 외 소스는 현재 T1 과 동일 |
| 비교용 | T2 Thai GameDb (`GameDb/@th`) — T1 = T2 확인용 |
| **AVAILABLE BUT UNUSED** | T1 전용 `GameDb/@jp` (pk_3318347a.chi), `GameDb/@kr` (pk_4bd8da3a.chi), `GameDb/@us` (pk_5d92567a.chi), 2026-09-23. DTTB 행 수는 @th 와 같고 내용은 대부분 다름 (GameConstDbLocal 은 네 로캘 동일). T1 클라이언트가 실제로 어느 로캘을 읽는지 = UNKNOWN |
| 참고 전용 | K (build 1842) — Korean 이름 참고, 존재 비교만 |

**현재 Catalog 는 한국 서비스 데이터가 아니다.** T1 의 `@kr` 로캘 파일이 존재한다는 사실과, 그것이 한국 서비스 당시 원본과 같다는 주장은 별개이며 후자는 확인되지 않았다.

## 2. K 와 한국 서비스 데이터의 관계
K 에 대해 확인된 것 (STATIC): 더 새로운 빌드 1842 (T1/T2 = 1828), Nexon 로그인 / HShield 5.6 환경, 한국 locale 데이터 (@kr GameDb, 한국어 이름), T1 보다 많은 행 (Item 23,278 / NPC 1,164 / Quest 2,349 / Monster 1,711 / Skill 4,489 / Map 455 — T1 은 각각 22,943 / 1,154 / 2,337 / 1,668 / 4,415 / 452), K 에만 있는 Data 파일.
해석 규칙: 이 차이를 "한국 서비스판의 추가 콘텐츠" 로 해석하지 않는다 (빌드·서비스 시점이 다름). **K-only = K 에서만 존재가 확인된 데이터** 까지만 표현한다. K 값은 T1/T2 Catalog 에 합치지 않는다.

## 3. 빌드 / exe 기준
- T1 exe 두 버전: 62e567f8 (T1-1, T1-2, 초기 localhost, proto-catalog) / 7ce14cdb (T1-3, T1-4, 이후 localhost, 모든 Catalog 디코드, K 비교). 코드 차이 목록 UNKNOWN (옛 exe 사본 없음), 메시지·디코더 주소는 둘 다에서 유효.
- ItemTable b15–b27 이름 확인에 쓴 exe = 7ce14cdb (`item-flag-name-evidence.json`).
