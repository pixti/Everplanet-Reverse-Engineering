# Community Evidence — 커뮤니티 제보 등록과 검증 (2026-09-30)

데이터: `analysis/catalog/community-evidence.json`. 규칙: 모든 제보는 **COMMUNITY_REPORT** 로 시작하고, 파일·바이너리·캡처로 확인된 **부분만** STATIC_CONFIRMED / CAPTURE_CONFIRMED 로 올린다. 제보 수치는 Catalog 에 넣지 않는다.

| id | 제보 (요지) | 판정 | 근거 요약 |
|---|---|---|---|
| A | 장비 드랍 테이블이 chi 안에 있다 | **STATIC_CONFIRMED (범위 정정)** | pk_24460834.chi → GameConstDbLocal.lmb 의 WorldDropCountProbList / WorldItemDropTableList / NeGradeProb / LevelRange. 단 아이템 목록 표가 아니라 **개수·등급 확률 표** 이고, 후보 아이템은 ItemTable b21 isWorldDrop. potion/food 행도 포함 → `drop-table-analysis.md` |
| B | `Worlddropcount`, `Worlditemdrop` | **약칭으로 STATIC_CONFIRMED / 글자 그대로는 없음** | 정확한 문자열 0 건 (T1 exe, K 덤프, GameDb XML). 실제 이름 WorldDropCountProb(List), WorldItemDropTable(List)/Type/NeGradeProb |
| C | flags 0 dttb 는 암호화·체크섬 없이 압축만 | **본문에 대해 STATIC_CONFIRMED, 정정 2 건** | DTTB 143 개 (K 23 / T1 96 / T2 24) 모두 kind 0 · flags 0 · stored = raw · 체크섬 칸 0. 압축은 DTTB 안의 QuickLZ. 정정: ① T1 DTTB 52 개는 QuickLZ 비압축 저장 (0x2), ② flags 0 은 kind 0 전체 (ava·sx·van…) 의 성질. 헤더·인덱스·디렉터리는 여전히 암호화 → `docs/chi-format.md` §5-3 |
| D | chaselect 패킷·전투 구현이 오래 걸림, 공격 유형별로 클라/서버 담당이 다름 | **T1 CAPTURE_CONFIRMED 관측과 부합** (수고 서술은 검증 대상 아님) | PqChaSelect 48 B → PrChaSelect 3,879 B (512 필드, 대부분 UNKNOWN) + PdChaMoveServer. 근접 PuCharUseSkill_Dd = **클라가 대상·피해를 보냄**, 투사체 AreaEvent = **서버가 영역 생성·명중 판정** (localhost 무응답 시 투사체 안 보임). 그 밖의 공격 유형은 UNKNOWN |
| E | 일반 3.6 % 1 개 / 베테랑 100 % 2 개 / 두목 60 % 2 개 · 40 % 3 개 | **K 데이터와 정확히 일치 (STATIC_CONFIRMED, K 1842 한정)**, T1/T2 데이터와는 다름, 서버 동작 NOT_OBSERVED | K GameConstDbLocal n0 difficulty 0 = 0.036 / 1.0 (2 개) / 0.6·0.4 (2·3 개). T1 = 0.018 / 0.5·0.5 (0·1 개) / 0.8·0.2 (1·2 개). "두목" = 데이터의 chief (INFERENCE). Catalog 미반영 |

## 제보가 만든 새 사실 (제보 자체가 아니라 검증 결과)
- ItemTable **b21 = isWorldDrop** (STATIC_CONFIRMED, 레코드 오프셋 +0x46 을 DTTB 리더와 XML 로더가 공유). 같은 방법으로 b15–b27 13 개 불리언 이름 확정.
- DTTB 헤더 u32 = QuickLZ 블록 길이 (파일 길이 − 8), 해제 크기 아님.
- T1 Data 에 T1 전용 GameDb/@jp·@kr·@us DTTB 세트 (pk_3318347a / pk_4bd8da3a / pk_5d92567a, 2026-09-23) 존재 — 행 수는 @th 와 같고 내용은 대부분 다름. T1 클라이언트가 실제로 어느 로캘을 읽는지는 UNKNOWN (Catalog 는 @th 기준).
- 확률 척도: K 맵 스폰 'P' 분포 합 = 2^20 (9,612/9,814) → b31 rate 의 2^20 척도 근거 강화 (의미는 UNKNOWN 유지).
