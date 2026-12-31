# T3 아이템 코드 목록 대조 (2026-10-10)

입력: `EverPlanet-전체-아이템코드-20261008.txt` (T3 운영 측 배포 목록, 23,278개, 출처 표기 "서버의 data/client/db/ItemTable.json")
스크립트: 대조는 일회성 (scratchpad), 기준 = `analysis/dttb-csv/ItemTable.csv` (K) + `analysis/catalog/item-catalog.csv` (T1 기준 22,943)

## 결과
| 항목 | 결과 |
|---|---|
| ID 집합 | T3 = K ItemTable 완전 일치 (23,278 / 차이 0). K-only 335개 (T1 에 없음) 도 T3 에 포함 |
| 이름 차이 49 / 설명 차이 320 | 전부 앞뒤·연속 공백 정리 차이 (T3 가 trim) — 내용 차이 없음 |
| 아이템레벨 | = b44 (23,278/23,278) |
| 요구레벨 | = b38 (23,278/23,278) |
| 클래스코드 | = b45 item_class (23,278/23,278) |
| 캐시아이템 | = b23 isCashItem (3,345개) |
| 퀘스트아이템 | = b15 isShownAsQuestItem (1,853개) |

## 해석
- T3 서버 아이템 데이터 = K 클라 ItemTable 변환본 → **원작 서버 전용 데이터 없음**. T3 의 아이템 관련 동작(드롭·가격·상자 내용 등)은 K 클라 데이터 + T3 자체 판단.
- 새 정보는 필드 의미 라벨 1건: b38 = 요구 레벨, b44 = 아이템 레벨 (기존 카탈로그는 level_a/level_b, 의미 UNKNOWN).
  T3 라벨일 뿐이므로 LIKELY 로만 취급 — K 클라 장착 조건/툴팁 코드로 확정 필요.
- 지급 명령 `!give <코드> <개수>` = 우리 GameConsole 아이템 지급과 같은 용도. 목록 자체는 K 데이터로 이미 보유.
