# EverPlanet Reverse Engineering

서비스가 끝난 한국 MMORPG **에버플래닛(EverPlanet)** 의 클라이언트를 분석하고, 원본 한국 클라이언트가 접속하는 로컬 싱글 서버를 Java 로 다시 구현하는 개인 보존 · 학습 프로젝트입니다.

> **게임 파일은 들어 있지 않습니다.** 클라이언트, 추출한 게임 데이터, 패킷 캡처는 저장소에 없으며 제공하지도 않습니다.
> 에버플래닛의 모든 권리는 원 권리자에게 있습니다. 이 프로젝트는 권리자와 무관하고, 공개 서버 운영을 목적으로 하지 않습니다.

## 지금 되는 것
로그인부터 맵 이동, 전투, 스킬, 퀘스트, NPC 대화, 던전, 마이플래닛, 펫까지 싱글 플레이의 상당 부분이 동작합니다. 화면으로 확인한 것과 자동 테스트만 통과한 것을 구분해서 기록합니다. → [docs/STATUS.md](docs/STATUS.md)

## 저장소 구성
| 위치 | 내용 |
|---|---|
| `main` 브랜치 | 분석 보고서, 분석 도구(Python), 문서 |
| [`server` 브랜치](../../tree/server) | Java 21 서버 |

```
docs/        현재 상태, 원칙, 구현 기록       ← 여기서 시작: docs/README.md
analysis/    분석 보고서 (프로토콜, 데이터 포맷, 충돌, 전투 …)
tools/       디스어셈블 · 에뮬레이션 · 캡처 · 카탈로그 도구, 클라이언트 실행용 shim 소스
automation/  무인 구현 · 검증 파이프라인
```

## 읽을 만한 것
- [네트워크 프로토콜](analysis/reports/net-protocol.md) · [메시지 스키마 862종](analysis/reports/net-message-schema.md)
- [게임 데이터 테이블(DTTB) 포맷](analysis/reports/dttb-schema.md) · [패키지(CHI) 포맷](docs/chi-format.md)
- [구조물 충돌 역추적](analysis/reports/collision-analysis.md)
- [구현 기록: 기능마다 근거와 추측](docs/java-server/WORK.md)
