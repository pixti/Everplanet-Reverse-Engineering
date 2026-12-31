# EverPlanet Preservation / Restoration --- WORK

> 이 문서는 EverPlanet 보존·복원 프로젝트의 **현재 작업 상태와 조사 진행
> 상황**을 기록한다.
>
> `README.md`가 프로젝트의 변하지 않는 원칙과 전체 방향을 정의한다면,\
> `WORK.md`는 **현재 무엇을 조사하고 있는지, 무엇을 확인했는지, 무엇을
> 다음에 할 것인지**를 기록한다.
>
> 이 문서는 AI가 프로젝트를 이어서 작업할 때 현재 상태를 빠르게 파악하기
> 위한 작업 로그이기도 하다.

------------------------------------------------------------------------

## 1. 현재 작업 상태

### Project Status

-   **Project:** EverPlanet Preservation / Restoration
-   **Environment:** Windows / 개인 PC
-   **Current Phase:** PHASE 1 --- 원본 보존 및 파일 구조 조사
-   **Current Sub-Phase:** 1-2. 세 가지 클라이언트/데이터 세트 분리 및
    비교 준비
-   **Implementation Status:** 아직 본격적인 서버 구현을 시작하지 않음
-   **Primary Goal:** 원본 게임의 데이터와 클라이언트 구조를 최대한
    보존·분석하여 개인 PC에서 재현 가능한 환경을 만드는 것
-   **Current Priority:** 실행보다 **분석과 사실 확인**

### 현재 판단

현재는 다음과 같은 순서로 진행한다.

``` text
파일 보존
    ↓
파일 구조 조사
    ↓
세 가지 소스 세트 분리
    ↓
파일 해시 / 크기 / 메타데이터 비교
    ↓
클라이언트 구조 분석
    ↓
Data / 패키지 구조 분석
    ↓
게임 데이터 추출 및 해석
    ↓
클라이언트-서버 의존성 분석
    ↓
필요한 부분만 최소한으로 재현
```

**현재 단계에서 서버를 먼저 만들지 않는다.**

------------------------------------------------------------------------

# 2. 작업 원칙

## 2.1 원본 파일 보호

다음 세트는 가능한 한 원본 그대로 보존한다.

1.  기존 공식 한국 클라이언트
2.  커뮤니티에서 배포된 `GameClient_DP.exe`
3.  태국 프리서버 클라이언트/데이터

원본 파일에 직접 수정, 패치, 덮어쓰기, 실행 결과에 따른 자동 변경을
가급적 발생시키지 않는다.

분석이나 수정이 필요한 경우 다음 중 하나를 사용한다.

``` text
원본
↓
복사본
↓
분석 / 수정 / 패치
```

또는

``` text
원본
├─ analysis/
├─ extracted/
└─ working-copy/
```

------------------------------------------------------------------------

## 2.2 세 가지 소스 세트를 혼합하지 않는다

현재 프로젝트에는 성격이 다른 세 가지 자료가 있다.

### A. 기존 공식 한국 클라이언트

위치:

``` text
F:\dev\EverPlanet
```

주요 파일:

``` text
Data\
Download\
HShield\
bvid32.dll
d3dx9_31.dll
dbghelp.dll
fmod_event.dll
fmodex.dll
GameClient.bmp
GameClient.exe
GameClient.pin
Gsxs.dat
nmcogame.dll
Poll.exe
wt.game_seed_info
wt.games.run.cfg
WtPlay.exe
```

------------------------------------------------------------------------

### B. 커뮤니티 배포 `GameClient_DP.exe`

위치:

``` text
F:\dev\EverPlanet\GameClient_DP.exe
```

현재 알려진 정보:

-   파일명: `GameClient_DP.exe`
-   커뮤니티에서 "에버플래닛 언패킹 클라"로 소개된 자료
-   게시물에서는 `.chi`, `.pk` 등의 보호/암호화 및 스크립트 패킹과
    관련된 설명이 있음
-   실제 내부 구조와 역할은 아직 직접 검증하지 않음

따라서 현재 상태는:

``` text
LIKELY / UNKNOWN
```

이다.

`GameClient_DP.exe`를 이름만 보고 다음과 같이 확정하지 않는다.

``` text
"언패킹된 클라이언트가 확실하다"
"모든 Data가 복호화되어 있다"
"서버 연결이 제거되어 있다"
"실행 가능한 완전한 개발용 클라이언트다"
```

실제 PE 분석과 실행/정적 분석을 통해 확인한다.

------------------------------------------------------------------------

### C. 태국 프리서버 클라이언트 / 데이터

위치:

``` text
F:\dev\EverPlanet\EverPlanet_Free_Server
```

주요 구조:

``` text
assets\
Data\
Profile\

17395724.dat
17428497.dat
17428498.dat

bvid32.dll
d3dx9_31.dll
dbghelp.dll
EverPlanet.ico
fmod_event.dll
fmodex.dll

GameClient.bmp
GameClient.exe
GameClient.pin
GameClient.pin.bak
GameClient2.bmp

nmcogame.dll
nmcogame.dll.stub
nmconew.dll

patch.applied.json
patch.run.lock
patch.transaction.lock

PlayEverPlanet.exe
profile.xml
```

이 세트 역시 "서버 파일" 또는 "개조 클라이언트"라고 파일명만으로
단정하지 않는다.

실제 파일 역할을 분석하여 분류한다.

------------------------------------------------------------------------

# 3. 현재 파일 구조

현재 예상 구조:

``` text
F:\dev\EverPlanet\
│
├─ README.md
├─ WORK.md
│
├─ Data\
├─ Download\
├─ HShield\
│
├─ GameClient.exe
├─ GameClient.pin
├─ GameClient.bmp
│
├─ Gsxs.dat
├─ Poll.exe
├─ WtPlay.exe
├─ wt.game_seed_info
├─ wt.games.run.cfg
│
├─ bvid32.dll
├─ d3dx9_31.dll
├─ dbghelp.dll
├─ fmod_event.dll
├─ fmodex.dll
├─ nmcogame.dll
│
├─ GameClient_DP.exe
│
└─ EverPlanet_Free_Server\
    ├─ assets\
    ├─ Data\
    ├─ Profile\
    ├─ *.dat
    ├─ GameClient.exe
    ├─ GameClient.pin
    ├─ GameClient.pin.bak
    ├─ nmcogame.dll
    ├─ nmcogame.dll.stub
    ├─ nmconew.dll
    ├─ PlayEverPlanet.exe
    ├─ profile.xml
    └─ patch 관련 파일
```

------------------------------------------------------------------------

# 4. 사실 / 가설 관리

모든 조사 결과는 다음 상태 중 하나를 사용한다.

  상태          의미
  ------------- -------------------------------------------
  `CONFIRMED`   직접 확인된 사실
  `LIKELY`      근거가 충분하지만 추가 검증이 필요한 판단
  `SUSPECTED`   가능성이 있으나 근거가 부족함
  `UNKNOWN`     아직 확인하지 못함
  `DISPROVEN`   조사 결과 기존 가설이 틀린 것으로 확인됨

예:

``` text
[CONFIRMED]
GameClient.exe는 PE executable 파일이다.

[LIKELY]
GameClient.pin은 클라이언트 실행 과정과 관련된 설정/식별 데이터일 가능성이 있다.

[UNKNOWN]
GameClient.pin이 서버 주소를 직접 포함하는지 확인되지 않았다.

[DISPROVEN]
".pk 파일은 모두 동일한 형식이다."라는 가설이 틀렸다.
```

------------------------------------------------------------------------

# 5. 현재까지 확인된 내용

## 5.1 프로젝트에 세 종류의 클라이언트/자료가 존재함

### 상태

`CONFIRMED`

현재 프로젝트에는 다음 세 자료가 존재한다.

``` text
1. 기존 공식 한국 클라이언트
2. GameClient_DP.exe
3. 태국 프리서버 클라이언트/데이터
```

------------------------------------------------------------------------

## 5.2 공식 한국 클라이언트에 Data 디렉터리가 존재함

### 상태

`CONFIRMED`

``` text
F:\dev\EverPlanet\Data\
```

가 존재한다.

다음 조사 대상 중 하나다.

``` text
맵
NPC
퀘스트
대사
몬스터
아이템
UI
텍스처
사운드
스크립트
기타 게임 데이터
```

실제 파일 형식과 역할은 아직 전부 확인되지 않았다.

------------------------------------------------------------------------

## 5.3 태국 자료에는 별도의 Data / assets / Profile 구조가 존재함

### 상태

`CONFIRMED`

``` text
EverPlanet_Free_Server\
├─ assets\
├─ Data\
└─ Profile\
```

가 존재한다.

한국 공식 클라이언트의 `Data`와 동일한 구조라고 가정하지 않는다.

------------------------------------------------------------------------

## 5.4 `GameClient.pin`이 양쪽 클라이언트에 존재함

### 상태

`CONFIRMED`

공식 클라이언트:

``` text
F:\dev\EverPlanet\GameClient.pin
```

태국 자료:

``` text
F:\dev\EverPlanet\EverPlanet_Free_Server\GameClient.pin
```

또한 태국 자료에는:

``` text
GameClient.pin.bak
```

도 존재한다.

따라서 다음 비교가 중요하다.

``` text
한국 GameClient.pin
        vs
태국 GameClient.pin
        vs
태국 GameClient.pin.bak
```

비교 항목:

-   파일 크기
-   해시
-   문자열
-   엔트로피
-   바이트 구조
-   동일/상이한 영역
-   IP / hostname / port 후보
-   암호화 또는 압축 여부
-   버전 식별 정보

------------------------------------------------------------------------

## 5.5 `GameClient.exe`가 양쪽 자료에 존재함

### 상태

`CONFIRMED`

비교 대상:

``` text
F:\dev\EverPlanet\GameClient.exe

F:\dev\EverPlanet\EverPlanet_Free_Server\GameClient.exe

F:\dev\EverPlanet\GameClient_DP.exe
```

이 세 파일을 직접 비교해야 한다.

단순히 파일명이 같다는 이유로 동일 프로그램이라고 판단하지 않는다.

------------------------------------------------------------------------

# 6. 현재 미확인 사항

다음 항목은 아직 답을 확정하지 않는다.

## 6.1 `GameClient_DP.exe`의 실제 역할

``` text
UNKNOWN
```

확인할 것:

-   PE 헤더
-   32-bit / 64-bit
-   컴파일러 정보
-   섹션 구조
-   Import / Export
-   문자열
-   참조 DLL
-   패커/보호기 흔적
-   UPX 등의 일반적인 패커 여부
-   커스텀 패커 여부
-   `.chi`, `.pk` 관련 문자열/함수
-   기존 `GameClient.exe`와 코드/리소스 유사성
-   실행 시 생성 파일
-   실행 시 접근하는 Data 파일
-   네트워크 접근 여부

------------------------------------------------------------------------

## 6.2 `.pk` 파일의 실제 포맷

``` text
UNKNOWN
```

현재 목표:

``` text
파일 헤더 확인
↓
매직 바이트 확인
↓
파일 구조 추정
↓
압축 여부 확인
↓
암호화 여부 확인
↓
인덱스/테이블 존재 여부 확인
↓
내부 파일 추출 가능성 검증
```

------------------------------------------------------------------------

## 6.3 `.chi` 파일의 실제 포맷

``` text
UNKNOWN
```

`.pk`와 동일한 계열인지도 아직 모른다.

------------------------------------------------------------------------

## 6.4 `.pin` 파일의 역할

``` text
UNKNOWN
```

특히 다음 가설을 검증한다.

``` text
GameClient.pin
    ↓
서버 주소 / 포트 / 실행 설정 / 버전 / 인증 정보 / 기타 설정
```

단, "`pin = 서버 IP`"라는 가설을 사실로 취급하지 않는다.

------------------------------------------------------------------------

## 6.5 태국 클라이언트의 서버 연결 방식

``` text
UNKNOWN
```

확인 대상:

``` text
PlayEverPlanet.exe
GameClient.exe
GameClient.pin
profile.xml
nmcogame.dll
nmconew.dll
```

필요한 경우 네트워크 연결 관찰을 수행한다.

------------------------------------------------------------------------

# 7. 다음 작업 --- 우선순위

현재 가장 먼저 수행할 작업은 **실행 가능한 최소 서버 제작이 아니라 파일
비교와 구조 분석**이다.

## Priority 1 --- 전체 파일 목록 수집

각 세트에 대해 다음 정보를 수집한다.

``` text
relative path
file name
extension
size
SHA-256
creation time
modified time
```

가능하면 다음도 기록한다.

``` text
PE 여부
파일 형식
문자열 존재 여부
```

결과 파일 예:

``` text
analysis/file-inventory.csv
```

------------------------------------------------------------------------

## Priority 2 --- 핵심 파일 3종 비교

가장 먼저 다음을 비교한다.

``` text
GameClient.exe
GameClient_DP.exe
GameClient.pin
```

특히 `GameClient.exe`는:

``` text
한국 공식
vs
태국
```

비교한다.

------------------------------------------------------------------------

## Priority 3 --- Data 디렉터리 비교

다음 두 디렉터리를 비교한다.

``` text
F:\dev\EverPlanet\Data\
F:\dev\EverPlanet\EverPlanet_Free_Server\Data\
```

비교 항목:

``` text
파일 개수
폴더 구조
확장자 분포
동일 파일
변경 파일
추가 파일
삭제 파일
파일 크기
SHA-256
```

목표:

``` text
한국 공식 Data
        ↓
태국 Data
        ↓
공통 데이터
        ↓
태국 전용 데이터
        ↓
한국 전용 데이터
```

------------------------------------------------------------------------

## Priority 4 --- `.pk` / `.chi` 샘플 조사

전체를 한 번에 분석하지 않는다.

먼저 작은 파일 몇 개를 선택한다.

분석:

``` text
xxd / hex viewer
strings
file type detection
entropy
header inspection
```

그 결과를 기반으로 포맷 분석 방향을 정한다.

------------------------------------------------------------------------

## Priority 5 --- PE 정적 분석

대상:

``` text
GameClient.exe
GameClient_DP.exe
태국 GameClient.exe
PlayEverPlanet.exe
Poll.exe
WtPlay.exe
```

확인:

``` text
PE32 / PE32+
Subsystem
Entry Point
Image Base
Sections
Imports
Exports
Resources
Version Info
Embedded strings
DLL dependencies
```

------------------------------------------------------------------------

# 8. 권장 분석 디렉터리

원본 디렉터리를 복잡하게 만들지 않기 위해 분석 결과는 별도 디렉터리에
둔다.

권장 구조:

``` text
F:\dev\EverPlanet\
│
├─ README.md
├─ WORK.md
│
├─ Data\
├─ Download\
├─ HShield\
├─ EverPlanet_Free_Server\
├─ GameClient_DP.exe
│
└─ analysis\
    ├─ inventory\
    ├─ hashes\
    ├─ pe\
    ├─ packages\
    ├─ strings\
    ├─ comparisons\
    ├─ extracted\
    ├─ notes\
    └─ reports\
```

예:

``` text
analysis\
├─ inventory\
│   ├─ official.txt
│   ├─ thai.txt
│   └─ comparison.csv
│
├─ hashes\
│   ├─ official.sha256
│   └─ thai.sha256
│
├─ pe\
│   ├─ GameClient_official.txt
│   ├─ GameClient_thai.txt
│   ├─ GameClient_DP.txt
│   └─ PlayEverPlanet.txt
│
├─ packages\
│   ├─ pk\
│   └─ chi\
│
├─ comparisons\
│   ├─ GameClient.exe.txt
│   ├─ GameClient.pin.txt
│   └─ Data\
│
└─ reports\
    └─ phase1-report.md
```

------------------------------------------------------------------------

# 9. 파일 해시 정책

원본 파일 비교에는 SHA-256을 우선 사용한다.

예:

``` powershell
Get-FileHash "F:\dev\EverPlanet\GameClient.exe" -Algorithm SHA256
```

두 파일이 동일한지 확인할 때:

``` text
파일명 동일
≠
파일 동일
```

이다.

다음 조건을 만족할 때 동일 파일로 판단한다.

``` text
SHA-256 동일
```

파일 크기가 같더라도 동일하다고 판단하지 않는다.

------------------------------------------------------------------------

# 10. 파일 비교 규칙

두 세트에서 다음과 같이 파일이 존재한다고 가정한다.

``` text
Official\Data\abc.pk
Thai\Data\abc.pk
```

다음 순서로 비교한다.

``` text
1. 존재 여부
2. 파일 크기
3. SHA-256
4. 바이너리 비교
5. 내부 구조 비교
```

결과:

``` text
SAME
MODIFIED
OFFICIAL_ONLY
THAI_ONLY
UNKNOWN
```

------------------------------------------------------------------------

# 11. PE 분석 규칙

PE 파일을 분석할 때 최소한 다음 정보를 기록한다.

``` text
File
SHA-256
File Size
Architecture
Subsystem
Entry Point
Image Base
Section Count
Section Names
Import DLLs
Export Names
Resource Types
Version Information
Interesting Strings
```

예:

``` markdown
## GameClient.exe

Status: CONFIRMED

SHA-256:
...

Architecture:
...

Imports:
- kernel32.dll
- user32.dll
- ...

Interesting strings:
- ...
```

------------------------------------------------------------------------

# 12. 문자열 분석

문자열만으로 의미를 확정하지 않는다.

예를 들어:

``` text
192.168.0.10
example.com
GameServer
LoginServer
127.0.0.1
```

이러한 문자열이 발견되더라도 즉시:

``` text
"이것이 실제 서버 주소다"
```

라고 결론내리지 않는다.

확인해야 한다.

``` text
문자열 참조 위치
↓
어떤 함수에서 사용되는가
↓
어떤 조건에서 읽히는가
↓
실제 네트워크 연결에 사용되는가
```

------------------------------------------------------------------------

# 13. 네트워크 분석 계획

필요한 시점에만 진행한다.

목표:

``` text
클라이언트
    ↓
어떤 프로세스가
    ↓
어떤 주소와 포트로
    ↓
어떤 시점에
    ↓
어떤 연결을 시도하는가
```

확인 대상:

``` text
GameClient.exe
GameClient_DP.exe
PlayEverPlanet.exe
WtPlay.exe
Poll.exe
```

관찰 항목:

``` text
DNS
TCP
UDP
IP
Port
Connection timing
Connection failure behavior
```

단순히 네트워크 패킷이 존재한다는 이유로 프로토콜 구조를 추측하지
않는다.

------------------------------------------------------------------------

# 14. 게임 데이터 분석 계획

최종적으로 확인하고 싶은 데이터:

``` text
Map
NPC
Quest
Dialogue
Monster
Item
Skill
Character
UI
Texture
Sound
Effect
Script
Localization
```

특히 사용자 목표와 직접 연결되는 우선순위:

``` text
1. Map
2. NPC
3. Quest
4. Dialogue
5. Monster
6. Item
7. Client resource
```

------------------------------------------------------------------------

# 15. 맵 데이터 분석

목표:

``` text
맵 ID
맵 이름
맵 파일
맵 크기
타일
충돌
NPC 위치
몬스터 스폰
포탈
출구
배경
오브젝트
```

가능하면 다음 관계를 찾는다.

``` text
Map ID
  ├─ NPC
  ├─ Monster
  ├─ Quest
  ├─ Portal
  └─ Resource
```

이 관계가 확인되면 향후 개인용 맵 재현에 사용할 수 있다.

------------------------------------------------------------------------

# 16. NPC / 퀘스트 / 대사 분석

목표 데이터 모델 예:

``` text
NPC
├─ ID
├─ Name
├─ Map
├─ Position
└─ Dialogue

Quest
├─ ID
├─ Name
├─ Start NPC
├─ Conditions
├─ Objectives
├─ Rewards
└─ Dialogue
```

단, 실제 데이터 구조를 발견하기 전까지 위 구조를 실제 원본 포맷이라고
가정하지 않는다.

이는 **분석용 개념 모델**이다.

------------------------------------------------------------------------

# 17. 클라이언트 분석 우선순위

다음 순서로 분석한다.

``` text
1. GameClient.exe
2. GameClient_DP.exe
3. 태국 GameClient.exe
4. PlayEverPlanet.exe
5. nmcogame.dll
6. nmconew.dll
7. 기타 DLL
```

이유:

`GameClient.exe`가 실제 게임 로직과 데이터 로딩을 담당할 가능성이 높기
때문이다.

하지만 "가능성이 높다"는 판단이며 실제 역할은 분석으로 확인한다.

------------------------------------------------------------------------

# 18. DLL 분석

현재 확인된 주요 DLL:

``` text
bvid32.dll
d3dx9_31.dll
dbghelp.dll
fmod_event.dll
fmodex.dll
nmcogame.dll
nmconew.dll
```

우선순위:

### 낮은 우선순위

``` text
d3dx9_31.dll
fmod_event.dll
fmodex.dll
```

이들은 일반적인 그래픽/오디오 관련 라이브러리일 가능성이 있으므로 먼저
게임 전용 DLL을 분석한다.

### 높은 우선순위

``` text
nmcogame.dll
nmconew.dll
```

실제 게임과 네트워크/클라이언트 기능에 관여하는지 확인한다.

------------------------------------------------------------------------

# 19. 태국 자료의 패치 파일 분석

다음 파일을 조사한다.

``` text
patch.applied.json
patch.run.lock
patch.transaction.lock
```

특히:

``` text
patch.applied.json
```

의 내용을 먼저 확인한다.

목표:

``` text
어떤 파일이 변경되었는가
어떤 패치가 적용되었는가
원본/수정 파일 관계가 있는가
버전 정보가 있는가
```

`lock` 파일은 파일 생성 목적과 실행 시점을 확인한다.

------------------------------------------------------------------------

# 20. Profile 분석

대상:

``` text
EverPlanet_Free_Server\Profile\
EverPlanet_Free_Server\profile.xml
```

확인:

``` text
계정
서버
설정
런처
업데이트
언어
게임 버전
경로
네트워크
```

XML이라면 먼저 사람이 읽을 수 있는 형태로 분석한다.

------------------------------------------------------------------------

# 21. `*.dat` 파일 분석

현재 확인된 파일:

``` text
17395724.dat
17428497.dat
17428498.dat
```

먼저 다음을 기록한다.

``` text
size
SHA-256
header
strings
entropy
binary structure
```

파일명만으로 역할을 추측하지 않는다.

------------------------------------------------------------------------

# 22. 분석 결과 기록 형식

각 조사 결과는 다음 형식을 권장한다.

``` markdown
# [분석 대상]

Date:
Status:

## 대상

경로:

## 확인 내용

- ...

## 관찰

- ...

## 가설

- ...

## 근거

- ...

## 미확인

- ...

## 다음 조사

- ...
```

------------------------------------------------------------------------

# 23. 중요한 발견 기록

새로운 사실이 발견되면 단순히 WORK.md에만 적지 않는다.

장기적으로 유지할 가치가 있는 정보는 별도 문서로 이동한다.

예:

``` text
docs/
├─ file-analysis.md
├─ package-format.md
├─ client-analysis.md
├─ server-analysis.md
└─ game-data.md
```

`WORK.md`에는 요약만 남긴다.

예:

``` text
[2026-09-27]
GameClient.pin 비교 결과:
공식/태국 파일의 크기가 다름.
상세 결과 → docs/client-analysis.md
```

------------------------------------------------------------------------

# 24. AI 작업 규칙

Claude Code 등의 AI가 이 프로젝트를 작업할 때 다음 원칙을 적용한다.

## 24.1 먼저 조사하고 나중에 수정한다

금지:

``` text
파일 구조 확인 없이 코드 작성
```

권장:

``` text
파일 확인
↓
구조 분석
↓
가설 작성
↓
검증
↓
문서화
↓
구현
```

------------------------------------------------------------------------

## 24.2 모르는 것은 모른다고 기록한다

예:

``` text
UNKNOWN
```

을 유지한다.

AI가 일반적인 게임 구조를 근거로 추측하여 원본 구조처럼 작성하지 않는다.

------------------------------------------------------------------------

## 24.3 기존 파일을 함부로 삭제하지 않는다

특히:

``` text
GameClient.exe
GameClient.pin
*.pk
*.chi
*.dat
*.dll
```

은 분석 전 삭제하거나 덮어쓰지 않는다.

------------------------------------------------------------------------

## 24.4 분석 도구를 먼저 사용한다

필요에 따라:

``` text
PowerShell
Python
7-Zip
Hex Editor
strings
PE 분석 도구
Dependency 분석 도구
Wireshark
```

등을 사용할 수 있다.

단, 도구 사용 자체보다 **분석 결과를 재현 가능하게 기록하는 것**이
중요하다.

------------------------------------------------------------------------

# 25. 현재 작업 체크리스트

## PHASE 0 --- 프로젝트 초기화

-   [x] 원본 자료 확보
-   [x] 프로젝트 디렉터리 확인
-   [x] 세 가지 자료 세트 확인
-   [x] README.md 작성
-   [x] WORK.md 작성

------------------------------------------------------------------------

## PHASE 1 --- 원본 보존 및 구조 조사

### 1-1. 파일 목록

-   [ ] 공식 클라이언트 전체 파일 목록
-   [ ] 태국 자료 전체 파일 목록
-   [ ] `GameClient_DP.exe` 정보 기록
-   [ ] 파일 크기 기록
-   [ ] SHA-256 기록

### 1-2. 세트 비교

-   [ ] 공식 vs 태국 파일 목록 비교
-   [ ] 동일 파일명 비교
-   [ ] 동일 해시 파일 확인
-   [ ] 변경 파일 확인
-   [ ] 공식 전용 파일 확인
-   [ ] 태국 전용 파일 확인

### 1-3. 핵심 파일

-   [ ] 공식 `GameClient.exe`
-   [ ] 태국 `GameClient.exe`
-   [ ] `GameClient_DP.exe`
-   [ ] 공식 `GameClient.pin`
-   [ ] 태국 `GameClient.pin`
-   [ ] 태국 `GameClient.pin.bak`

------------------------------------------------------------------------

# 26. PHASE 2 --- 클라이언트 분석

-   [ ] PE 헤더 분석
-   [ ] Section 분석
-   [ ] Import 분석
-   [ ] Resource 분석
-   [ ] String 분석
-   [ ] DLL 의존성 분석
-   [ ] `GameClient.exe` 비교
-   [ ] `GameClient_DP.exe` 분석
-   [ ] `PlayEverPlanet.exe` 분석
-   [ ] `nmcogame.dll` 분석
-   [ ] `nmconew.dll` 분석

------------------------------------------------------------------------

# 27. PHASE 3 --- 패키지 포맷 분석

-   [ ] `.pk` 샘플 선정
-   [ ] `.pk` 헤더 분석
-   [ ] `.pk` 압축 여부 분석
-   [ ] `.pk` 암호화 여부 분석
-   [ ] `.pk` 내부 구조 추정
-   [ ] `.chi` 샘플 선정
-   [ ] `.chi` 헤더 분석
-   [ ] `.chi` 내부 구조 추정
-   [ ] 추출 가능성 검증

------------------------------------------------------------------------

# 28. PHASE 4 --- 게임 데이터 분석

-   [ ] Map 데이터
-   [ ] NPC 데이터
-   [ ] Quest 데이터
-   [ ] Dialogue 데이터
-   [ ] Monster 데이터
-   [ ] Item 데이터
-   [ ] Script 데이터
-   [ ] Resource 데이터
-   [ ] Localization 데이터

------------------------------------------------------------------------

# 29. PHASE 5 --- 클라이언트 / 서버 의존성 분석

-   [ ] 로그인 과정
-   [ ] 서버 목록
-   [ ] 인증 과정
-   [ ] 캐릭터 데이터
-   [ ] 맵 입장
-   [ ] NPC 상호작용
-   [ ] 퀘스트 처리
-   [ ] 아이템 처리
-   [ ] 전투/몬스터 처리
-   [ ] 네트워크 프로토콜
-   [ ] 서버 저장 데이터

------------------------------------------------------------------------

# 30. PHASE 6 --- 개인용 재현 환경

구현은 분석 결과를 기반으로 한다.

최소 목표:

``` text
로컬 실행
    ↓
게임 클라이언트 실행
    ↓
로컬 데이터 로딩
    ↓
맵 진입
    ↓
NPC 표시
    ↓
대화 확인
```

그 이후 필요에 따라:

``` text
퀘스트
↓
몬스터
↓
아이템
↓
캐릭터 상태
↓
저장/로드
```

순서로 확장한다.

------------------------------------------------------------------------

# 31. 성공 기준

이 프로젝트는 반드시 완전한 온라인 서버 복제까지 갈 필요가 없다.

다음 단계별로 성공을 정의한다.

## Level 1 --- 데이터 보존

``` text
원본 파일을 안전하게 보존
```

## Level 2 --- 구조 분석

``` text
파일 형식과 클라이언트 구조를 이해
```

## Level 3 --- 게임 데이터 추출

``` text
맵 / NPC / 퀘스트 / 대사 등의 원본 데이터 확인
```

## Level 4 --- 로컬 데이터 재현

``` text
게임 데이터 일부를 별도 환경에서 읽을 수 있음
```

## Level 5 --- 개인용 플레이 환경

``` text
개인 PC에서 원본 게임의 주요 콘텐츠를 재현
```

## Level 6 --- 기능 확장

``` text
퀘스트 / 전투 / 저장 / 기타 시스템 재현
```

각 단계에서 중단해도 프로젝트의 목적을 달성한 것으로 본다.

------------------------------------------------------------------------

# 32. 현재 가장 중요한 질문

현재 조사에서 우선적으로 답해야 하는 질문은 다음과 같다.

### Q1.

``` text
GameClient_DP.exe는 실제로 무엇인가?
```

------------------------------------------------------------------------

### Q2.

``` text
공식 GameClient.exe와
태국 GameClient.exe는 어떤 차이가 있는가?
```

------------------------------------------------------------------------

### Q3.

``` text
GameClient.pin은 실제로 어떤 데이터를 가지고 있는가?
```

------------------------------------------------------------------------

### Q4.

``` text
태국 Data와 공식 Data에는 어떤 공통점과 차이점이 있는가?
```

------------------------------------------------------------------------

### Q5.

``` text
.pk / .chi 파일은 어떤 포맷인가?
```

------------------------------------------------------------------------

### Q6.

``` text
게임 맵 / NPC / 퀘스트 / 대사는 어떤 파일에 저장되어 있는가?
```

------------------------------------------------------------------------

### Q7.

``` text
클라이언트가 실제로 서버에서 필요로 하는 기능은 무엇인가?
```

------------------------------------------------------------------------

### Q8.

``` text
온라인 서버 없이도 어느 수준까지 원본 게임을 재현할 수 있는가?
```

------------------------------------------------------------------------

# 33. 현재 작업 순서 --- 실행용 요약

현재 AI가 작업을 이어갈 경우 다음 순서로 진행한다.

``` text
STEP 1
전체 파일 목록 생성
        ↓
STEP 2
SHA-256 생성
        ↓
STEP 3
공식 / 태국 Data 비교
        ↓
STEP 4
GameClient.exe 비교
        ↓
STEP 5
GameClient.pin 비교
        ↓
STEP 6
GameClient_DP.exe PE 분석
        ↓
STEP 7
.pk / .chi 샘플 분석
        ↓
STEP 8
게임 데이터 위치 확인
        ↓
STEP 9
클라이언트의 데이터 로딩 방식 분석
        ↓
STEP 10
네트워크 / 서버 의존성 분석
        ↓
STEP 11
최소 개인용 재현 환경 설계
        ↓
STEP 12
필요한 부분만 구현
```

------------------------------------------------------------------------

# 34. 현재 Next Task

## NEXT TASK #001

**전체 파일 인벤토리 생성 및 세 가지 자료 세트 비교 준비**

> CHI/DTTB 분석을 바로 시작하기 전에 원본 파일의 현재 상태를 해시로
> 고정한다.

### 목표

다음 세 자료의 전체 구조를 객관적인 데이터로 기록한다.

``` text
A. 공식 한국 클라이언트
F:\dev\EverPlanet\

B. 커뮤니티 배포 클라이언트
F:\dev\EverPlanet\GameClient_DP.exe

C. 태국 프리서버 자료
F:\dev\EverPlanet\EverPlanet_Free_Server\
```

### 해야 할 일

``` text
[ ] 모든 파일 경로 수집
[ ] 파일 크기 수집
[ ] SHA-256 수집
[ ] 확장자 분포 계산
[ ] 공식 / 태국 파일 목록 비교
[ ] 동일 파일명 비교
[ ] 동일 해시 확인
[ ] GameClient 관련 파일 별도 정리
[ ] 결과를 analysis/inventory/에 저장
```

### 완료 조건

다음 질문에 파일 데이터만으로 답할 수 있어야 한다.

``` text
1. 공식 클라이언트에는 어떤 파일이 있는가?
2. 태국 자료에는 어떤 파일이 있는가?
3. 양쪽에 공통으로 존재하는 파일은 무엇인가?
4. 크기가 다른 파일은 무엇인가?
5. 해시가 다른 파일은 무엇인가?
6. 한쪽에만 존재하는 파일은 무엇인가?
7. GameClient 관련 파일은 각각 어떤 크기와 해시를 가지는가?
```

------------------------------------------------------------------------

# 35. 다음 작업 이후 예상 문서

첫 번째 인벤토리 작업이 끝나면 다음 문서를 생성한다.

``` text
research/
├─ community-findings.md
├─ chi-analysis.md
├─ dttb-analysis.md
└─ packet-analysis.md

analysis/
├─ inventory/
│   ├─ official-files.csv
│   ├─ thai-files.csv
│   ├─ comparison.csv
│   └─ README.md
│
├─ hashes/
│   ├─ official.sha256
│   └─ thai.sha256
│
└─ reports/
    └─ phase1-report.md
```

그리고 `WORK.md`의:

``` text
NEXT TASK #001
```

을 완료 상태로 변경한다.

다음 작업은:

``` text
NEXT TASK #002
```

로 이동한다.

------------------------------------------------------------------------

# 36. WORK.md 갱신 규칙

작업이 끝날 때마다 다음 항목을 갱신한다.

``` text
1. 현재 작업 상태
2. 현재 Phase
3. 완료된 작업
4. 새롭게 확인된 사실
5. 변경된 가설
6. 미확인 사항
7. 새로 발견된 파일
8. 다음 작업
```

특히 새로운 사실을 발견했을 때:

``` text
기존 가설
    ↓
조사
    ↓
CONFIRMED / LIKELY / SUSPECTED / UNKNOWN / DISPROVEN
```

중 하나로 상태를 명확하게 변경한다.

------------------------------------------------------------------------

# 37. 절대 하지 않을 것

다음 행동은 충분한 분석 없이 수행하지 않는다.

``` text
❌ 공식 원본 덮어쓰기
❌ 원본 Data 삭제
❌ 파일 확장자만 변경하고 포맷이라고 가정
❌ GameClient_DP.exe를 무조건 언패킹 클라이언트로 확정
❌ GameClient.pin을 무조건 서버 IP 파일로 확정
❌ 태국 프리서버 구조를 원본 구조로 간주
❌ 파일명만 보고 파일 역할 확정
❌ 서버부터 무작정 구현
❌ 확인되지 않은 구조를 AI가 임의로 생성
```

------------------------------------------------------------------------

# 38. 현재 결론

현재 프로젝트는 **구현 단계가 아니라 역공학적 분석과 데이터 보존
단계**다.

가장 중요한 작업은:

``` text
공식 한국 클라이언트
        +
GameClient_DP.exe
        +
태국 자료
        ↓
파일 비교
        ↓
클라이언트 분석
        ↓
데이터 포맷 분석
        ↓
게임 데이터 구조 파악
        ↓
재현 가능 범위 결정
```

이다.

현재는 **원본을 최대한 보존하면서 실제 파일에서 확인되는 사실을 축적하는
것**을 최우선으로 한다.

------------------------------------------------------------------------

## CHANGELOG

### 2026-09-27

-   `WORK.md` 최초 작성
-   공식 한국 클라이언트 구조 기록
-   `GameClient_DP.exe` 별도 자료로 기록
-   태국 프리서버 자료 구조 기록
-   세 자료 세트의 혼합 금지 원칙 정의
-   `CONFIRMED / LIKELY / SUSPECTED / UNKNOWN / DISPROVEN` 상태 체계
    정의
-   파일 인벤토리 → 해시 → 비교 → PE 분석 → 패키지 분석 → 게임 데이터
    분석 순서 정의
-   `NEXT TASK #001` 지정
-   서버 구현보다 원본 분석을 우선하도록 작업 순서 확정

------------------------------------------------------------------------

# 39. 진행 기록 (AI 세션 이어가기용)

> 새 세션에서는 "WORK.md 39절과 docs/chi-format.md 읽고 이어서 진행해줘" 라고 요청하면 된다.

## 사용자 목표 (2026-09-27 지시)

1. `.chi` 데이터 복호화 (아이템 id, NPC, 퀘스트 정보 등 확보 → 추후 패킷 분석에 활용)
2. 디버깅 툴 추가 (클라이언트 함수의 호출자/피호출자 추적 자동화)

## [2026-09-27] TASK-CHI 진행 상황

- [x] `.chi` 헤더/엔트리/디렉터리/파일 복호 방식 역공학 → **CONFIRMED** (상세: `docs/chi-format.md`)
- [x] `Data/aaa.pk` 복호 → 334개 ChiFroup(fileName/key) 인덱스 확보
- [x] 샘플 3개 아카이브 전체 파일 복호 + 체크섬 검증 통과
- [x] 정적 분석 도구: `tools/disasm.py`, `tools/pe_strings.py`, `tools/rtti.py`
- [x] 에뮬레이션 도구: `tools/emu.py` (Unicorn, 재구현 검증에 사용)
- [x] 전체 334개 목록: 57,621 파일, 오류 0 → `analysis/chi/official-files.tsv`
- [x] GameDb(`pk_24460834.chi`) 추출 → `extracted/official/GameDb/@kr/` (bml→xml 변환 포함, MapDb 등 한국어 확인)
- [x] DTTB = "DTTB"+u32+QuickLZ, 해제 성공 (NpcTable 이름/대사 확인)
- [x] DTTB 레코드 구조 분석 → CSV/JSON 변환기 (2026-09-28 완료, 아래 'DTTB 필드 디코딩' 항목)
- [x] 전체 추출 완료: 57,621 파일 + bml→xml 6,196, 오류 0 → `extracted/official/` (2.5GB, 로그 `analysis/chi/extract-log.txt`)
- [x] 디버깅 툴 1: 정적 호출 그래프 `tools/callgraph.py` (TESTED) — 사용법 `docs/debug-tools.md`
- [x] 디버깅 툴 2: 동적 추적 `tools/ftrace.py` (Frida) — 테스트 프로세스로 TESTED, **GameClient.exe 실행 테스트는 NOT TESTED** (게임 실행은 사용자 확인 후)
- [x] DTTB 레코드: `u32 nRec` + 레코드마다 {u16 존재비트마스크, u32 id, 비트별 필드(문자열=u32 len+UTF16)}.
      테이블별 역직렬화 함수 필요 (Npc = 0x8c29b0). 첫 NPC id=4000001 "우체통" 확인.

환경: Python 3.13, pip 패키지 pefile capstone unicorn numpy pycryptodome 설치됨.
원본 파일은 수정하지 않았음. 새 파일은 `tools/`, `docs/` 에만 생성.


## [2026-09-28] 세트 추가 · CT 분석 · 첫 동적 추적

세트 구분 (절대 혼합 금지): K=루트 한국 공식, DP=GameClient_DP.exe, T1=EverPlanet_Free_Server(PlayEverPlanet.exe),
T2=EverPlanet_Free_Server_2(EverPlanetLauncher.exe). 상세 비교 → `analysis/reports/sets-comparison.md`

상태 표기 추가: [COMMUNITY_REPORT], [USER_OBSERVED]

- [USER_OBSERVED] T1: PlayEverPlanet.exe로 월드 선택(EverPlanet(1))까지 진입. 과거 접속 성공, 2026-09-28 현재 접속 실패 (시간대별로 계속 기록할 것)
- [USER_OBSERVED] T1 GameClient.exe + GameClient.CT → 월드 선택 화면 진입. (적용한 exe가 어느 세트 것인지 UNKNOWN)
- [USER_OBSERVED] T2: 런처 → 로그인 화면 → "서버에 연결됨" → 게임 진입 가능, 화면 표시상 약 14명 (2026-09-28)
- [CONFIRMED] T1 exe 직접 실행 → T1 전용 수정 nmcogame.dll이 MessageBoxW 호출 (MainAppShell::[2] → 0x6c68e0 경로) → 종료. .chi는 열리기 전
- [CONFIRMED] 직접 실행 시 순서: GameClient.pin → SContainer_Parse → Chi_Decrypt/Qlz/Checksum → GameClient.xml(없음) → Data/aaa.pk → PhysicalDrive0~15 열거
- [CONFIRMED] CT 주소 = 한국 2015 빌드(K/DP)와 일치, T1 exe와 불일치 → `analysis/reports/ct-analysis.md`
  - Entry0 = 서버 연결+패치 검사 생략, Entry1 = 웹 런칭 조건 + 로그인 대화상자 생략, Entry2 = Login 단계 성공 처리 (설명 "Terminate"와 불일치)
- [CONFIRMED] T1 exe와 T2 exe 빌드 타임스탬프 동일 (2014-04-07) → T1 = 언패킹본 (LIKELY)
- [CONFIRMED] GameClient.pin 3종 복호 (K: Nexon IP, T1: 127.0.0.1, T2: 원 Asiasoft IP)
- [CONFIRMED] T2 런처는 EP_INTEGRITY=enforce (파일 검증/격리) → T2 폴더에 파일 쓰기 금지, 관찰만
- [NOTE] ftrace `--as-invoker`: GameClient.exe 매니페스트가 관리자 권한을 요구 → exe 수정 없이 RunAsInvoker로 실행
- [NOTE] 실행 전 T1 해시 스냅샷: `analysis/hashes/thai-before-run.sha256` (런처가 패치하므로 실행 전후 비교용)

다음 (우선순위):
1. PHASE A — 런처 → GameClient 실행 경로 추적 (자식 프로세스 명령줄/환경/주입 DLL). ftrace에 child-gating 추가 필요.
   T2는 사용자가 직접 로그인해야 함 → 사용자와 함께 진행
2. PHASE D — T2 정상 실행에서 .chi 열림 시점 추적 (T1 exe 주소 사용 불가: T2 exe는 패킹본이지만 같은 빌드이므로 언패킹 후 주소 동일 가능성 LIKELY)
3. DTTB 레코드 스키마 (NpcRecord_Deserialize 0x8c29b0 등)


## [2026-09-28] ftrace launcher→child 완성 · CHI 라이브 검증

- [CONFIRMED] `tools/ftrace.py` launcher→child 추적 기능 완성 (child-gating + 워커스레드 attach). 테스트 프로세스로 TESTED (자식 파일열기 8건 포착).
  사용법: `python tools/ftrace.py --launcher <런처> --child GameClient.exe --name "^Chi" ...`  (런처는 게이팅만, 자식에만 에이전트 주입)
- [CONFIRMED] T1 GameClient.exe 직접 실행 라이브 추적: pin/aaa.pk → SContainer_Parse → Chi_Decrypt/Qlz_Decompress/Chi_Checksum,
  이어서 ChiFs_OpenArchive에서 **헤더 128B 복호 + 엔트리 32B 순차키 복호** 관측 → chi.py 구조와 정확히 일치. 상세 `analysis/reports/chi-live-trace.md`
  → CHI 복호/헤더/엔트리 구조는 정적(Unicorn)+동적 이중 검증 완료.
- [UNKNOWN→정정] 이전 "T1 서버 접속 실패"는 CLIENT_FAILURE가 아니라 UNKNOWN(서버 상태 가능성). 2026-09-28 현재 T1도 다시 접속됨 [USER_OBSERVED].
- [USER_OBSERVED] 2026-09-28 현재: T1 접속 가능, T2 접속 가능. 사용자 승인 하에 두 클라이언트 전체 주입 추적 허가받음.
- [CONFIRMED] 런처(PlayEverPlanet.exe, EverPlanetLauncher.exe)는 관리자 권한 요구(spawn 0x2e4). --as-invoker로 런처는 뜨나
  자식 GameClient는 상승권한으로 생성돼 Frida child-gating에 안 잡힘 → 런처 경유 자식 추적은 상승 셸 필요 (미해결).
- [CONFIRMED] T1 GameClient.exe 직접 실행은 초기화 중 nmcogame.dll 검사로 종료(GameClient.dmp). .chi 소비 완전 체인은 미포착.
- [NOTE] .chi 개별 아카이브 완전 소비 관측은 (a)런처 경유/(b)CT/(c)T2 정상 실행/(d)관찰용 최소 keep-alive 중 택1 필요 → 사용자 승인 대기.

미확인/다음:
- T2 정상 실행(로그인 필요, HShield) 라이브 추적 — .chi 다수 로드 기대. 사용자와 함께 진행.
- DTTB 레코드 스키마 (NpcRecord_Deserialize 0x8c29b0).


## [2026-09-28] DTTB 게임 데이터 테이블 정적 스키마 (PHASE d)

상세: `analysis/reports/dttb-schema.md`, ID목록: `analysis/reports/dttb-ids/`. 도구: `tools/dttb_scan.py`, `tools/dttb_parse.py`.

- [CONFIRMED] pk_24460834.chi → GameDb → 23개 `.dttb`(바이너리) + 45개 `.bml`(명명 XML, StringBag 현지화 포함) 매핑.
- [CONFIRMED] DTTB 레코드 프레이밍: `u32 count` + 레코드마다 `u32 recordLen | u8[K] mask | u32 id | 필드들`.
  로더(0x8c45f0 등)+역직렬화(0x8c29b0 등) 정적 재현, 23개 테이블 전부 버퍼 끝까지 clean 파싱 → 확정.
- [CONFIRMED] 테이블별 count/K/stride/deser/전체 ID 추출(~7만 ID). 주요: ItemTable 23278, SkillTable 4489,
  BuffTable 4636, MonsterTable 1711, NpcTable 1164, QuestTable 2349, ReactorTable 2861.
  ID 예: Npc 4000001~, Item 201010001~, Monster 3000001~, Quest 1~5336, Skill 2010001~.
- [LIKELY] NpcTable bit0 = 이름(레코드에 인라인 한국어 관측). ID = type*1e6+serial 체계.
- [SUSPECTED] 드롭(PiItemWorldDrop 등)은 네트워크 패킷 구조체로 추정, 독립 드롭 .dttb 없음. GameConstDb_StarDrop.bml 존재.
- [UNKNOWN] 각 필드 이름·의미, 벡터/중첩 필드 내부, ItemSimpleTable 로더, 드롭 테이블 위치.
  실제 소비 함수까지 미추적 → 필드 의미는 CONFIRMED로 표기하지 않음.
- 원칙 준수: 기존 CHI 복호/압축해제/검증 결과 미변경, 서버 구현/ T2 추가 주입 없음, 원본 파일 미수정.

다음 후보: 개별 역직렬화 함수 정밀 분석으로 필드 의미 확정(Npc/Item/Quest), .bml 명명 테이블과 교차참조, DTTB→리소스(.chi) ID 참조 관계.


## [2026-09-28] DTTB 필드 디코딩 — 원본 역직렬화 함수 에뮬레이션 (진행 중)

도구: `tools/dttb_emu.py` (Unicorn으로 원본 per-record 역직렬화 함수만 실행, 가짜 리더가 모든 read를 마스크 비트별로 기록).
출력: `analysis/dttb-json/<Table>.json` — 레코드마다 `{id, b<bit>: 값}` (wstr→문자열, intN→정수, 다형 객체→`{"@":클래스,"v":[...]}`).

- [CONFIRMED] 리더 vtable(0xd8d3c4): +0x20 ensure(n), +0x24 read(dst,n), +0x28/+0x2c/+0x34 = u8/u16/u64 (+0x24 기반), +0x30 readU32,
  **+0x38 readObject** = u32 클래스해시 → 런타임 클래스 레지스트리(@0xea4734) → info+0x10 팩토리() → obj->vtable[+0xc](reader).
- [CONFIRMED] 클래스 레지스트리: CRT 정적 초기화 1378개가 `Register(0xae8680)` 호출. info = {name, arg1, hash, size, factory, parent}.
  해시 = `h = h*0x1003f + ch` (ASCII 클래스명) `& 0x7fffffff`, 0→1. → 호출 지점 정적 파싱으로 해시→(클래스, 팩토리) 표 구성.
- [CONFIRMED] 레코드 생성: 로더의 `vector<Record>::resize` (mov eax,count; mov edi|esi,vec; call) 를 1개 단위로 에뮬레이션 → 정상 생성자 사용.
- [CONFIRMED] 역직렬화 호출 규약 4종 (로더 명령 재생으로 자동 판별): push rec+ecx=reader / eax=rec,esi=reader / edi=rec,esi=reader / cdecl(rec,reader).
- [NOTE] 전역 0xea46cc = 런타임 싱글턴 hash_map<int,T> (게임 시작 시 채워짐, 163곳 참조). 에뮬레이션에서는 가짜 맵 → find()가 더미 값 반환 (ID는 read로 이미 기록).
- [CONFIRMED] **23개 테이블 전 레코드 CLEAN** (각 레코드 recordLen 바이트를 원본 역직렬화 함수가 정확히 소비):
  Item 23278, Buff 4636, Skill 4489, Reactor 2861, Quest 2349, Monster 1711, Recipe 1275, Npc 1164, Region 733, ItemSet 680,
  Achv 533, ItemStatPreset 530, Title 305, EventSpace 225, Vehicle 152, Breakable 98, GeneralScript 45, QuestGroup 28, Bingo 22,
  Guardian 20, Couple 1, MapRegenRate 0. (GeneralScript는 로더 인라인 역직렬화 → 전용 처리)
- [NOTE] 에뮬레이션 보정: 콜리-세이브 레지스터 보존(팩토리가 WPO 규약), NULL 페이지 매핑(파생 스탯 계산이 더미 객체 추적; 결과 미사용),
  CRT 전역 0xeb27ac=0xe7b288(공유 빈 문자열). 26개 런타임 hash_map 전역 → JSON에 `{"ref":"0xea46cc","id":N}` 로 참조 표시.
- [CONFIRMED] 참조 맵 판별 (`tools/dttb_refs.py`): 0xea46cc = ItemTable, 0xea4590 = ItemStatPresetTable (id 100% 일치).
- [CONFIRMED] Pi* 클래스(PiBuffAttach, PiRandomItemGive, PiMonsterSpawn …)는 데이터 테이블 안 스크립트 액션 객체로 쓰임 → 이전 "Pi*=패킷" 추정 재검토 필요.
- [LIKELY] 이름 필드: Item b0(설명 b1), Npc b0(직함 b1), Quest b0, Skill b1, Buff b4, Reactor b0, Recipe b1 … (표: `analysis/reports/dttb-schema.md` §8)
- [UNKNOWN] 몬스터 표시 이름: MonsterTable에 없음. 클라이언트 데이터 전체 중 MonsterCardTable.bml(101개)에만 존재.
- 산출물: `analysis/dttb-json/*.json`, `analysis/reports/dttb-fields.md`(비트별 프로파일), `analysis/dttb-csv/*.csv`,
  **`analysis/dttb-csv/ids.tsv` (id→테이블/이름 사전 45,135건, 패킷 분석용)**. 도구: dttb_emu / dttb_refs / dttb_profile / dttb_export.
- 재생성: `python tools/dttb_emu.py --all` (약 1분, 전 테이블 CLEAN 0 오류 확인됨) → `python tools/dttb_profile.py` → `python tools/dttb_export.py`

다음 후보:
1. 필드 의미 CONFIRMED화: 소비 코드 추적(예: 툴팁/상점 UI가 읽는 레코드 오프셋) — ftrace/callgraph 활용.
2. 몬스터 이름 출처 (서버 패킷? .xs 리소스?) — T2 라이브 관찰 시 확인.
3. `.bml` 명명 테이블(MapDb 등)과 DTTB id 교차참조, float 필드 타입 판별.
4. 패킷 분석 착수 시 `ids.tsv` 로 id 해석.


## [2026-09-28] 목표 전환: 실제 서버 접속 기반 동적 프로토콜/게임상태 분석

[USER_OBSERVED] 2026-09-28: T1, T2 모두 실제 서버 접속 가능. 최종 목표 = 온라인 서버 없이 싱글플레이 재현(로컬 서버는 아직 구현하지 않음).
원칙: T1 = 적극적 동적 분석, T2 = 파일 무수정 정상 실행 관찰(비교 기준). 원본 파일 수정 금지. 필드 의미는 근거 있을 때만 승격.
데이터 사전/관계(Npc↔Quest↔Item↔Monster↔Skill/Buff/Reactor)를 최종 산출물로 축적.

정적 선행 분석 (상세 `analysis/reports/net-protocol.md`):
- [CONFIRMED] 네트워크 = TcpCom(송신 0xbe7f90 / 수신 0xbe7cb0), 게임 로직은 SendPacket 0x657680 (호출 370곳).
- [CONFIRMED] 메시지 = 클래스 객체, DTTB와 동일 직렬화기 (u32 클래스해시 + 필드). 메시지 클래스 862개 전부 원본 코드 왕복 성공
  → `tools/proto_catalog.py` → `analysis/reports/net-messages.md`, `analysis/net/proto-catalog.json`.
- [CONFIRMED] 프레이밍: K=0 평문 `u32 len|body`, K≠0 `len^K^0xf834a608 | enc | cs^K^0xc9f84a90`, K += 0x1473f19. 키 설정 지점 UNKNOWN.
- [CONFIRMED] 클라이언트 내장 로그 "LSEND/LRECV packet=%S len=%d" 존재 (TcpCom+0x100b4 > 0 일 때).
- [CONFIRMED] T1 GameClient 직접 실행(RunAsInvoker) 시에도 Data/*.chi 다수 열림 (nettrace 에이전트 시험, 파일 361건) → 이전 "chi 열리기 전 종료" 기록 정정 필요:
  종료 전에 aaa.pk 이후 pk_*.chi 들이 이미 열린다. (StringBag 등 CHI 리소스 조회도 관측)
- [NOTE] Pi* 는 DTTB 스크립트 액션이자 직렬화 클래스 — 이전 "Pi*=서버→클라 패킷" 추정은 SUSPECTED로 강등.

도구: `tools/nettrace.py` (평문 패킷/소켓/HTTP/파일/CHI/런타임 id 조회/행동 마크 기록, 오프라인 decode). 비관리자 시험 TESTED(에이전트 로드·훅·mark),
**실서버 캡처는 관리자 터미널 필요 → 사용자 실행 대기.**
캡처 절차 (관리자 PowerShell, F:\dev\EverPlanet):
  1) `python tools/nettrace.py run --set T1 --launcher EverPlanet_Free_Server\PlayEverPlanet.exe`
  2) 행동마다 다른 터미널에서 `python tools/nettrace.py mark "<행동>"`
  3) 종료 후 `python tools/nettrace.py decode analysis/net/T1-<시각>`
주의: PqLogin 등에 계정 정보가 평문으로 기록될 수 있음 → events.jsonl 은 로컬 전용, 문서에는 마스킹.
- [CONFIRMED] T1 해시 비교 (`analysis/hashes/thai-before-run.sha256` → `analysis/hashes/T1-before-capture-20260928.sha256`):
  변경 = PlayEverPlanet.exe, nmcogame.dll(현재 nmcogame.ep.dll 과 동일 해시), Profile/kr/ep.xml, patch.applied.json / 추가 = nmcogame.ep.dll, GameClient.dmp.
  **GameClient.exe 는 불변** → 정적 주소 유효. 변경 주체는 T1 런처 자체 패치로 LIKELY (patch.*.lock/json 존재). 캡처 후 다시 비교할 것.

### [2026-09-28] T2 캡처 준비 (T1 서버 정원 초과로 월드 진입 캡처를 T2로 먼저 진행)
[USER_OBSERVED] T1 프리서버 접속 인원 가득 → 월드 진입 캡처 불가. 로그인→서버→캐릭터→월드 진입 구간만 T2로 캡처. T1 가능해지면 동일 구간 재캡처·비교.
- [CONFIRMED] T2 GameClient.exe = T1과 같은 빌드 타임스탬프(1396863837), ImageBase 0x400000, 패킹본(섹션 이름 난독화, EP 0xcd9000,
  첫 섹션 VA 0x1000~0xab7000 = T1 .text+.rdata+.data 범위). → 언패킹 후 주소 동일 LIKELY, 런타임 바이트 대조로 확인 예정.
- [CONFIRMED] T2 폴더에 운영자 도구 존재 (읽기만 함): epinject.exe, eppktlog.dll, eplogintrace.dll, epredirect.dll, epwinredir.dll,
  epgatepatch.dll, epd3dtrace.dll, epleveldb.dll, hsbypass.dll, EhSvc.stub.dll, AhnUpGS.patched.dll → HShield는 운영자가 스텁/우회로 대체 (LIKELY).
- [CONFIRMED] EverPlanetLauncher.gates (운영자 설정, 읽기만): EP_INTEGRITY=enforce = **파일 검증+자동 업데이트+낯선 파일 격리** (런타임 안티디버그 아님),
  EP_HIDEIP=1 (운영자가 서버 IP 비공개 요청 → 문서에 IP 기록하지 않음, 원시 로그만 로컬 보관), 런처 로그인은 HTTPS POST(런처 프로세스).
  → T2 폴더에는 어떤 파일도 쓰지 않는다 (nettrace 는 analysis/ 에만 기록). T2 GameClient 직접 실행 금지(덤프/로그 생성 가능).
- nettrace 변경: 게임 모듈 훅은 **메모리 코드 바이트가 T1과 일치(code-match)한 뒤에만** 설치 (패킹 해제 전 훅 방지), 최대 300초 대기 후 불일치면 훅 생략(code-mismatch 기록).
  Toolhelp 프로세스 트리 기록(proc) 추가. T1 재시험 TESTED (code-match 0ms, game-hooks).
- 해시 스냅샷: `analysis/hashes/T2-before-capture-20260928.sha256` (414 파일, 실행 후 비교용).

## [2026-09-28] T2 실서버 캡처 #1 분석 — 로그인→월드 진입 (T2 전용 기록)

세션 `analysis/net/T2-20260928-205605` (원본 로컬 전용). 문서 `analysis/reports/T2-login-worldentry.md`, 자동 보고서 `<세션>/report.md`.
도구 추가: `tools/net_analyze.py` (구간/방향/카탈로그/ID 교차참조/파일·CHI 요약, 민감값 마스킹). 재현 절차는 문서 상단.
(참고: analysis/net 에 T1 시도 세션 3개 존재 — 이번 분석에서 제외, T1 기록과도 섞지 않음)

CONFIRMED (출처: 위 세션 + 해시 비교)
- 실행 exe = `C:\Program Files (x86)\AsiaSoft\EverPlanet\GameClient.exe` (런처가 설치 경로에서 실행). 설치본 ≡ EverPlanet_Free_Server_2 (HShield 로그 2개 제외 414 파일 동일,
  `analysis/hashes/T2-installed-ProgramFiles-after-capture-20260928.sha256`). T2 폴더는 캡처 전후 불변.
- T2 언패킹 코드 = T1 주소 (훅 6곳 바이트 일치) → T1 정적 분석 주소를 T2 런타임에 사용 가능 (해당 6곳 기준).
- 843 패킷 (C2S 79 / S2C 764), 837 디코딩 성공, RTTI 클래스 = 해시 클래스 100%.
- 접두사 방향: Pq=C2S(31), Pu=C2S(48), Pr=S2C(50), Pd=S2C(676), Pc=S2C(38) — 예외 0. Pr 은 요청 없이도 옴(PrQuestAccept, PrChangeQuickSlot, PrCsGet*).
- 흐름: [로그인 연결] PcFirstMessage → SyncTick×8 → SyncDateTime → PqLogin/PrLogin (+S2C PcKeyAuthRequest, 클라 응답 없음) → WorldList → WorldSelect(티켓)
  → closesocket → [월드 연결] PcFirstMessage → Sync → PqWorldMoveIn/Pr → PqAuthLogin/Pr → PqChaList/Pr → PqChaSelect/PrChaSelect(3258B 캐릭터 상태)
  → PdChaMoveZone → PuChaMoveZoneAck → PdEnterEield(261) + Pd*Appear/상태 메시지.
- 런타임 테이블 맵 전역: 0xea4694 Npc, 0xea4598 Reactor, 0xea463c Region, 0xea470c Quest, 0xea4708 Vehicle, 0xea4584 Achv, 0xea4560 Buff,
  0xea46a0 Skill, 0xea46d0 Monster (+기존 0xea46cc Item, 0xea4590 ItemStatPreset). 0xea4600/0xea46c4/0xea4704 UNKNOWN.
- 패킷 내 DTTB id 직접 관측: Npc(PdNpcAppear), Monster(PcMonsterAppear), Reactor(PdReactorAppear), Skill(PdChangeLevel/PrChangeQuickSlot/PuCharUseSkill_Dd),
  Item(PrChaList/PrChaSelect/PdItemSpawn…), ItemStatPreset(PrChaSelect), Quest(PrQuestAccept), Vehicle(PdVehicleAcquired), Buff(PdStatArchive).
- GameDb 전 테이블은 초기화 구간에서 1회 로드 (월드 진입 시 재로드 없음). GameClient 명령줄에 서버 IP:port 포함 (값 비기록).
- GameClient 가 HSUpdate.exe 를 자식으로 실행 (HShield 업데이터 동작 관측).

LIKELY
- 존 id 261 = (group<<8)|map → MapDb n1:5 "뮤렌 습지대". 인스턴스 id 상위 니블 = 객체 종류(1 플레이어, 3 NPC, 4 리액터/몬스터/드롭, 6 포털).
- PdNpcAppear=[instId,npcId,x,y,…], PcMonsterAppear=[instId,monsterId,…], PdReactorAppear=[instId,reactorId,…], PcZoRemove=[instId].
- Cs/Esale/FunEvent/Achv 메시지는 월드 진입에 선택적.

SUSPECTED / UNKNOWN
- 로컬 서버 최소 응답 집합 (위 흐름 기준 후보, 실험 전까지 SUSPECTED). PqLogin 23자 문자열 정체, PcKeyAuthRequest 역할, 암호화 키 시드(PcFirstMessage 큰 정수 후보).
- 수신 메시지 핸들러(디스패치) 함수 미추적. PrChangeQuickSlot 디코딩 실패(에뮬레이터 보정 필요).
- nettrace mark 파일은 UTF-8 정상 (콘솔 표시만 깨짐).

다음: (1) T1 접속 가능 시 동일 구간 캡처 → T1/T2 비교, (2) 수신 디스패치 함수 찾기(핸들러↔상태 변화), (3) PrChaSelect 필드 구조화(캐릭터 상태 모델),
(4) 그 뒤 NPC 대화 → 퀘스트 흐름 캡처.

## [2026-09-28] T2 캡처 #1 오프라인 심층 분석 (추가 실행 없음) — 문서 `analysis/reports/t2-live-protocol.md`

출처: `analysis/net/T2-20260928-205605` (재디코딩 후). 재현: `python tools/nettrace.py decode <세션>` → `python tools/net_analyze.py <세션>`.
- [CONFIRMED] marks.txt 는 UTF-8 로 온전 (깨짐은 콘솔 표시). mark 는 동작과 어긋남 → 구간은 네트워크 사건 기준으로 재정의:
  A 로그인서버 262–50954 / B 월드선택 81339–85433 / C 월드서버 인증·캐릭터목록 85595–87758 / D 캐릭터선택·월드진입 119898–121248 / E 플레이 121286~.
- [USER_OBSERVED→캡처 확인] E 구간에 이동 35회 + 스킬 공격 3회(몬스터 3마리 처치, 드롭 2회) 포함.
- [CONFIRMED] 접두사: Pq C2S(14 클래스, 모든 Pq 에 Pr), Pu C2S 단방향(6), Pr S2C(16), Pd S2C(19), Pc S2C(4). Pi 는 네트워크 미관측.
- [DISPROVEN] "Pr 은 요청에 대한 응답에만 쓰인다" — PrQuestAccept×5, PrChangeQuickSlot×11, 첫 PrCs* 가 Pq 없이 수신.
- [CONFIRMED] 요청 체인: 클라는 Pr 수신 1–5 ms 후 다음 Pq 송신 (SyncTick×8 → SyncDateTime → Login …). 로그인 서버 응답 3.5–4.3 s, 월드 서버 ~155 ms.
- [CONFIRMED] 월드 서버 주소 = PrWorldSelect u64 필드 (IPv4 4B 네트워크 순서 + port u16 LE + u16 0x0101) — 두 번째 connect 와 바이트 일치. 로그인 서버 주소 = GameClient 명령줄.
- [CONFIRMED] PrSyncTick = 서버 Unix epoch ms, PqSyncTick/PuChaPosNotify[0] = 클라 틱 ms.
- [CONFIRMED] 주기 C2S: PuLeaveLog_Position 8000 ms (keepalive 역할 LIKELY). 서버→클라 heartbeat 없음. SyncTick 은 접속 직후 8회뿐.
- [CONFIRMED] 처치 드롭이 MonsterTable **b31 드롭표**에 포함 (3010010→202010011, 3010009→204511009+204524002). 확률 = 값/2^20 (LIKELY).
- [CONFIRMED] 경험치: 1670 → 2570 → 3320 → 4220 (처치마다, PdChangeLevel + PuLeaveLog_Position 에 동일 값).
- [LIKELY] MonsterTable b37 = 출현 맵(존 id) 목록, 맵 id 261=0x105=MapDb n1:5, 좌표 스케일(PuChaPosNotify=float×100, Appear/경로=float×4),
  인스턴스 id 상위 니블=객체 종류, 15바이트 스탯 변경 마스크(PdStatArchive/PdChangeLevel/Pr* 꼬리 b15), Quest 39 ↔ Reactor "[39] …" 퀘스트 전용 리액터.
- [UNKNOWN] PcKeyAuthRequest 역할/암호화 키, PqLogin 문자열 정체, 인증 티켓 구조, 4000000→−1000/처치 값, 캐릭터 생성·NPC 대화·퀘스트 수락/완료·상점·포털 흐름(미관측).
- [DISPROVEN] 1000 미만 정수와 QuestTable id 매칭은 우연 일치 → 연결 근거에서 제외.
- 디코더 수정: 8바이트/기타 raw read 를 문자열로 오표시하던 휴리스틱 교정 (`tools/dttb_emu.py`), DTTB 23 테이블 재디코딩 오류 0 확인.

로컬 싱글플레이 구현 요구 (상세 §9): ① TCP 로그인/월드 서버(평문 모드 가능 여부 확인 필요) ② 862 클래스 직렬화기 ③ 상태 모델(계정·월드·캐릭터·맵 인스턴스·객체 id)
④ 단계별 응답: PcFirstMessage → Sync → Login → WorldList → WorldSelect(로컬 주소) → 재접속 → WorldMoveIn → AuthLogin → ChaList → ChaSelect
→ PdChaMoveZone ↔ PuChaMoveZoneAck → PdEnterEield + Appear + 상태 → 이동/전투(드롭표·exp)/몬스터 AI.
⑤ NPC/리액터/몬스터 배치 좌표는 클라 GameDb 에 없고 서버가 전송 → 배치 데이터 확보 필요.

다음 작업 (추가 실행 없이 가능한 것 우선):
1. 암호화 키 설정 지점 정적 분석 (TcpCom+0x10080/+0x44 쓰기, PcFirstMessage/PcKeyAuthRequest 핸들러).
2. 메시지별 필드 사양 추출: 원본 read 함수 정적 분석 (PrLogin, PrChaList, PrChaSelect, PdChaMoveZone, Pd*Appear, 15B 마스크).
3. 수신 디스패치 함수 → 메시지별 핸들러 → 상태 변화 매핑.
4. (사용자 승인 시) NPC 대화 → 퀘스트 수락/완료 → 상점 → 포털 캡처, T1 동일 구간 캡처.

## [2026-09-28] 정적 분석: 메시지 필드 사양 + 암호/키 구조 (실행·캡처 없음) — 문서 `analysis/reports/net-message-schema.md`

도구 추가/수정: `tools/netcrypto.py`(프레이밍·암호 재구현), `tools/msg_schema.py`(862 클래스 오프셋 레이아웃 + T2 관측 레이아웃 → `analysis/net/msg-schema.json`),
`tools/dttb_emu.py`(read 대상주소 기록, ReadVarInt 0xadcae0 지원, 문자열 필드 주소), `tools/proto_catalog.py`(vint 토큰). DTTB 23 테이블 재디코딩 오류 0, 862 왕복 OK.

CONFIRMED (출처: 디스어셈블 주소 + 원본 함수 에뮬레이션 대조 + T2 관측값)
- 키: 0x657aa0 (PcFirstMessage 30 s 동기 대기) 가 `K = msg+0x1c ^ msg+0x20` (= PcFirstMessage 필드5 ^ 필드6) 를 송신키(TcpCom+0x10080)·수신키(+0x44)에 기록.
  키 필드 쓰기 전수 스캔: 이 지점 + TcpCom 접속/종료 시 0 초기화뿐. 호출자 = 로그인서버 0x43ca00 / 월드서버 0x7af310 / 게임서버 0xaa6b90.
- 암호: 0xaf3610/0xaf3700 = K 기반 16B XOR 패드 + dword XOR 체크섬. 재구현 netcrypto = 원본과 무작위 600/600 일치. 프레임 헤더/트레일러 상수 확인.
- 평문 경계: PcFirstMessage 는 평문, 이후 K≠0 이면 암호화. T2 실서버는 필드5≠필드6 → 암호화 통신 (값+코드). nettrace 캡처 지점은 암호화 안쪽.
- **K=0 이면 양방향 평문 유지·키 불변 (분기 구조)** → 로컬 서버는 필드5==필드6 으로 평문 운용 가능 (실행 미검증).
- [DISPROVEN] "PcKeyAuthRequest = 키 교환" → 실제는 보안키(2차 인증) 입력 대화상자 요청 (0x43d060 → 0x929070 → PqKeyAuthRequest(ws)/PrKeyAuthRequest(u32)).
- 핸드셰이크 코드 검사: PcFirstMessage +0x12 u8 검사(`invalidCountryCode`) — **T1 exe 는 `cmp al,al; nop×4` 로 무력화 패치**(T2 미확인), +0x14 u16/+0x18 wstr 는 패치 분기(0/"" 통과);
  doSyncTick 0x657d40 = PqSyncTick→PrSyncTick 10 s 대기 × 8회(플래그 시 3), 600 000 ms 마다 재동기화 코드 존재;
  PqLogin → {PrLogin | PcKeyAuthRequest} 30 s 대기, PrLogin +0xc=0 성공(그 외 점검/중복접속/차단 분기);
  PrWorldSelect +0xc result (−1 정원초과, −2 접속정보 불명), +0x10 주소 **ip·port 0 이면 재접속 없이 같은 연결로 ChaSelStage** (0x7af80a);
  PrWorldMoveIn +0xc=0; PrAuthLogin 성공 플래그 +c=1,+d=0,+e=0 (T2 값); PrChaSelect 결과 분기(-6, -1…) 후 GameStage.
- 와이어 기본형: u8/16/32/64, cnt(u32), wstr, **vint**(0xadcae0: 상위2비트 등급, 0x20 부호), object(hash+fields), **StatArchive**(u8[15] 마스크+u8+비트별 필드, 리더 0x975ab0).
- StatArchive 비트: 81=instId, 87=누적 exp, 103=획득 exp(=증가분), 85=스킬목록, 98=장비목록 — CONFIRMED(값). 1=HP?, 0=레벨?, 89=버프목록, 102=상태/사망 — LIKELY.
- 메시지별 오프셋 레이아웃: 관측 59 클래스 CONFIRMED(레이아웃), 나머지 803 은 기본 경로만(리스트/조건부 UNKNOWN).

판단: A 직렬화기 구현 가능(관측 59 + 기본경로 전부, 조건부는 원본 에뮬레이션으로 보완) / B 평문 가능성 높음(코드상) / C·D 최소 핸드셰이크 도출(문서 §3, §6) /
E 암호 관련 필수 추가 분석 없음. → **최소 로컬 로그인 서버 실험 단계에 도달** (T1 클라 기준; 실행은 사용자 승인 필요).

남은 미확인: PqLogin/PqAuthLogin/PqChaSelect 인증 값 의미(로컬에선 무시 가능 LIKELY), PrLogin·PrChaList·PrChaSelect 다수 필드 의미, StatArchive 다수 비트,
T2 클라의 국가코드 검사 패치 여부, 0-주소(단일 연결) 경로 실제 동작, NPC/퀘스트/상점/포털 메시지 조건부 구조, 맵별 NPC/몬스터 배치 데이터 출처.

다음 단 하나의 작업: 평문(K=0) 최소 로컬 로그인 서버(PcFirstMessage→Sync→PrLogin→PrWorldList→PrWorldSelect)를 작성하고, 사용자 승인 하에 T1 클라로 1회 접속 실험.

## [2026-09-28] 로컬 최소 로그인 서버 (localhost 검증용) — 실행 전 준비 완료

목표: 원본 서버 없이 localhost 최소 로그인 서버로 **T1 GameClient.exe 가 월드 선택 화면까지 진입하는지** 검증. 아직 월드 서버는 미구현.
원칙 준수: 원본/T1/T2 파일 무수정, 실제 서버 주소 미접속(localhost 만), 새 파일은 tools/local_server/ 에만.

[CONFIRMED] netcrypto.py = 원본 암/복호(0xaf3610/0xaf3700) 재검증 무작위 400/400 일치 (이전 600 포함).
[CONFIRMED] T1 런처가 GameClient 에 주는 인자 (analysis/net/T1-20260928-204328, 값 마스킹): `-noshield 1 -login -profile:ep -loginserveraddr:<ip>:3392`.
  → 로그인 서버 기본 포트 **3392**. `-loginserveraddr` 로 주소를 받으므로 런처 없이도 이 인자로 실행 가능성 LIKELY (단, nmcogame.dll EP_LAUNCH 검사 있음, 아래).
[CONFIRMED] T1 실측 로그인 흐름 재확인 (같은 세션): PcFirstMessage(국가코드 209) → SyncTick×8 → SyncDateTime → PqLogin → PrLogin(result 0) →
  PqWorldList → PrWorldList[1,1,"EverPlanet",1,4,0] → PqWorldSelect[1] → PrWorldSelect[-1(정원초과),0,0] 반복. 즉 T1 서버 정원초과 시 result=-1.
  로컬 서버는 result=0 + localhost 월드 주소로 응답.
[CONFIRMED] nmcogame.dll(T1) 은 실행 시 환경변수 `EP_LAUNCH == "EPX1-9f3a7c21-7b4e-launch-ok"` 검사(0x10004230), 불일치 시 MessageBox 후 ExitProcess.
  → **런처 없이 직접 실행하려면 이 환경변수 필요** (직접 실행 시 종료 원인). 값이 dll 안에 평문 존재. 원본 파일 수정 아님(환경변수만).
[CONFIRMED] 서버가 보낼 6개 메시지 전부 원본 클라 readObject(Unicorn)로 정확 파싱: PcFirstMessage 57B, PrSyncTick 12B, PrSyncDateTime 8B,
  PrLogin 151B, PrWorldList 36B, PrWorldSelect 17B (tools/local_server/selftest.py).
[CONFIRMED] 루프백 통합 테스트(게임 없이 파이썬 클라로 C2S 재생) 전체 시퀀스 성공, reached WORLD SELECT = True (tools/local_server/loopback_test.py).
- PrLogin 은 클라 원본 직렬화기가 만든 기본 객체(result 0)를 그대로 쓰고 계정 이름 wstr 만 교체 → 미지 필드 위험 최소화.
- PcFirstMessage 는 keyA==keyB(0) → K=0 평문 유지.

신규 파일 (tools/local_server/): wire.py, messages.py, login_server.py, selftest.py, loopback_test.py, logs/ (실행 로그).
사용 포트: 로그인 3392(수신), 월드 13393(PrWorldSelect 에 안내만, 미구현).

다음(사용자 실행): (1) selftest → loopback 로 서버 검증, (2) 로그인 서버 실행, (3) 사용자가 EP_LAUNCH 환경변수 설정 후
GameClient.exe 를 `-loginserveraddr:127.0.0.1:3392` 로 실행 → 월드 선택 화면 도달 여부 확인. 실행은 사용자 승인/수행.

## [2026-09-29] T1 런처 서버 주소 처리 정적 분석 결과 기록 (실행 없음)

[CONFIRMED] PlayEverPlanet.exe(T1) 가 GameClient 에 주는 인자: `GameClient.exe -noshield 1 -login -profile:ep -loginserveraddr:<T1 IP>:3392`.
[CONFIRMED] T1 로그인 서버 주소 `<T1 IP>:3392` 는 PlayEverPlanet.exe 에 하드코딩되어 있음 (IP 는 마스킹 정책에 따라 기록하지 않음).
[CONFIRMED] 런처는 GameClient 실행 직전에 환경변수 `EP_LAUNCH=EPX1-9f3a7c21-7b4e-launch-ok` 를 설정함 (nmcogame.dll 이 이 값을 검사, 위 절 참조).
[CONFIRMED] login.ini 에는 서버 주소가 없음.
[CONFIRMED] server.cfg 는 런처가 읽는 설정 파일이 아니라 삭제 대상임.
[CONFIRMED] 런처의 기존 설정·환경변수·명령줄 옵션으로 서버 주소를 변경할 방법이 확인되지 않음.
[CONFIRMED] tools/local_server/ Python ↔ Python 로그인 loopback 테스트 성공 (logs/login-20260928-222606.log, 이 실행은 포트 33920 사용).
[UNVERIFIED] 실제 GameClient.exe → 127.0.0.1:3392 연결은 아직 검증되지 않음.

다음 실험 후보 (미검증 — 결론 아님):
- GameClient.exe 를 런처 없이 실행하되 EP_LAUNCH 를 수동 설정하고 `-loginserveraddr:127.0.0.1:3392` 로 localhost 를 지정하는 방법.
  이 방법이 동작하는지는 아직 확인되지 않았으며, 최종 실행 방식으로 확정한 것이 아님. 실행은 사용자 승인/수행.

## [2026-09-29] localhost 로그인 실험 — T1(실험 A) / T2(실험 B) 각각 1회 실행

상세: `analysis/localtest/T1-result.md`, `T2-result.md`, `T1-T2-compare.md` (+ 스크린샷, 폴더 스냅샷). 로그: `tools/local_server/logs/` 01:46(T1), 01:53(T2).
도구 추가/보강 (tools/local_server/): client_probe.py(클라 관찰: TCP·창·종료코드·폴더 변화, `--argline/--dir/--no-env/--kill`),
port_listen.py(13393 기록 전용 리스너), login_server.py(미처리/오류 시 hex 기록). 셸 비관리자 → UAC 승인으로 client_probe 실행.
두 클라이언트 동시 실행 없음. 원본 무수정. T2 는 패치/HShield 우회(-noshield 미사용)/EP_INTEGRITY 우회 없음.

[CONFIRMED] login_server.py 기본 127.0.0.1:3392 에서 bind/listen 정상.
[CONFIRMED] T1 (EverPlanet_Free_Server\GameClient.exe, `-noshield 1 -login -profile:ep -loginserveraddr:127.0.0.1:3392`, EP_LAUNCH 수동 설정):
  EP_LAUNCH 검사 통과 → 127.0.0.1:3392 연결 → PcFirstMessage → SyncTick×8 → SyncDateTime → PqLogin(104 B)/PrLogin → WorldList
  → **월드 선택 화면 도달**(LocalTest(1) 표시, "포화") → PqWorldSelect(1) → 127.0.0.1:13393 연결(클라 무송신)
  → 30 s 후 "Cannot Connect Server1! (FirstPacket)". T1 폴더 380 파일 변화 없음. (1회 실행 기준)
[CONFIRMED] T2 (설치본 C:\Program Files (x86)\AsiaSoft\EverPlanet\GameClient.exe — 사용자 선택, F: T2 와 동일 해시.
  인자 `-loginserveraddr:127.0.0.1:3392 -passport:localtest`, 환경변수 변경 없음): 127.0.0.1:3392 연결, PcFirstMessage 수신까지 진행,
  C→S 0건, 오류창 `Nmco::login-passport Error='รหัสผ่านไม่ถูกต้อง'`(비밀번호 틀림) → 종료코드 1. 무결성/런처 검사로 연결 전 종료되지는 않음.
  설치본 HShield 로그 2개 갱신, F: T2 폴더 변화 없음.
[CONFIRMED] T2 런처 인자 형식 `-loginserveraddr:<T2 IP>:3431 -passport:<TOKEN>` (-noshield 없음, 포트 3431). T2 nmcogame.dll 은 EP_LAUNCH 문자열 없음.
  EP_INTEGRITY 는 런처(EverPlanetLauncher.exe)가 .gates 를 자기 프로세스 환경에 적재해 수행하는 기능 — GameClient 자체 검사 아님.
[UNKNOWN] T2 passport 검증 위치/형식, T2 가 PqSyncTick 도 보내지 않은 이유 (우회 금지 범위, 미분석).
[UNVERIFIED] 13393 이 PrWorldSelect 값 사용인지 3392+10001 기본 규칙인지 (다른 월드 포트로 재시험하면 구분).

다음 후보: T1 기준 월드 서버(13393) 최소 구현 — 서버 선발신 PcFirstMessage → Sync → PqWorldMoveIn → PqAuthLogin → PqChaList … (T2 캡처 흐름 참고).

## [2026-09-29] T1 localhost 로그인 서버 검증 완료 + T2 캡처 기반 월드 서버(FirstPacket 이후) 정리 (실행 없음)

[CONFIRMED][완료] T1 localhost 로그인 서버 검증 완료 — EP_LAUNCH 통과 → 127.0.0.1:3392 → 로그인 프로토콜 → PrLogin → WorldList → LocalTest(1) 표시
  → 월드 선택 → 127.0.0.1:13393 접속 → FirstPacket 미수신 → "Cannot Connect Server1! (FirstPacket)". T1 재실험은 반복하지 않음.
[CONFIRMED] 로그인 서버 평문 운용(PcFirstMessage keyA==keyB → K=0)이 실제 T1 클라에서 동작 (이전 "코드상 CONFIRMED, 실행 미검증" → 실행 검증됨).

기존 T2 캡처 `analysis/net/T2-20260928-205605` 재사용 (새 실행 없음). 기존 문서 t2-live-protocol.md §3·§5·§9.3, net-message-schema.md §2·§3.2 와 일치 확인.
[CONFIRMED] T2 캡처에 World Select 이후 월드 서버 접속 구간 포함: PrWorldSelect t=85433 → closesocket #1 t=85437 → connect #2 t=85595 → PcFirstMessage t=85752.
[CONFIRMED] 월드 서버 주소 = `<T2 IP>:13431` (로그인 3431). PrWorldSelect u64 = ip4 + port u16 LE(13431) + u16 0x0101(worldId) 와 connect 목적지 일치.
  → T1 실험의 13393 은 로컬 서버가 PrWorldSelect 에 넣은 값. 포트는 PrWorldSelect 가 결정 (고정 규칙 아님, LIKELY).
[CONFIRMED] 월드 서버 첫 S→C = **PcFirstMessage** (hash 007191ca, proto-catalog 862개 중 index 1, 객체 68B, 와이어 57B) — 로그인 서버와 같은 클래스·같은 리더(0xa11b80).
  필드: [u32 0, u16 0, u8 209(국가코드 검사), u16 0(패치버전), wstr ""(패치정보), u32 keyA, u32 keyB, u8[32] 0…] ; T2 월드도 keyA≠keyB → 이후 암호화.
  로컬 월드 서버는 로그인 서버와 동일한 57B 평문 PcFirstMessage(keyA==keyB) 재사용 가능 (LIKELY — 같은 리더, 월드 접속 경로 0x7af310 도 동일 키 설정 호출).
[CONFIRMED] 월드 연결 순서 (T2 관측): PcFirstMessage → (PqSyncTick/PrSyncTick)×8 → PqSyncDateTime/PrSyncDateTime[1] → PqWorldMoveIn[1,0]/PrWorldMoveIn[0]
  → PqAuthLogin[12B]/PrAuthLogin[12B, 요청과 동일 바이트 반송] → PqChaList/PrChaList(133B) = **캐릭터 목록 화면**
  → (사용자) PqChaSelect(44B)/PrChaSelect(3258B) → PdVehicleAcquired, PdWorldBuffList, PrCsGetBalance, PrCsGetInventory, PdCsUnreadGift, PrEsaleSearch
  → **PdChaMoveZone** → C: PuNpcMapPosNotify, PuChaMoveZoneAck, PqAchvInit, PqEsaleQueryMySales, PqCsGet*, PuChaPosNotify×2, PuLeaveLog_Login
  → S: PdStatArchive, PdPortalAppear×2, (PdNpcAppear+PdNpcPosNotify)×4, **PdEnterEield[261]**, PrChangeQuickSlot×11, PdStatArchive×3,
  (PdFunEventInit+TimeChanged)×75, PdChangeLevel, (PdReactorAppear+CreatedNotify)×58, PdStatArchive, PcMonsterAppear×30, PrQuestAccept×5,
  PrAchvInit×2, PdAchvUpdateMission×2, PrEsaleQueryMySales, PrCsGetInventory, PrCsGetBalance, PdChangeLevel.
[SUSPECTED] 맵 진입 최소 집합 = PrChaSelect → PdChaMoveZone → (Ack 후) PdEnterEield (+ PdStatArchive). 나머지(Cs/Esale/FunEvent/Achv/Appear)는 선택적 — 미실험.
[UNKNOWN] PqAuthLogin 12B 의미(검증 없이 반송 가능한지), PrChaList/PrChaSelect 전체 필드 사양(3258B), PcFirstMessage 필드0/1/7 의미.

## [2026-09-29] localhost World Server 구현 계획 작성 (코드/실행 없음) — `analysis/reports/world-server-plan.md`
- 판단: T2 실서버 재접속 **불필요** — events.jsonl 에 월드 구간 S→C 원본 평문 바이트(PrChaSelect 3258 B 포함) 전부 존재.
- 방침: T2 캡처 바이트 재생 + 최소 치환 (PrAuthLogin=요청 반송, 이름만 교체). 별도 world_server.py(13393), login_server.py 변경 없음.
- 선행 오프라인 검증: T1 원본 readObject(Unicorn) 소비 검사, 캡처 내 ID 의 T1 GameDb 존재 확인(T1/T2 aaa.pk 다름 → UNKNOWN), loopback 재생.
- 단계 W1~W7, 맵 진입 최소 후보 PrChaSelect → PdChaMoveZone → (Ack) → PdStatArchive → PdEnterEield (SUSPECTED). NPC/몬스터/리액터 1차 제외.

## [2026-09-29] World Server 실행 전 오프라인 확인 (게임/서버 실행 없음) — `analysis/localtest/world-offline-check.md`
도구: tools/local_server/extract_fixtures.py, offline_check.py, world_replay_test.py (테스트 전용 프로토타입, world_server.py 아님).
신규 추출(읽기만): extracted/T1/GameDb/@th, extracted/T2/GameDb/@th. [NOTE] 기존 extracted/official·dttb-json·dttb-ids 는 K(한국 공식) 데이터.
events.jsonl sha256 실행 전후 동일.
[CONFIRMED] T2 월드 구간 817 패킷(S2C 750/C2S 67) fixtures 추출 (로컬 전용, 캐릭터명 포함).
[CONFIRMED] T1 원본 reader(Unicorn) decode 811/817 정상. 실패 6 = PrChangeQuickSlot type 2/7 (에뮬레이터 UNMAPPED, 원인 LIKELY 에뮬 한계, 실제 클라 미검증).
  W1~W6-minimal 에 쓰는 패킷은 전부 정상.
[CONFIRMED] 맵 261 → T1 MapDb n1:5 "Murain Wetlands" Map/Evergreen/B3, 리소스 B3.* 가 T1 pk_1b7f4266.chi 에 존재 (T1==T2 동일 아카이브).
[CONFIRMED] 월드 패킷이 참조하는 Item 39, ItemStatPreset 6, Skill 5, Quest 5, Npc 4, Monster 4, Reactor 7, Vehicle 1, Buff 1 — T1 누락 0 (ID 존재만, 레코드 내용 동일성 미확인).
[CONFIRMED] 재생 테스트 (T2 클라 C2S 23개 ↔ 프로토타입): 전 검사 OK, PrAuthLogin 요청 반송 == 캡처 응답 바이트, 단계 순서 == 캡처, W6 도달.
  → 서버 상태머신 일관성만 확인. T1 클라의 요청 순서/내용은 미검증.
치환 필수: PcFirstMessage(키 0). 생성: PrSyncTick. 반송: PrAuthLogin(LIKELY). 나머지 최소 집합은 캡처 바이트 그대로.
[SUSPECTED] PdChaMoveZone 이 PqEsaleSearch 에 의존 여부 → fallback 타이머 필요. W6 최소 집합 충분성. 계정 불일치(PrLogin 기본 객체 vs T2 캐릭터) 영향 UNKNOWN.

## [2026-09-29] World Server W1 구현 + 실제 T1 GameClient 검증 (02:17)
신규: tools/local_server/world_server.py (13393, W1 만 구현). login_server.py 의 Log/recv_frame 재사용. fixtures/T2-world.json 읽기 전용.
송신 구분: PcFirstMessage=gen(keyA==keyB, 캡처본은 keyA≠keyB 라 치환 필수), PrSyncTick=gen(현재 epoch ms), PrSyncDateTime=fixture(캡처 원본 8 B).
사전 Python loopback(임시 포트 33939): W1 SUCCESS.
로그: logs/world-20260929-021714.log, login-20260929-021714.log, client-20260929-021728.log, 스크린샷 analysis/localtest/W1-shot1.png.
[CONFIRMED] T1 GameClient (EP_LAUNCH 수동, -loginserveraddr:127.0.0.1:3392) → 로그인 → 월드 선택 클릭 → 127.0.0.1:13393 연결
  → PcFirstMessage(57 B) 수락 → PqSyncTick/PrSyncTick ×8 → PqSyncDateTime/PrSyncDateTime → **PqWorldMoveIn(9 B) 전송** = W1 SUCCESS (1회 실행).
  → 월드 서버에서도 평문(K=0) 운용이 실제 클라에서 동작 (로그인 서버에 이어 월드 연결도 실행 검증).
[CONFIRMED] PrWorldMoveIn 미응답 시 연결 후 약 30.8 s 에 클라 메시지창 `WorldMoveIn: "PrWorldMoveIn is not found!"` → 확인 후 종료코드 0 (정적 분석 문자열과 일치).
[NOTE] T1 PqWorldMoveIn 페이로드 = [u32 0, u8 0] — T2 캡처는 [1, 0]. 첫 u32 의미 UNKNOWN (월드/채널/로그인 응답 값에서 유래 가능 — SUSPECTED).
다음: W2 (PqWorldMoveIn → PrWorldMoveIn fixture [0]).

## [2026-09-29] World Server W2 구현 + 실제 T1 GameClient 검증 (02:22)
변경: world_server.py 에 W2 분기만 추가 (W1 로직 유지). 신규: tools/local_server/world_selftest.py (단계별 송신 메시지 오프라인 검증).
[CONFIRMED] 사전 검증: 캡처 PrWorldMoveIn = `a6 16 0f 3c 00 00 00 00` (8 B, hash 3c0f16a6) == 스키마 직렬화(+c u32 result=0) 바이트 동일, T1 reader 8/8 소비, 값 [0].
  W1 메시지(PcFirstMessage gen, PrSyncTick gen, PrSyncDateTime fixture=스키마 동일)도 ALL OK. loopback(33939): W2 SUCCESS.
로그: logs/world-20260929-022205.log, login-20260929-022205.log(동시각), client-*.log(02:22), 스크린샷 analysis/localtest/W2-shot1.png.
[CONFIRMED] 실제 T1: PqWorldMoveIn(9 B, [0,0]) → PrWorldMoveIn(fixture 8 B) 전송 → 128 ms 뒤 **PqAuthLogin(16 B)** 전송 = W2 SUCCESS (1회 실행).
[CONFIRMED] PrWorldMoveIn 수신 후 클라 화면이 **캐릭터 선택 화면**으로 전환 (빈 슬롯 4개 "New Character", 1/2 페이지, "2차 비밀번호 관리" 버튼 표시).
  [USER_OBSERVED] 단, UI 는 **활성화되지 않음**: 어떤 UI 클릭에도 입력 피드백 없음, 캐릭터 생성 버튼 없음, 뒤로가기·2차 비밀번호 관리 버튼 작동 안 함
  → PrAuthLogin 대기 상태로 판단. "UI 정상 활성화"로 보지 않는다.
[NOTE] T1 PqAuthLogin 페이로드 = `00000000 7f000001 7ee70000` → [u32 0, IPv4 127.0.0.1, u16 0xe77e=59262 = 이번 월드 연결의 클라 로컬 포트, u16 0].
  T2 캡처 `01000000 <사설IP> <u16>` 와 같은 형식으로 보임 → 필드 = (u32, 클라 로컬 IP, 클라 로컬 포트) LIKELY. 첫 u32 는 T2=1/T1=0 (PqWorldMoveIn 첫 u32 와 같은 차이).
[USER_OBSERVED] 월드 연결 약 34 s 후 종료(코드 0)는 **사용자가 직접 창을 닫은 것** — 오류창/자동 종료 아님. W2 종료 원인으로 해석하지 않는다.
다음: W3 (PqAuthLogin → PrAuthLogin).

## [2026-09-29] World Server W3 구현 + 실제 T1 GameClient 검증 (02:28)
변경: world_server.py 에 W3 분기만 추가 (W1/W2 유지). world_selftest.py 에 W3 케이스 (PrAuthLogin fixture 16/16 소비 OK).
[CONFIRMED] 정적 확인 (T1 핸들러 0x5839e0): PrAuthLogin `+c==0` → 메시지 보관 후 0x58ada0 호출 / `+c≠0` 이고 `+e≠0` → 0x58ada0 /
  `+c≠0, +e==0` → 정상 경로 (전역 [0xeb2779]==[0xe7f1f1] 이면 +0x10 을 연결객체+0x110 에 저장). 0x58ada0 의미는 2차 비밀번호 계열 LIKELY.
  → T1 PqAuthLogin 첫 바이트가 0 이라 단순 반송하면 +c=0 경로가 됨 → **캡처 PrAuthLogin 바이트 그대로 전송** (+c=1,+d=0,+e=0, 뒤 8 B 는 T2 클라 IP/포트).
  IP/포트가 T1 과 달라도 되는지는 UNKNOWN (이번 실행에서는 문제 증상 없음).
로그: logs/world-20260929-022802.log, login(동시각), client-*(02:28), 스크린샷 analysis/localtest/W3-shot1.png. loopback(33939) W3 SUCCESS.
[CONFIRMED] 실제 T1: PqAuthLogin(16 B, `00000000 7f000001 <클라포트> 0000`) → PrAuthLogin(fixture 16 B) → **즉시(같은 ms) PqChaList(4 B, 페이로드 없음)** = W3 SUCCESS (1회).
  PqChaList 이후 약 114 s 동안 추가 요청 없음 (PrChaList 대기로 보임).
[OBSERVED] PrAuthLogin 후 캐릭터 선택 화면 변화: 페이지 표시 1/2 → **2/3**, 슬롯 4개가 자물쇠 아이콘만 표시("New Character" 문구·X 버튼 없음) (스크린샷).
  [USER_OBSERVED] PrAuthLogin 이후 UI 클릭에 대한 시각적 입력 피드백은 확인되었으나, 캐릭터 생성/슬롯 선택/2차 비밀번호 관리 등 실제 기능은 진행되지 않았다.
  이는 PrChaList가 아직 제공되지 않은 상태와 관련될 가능성이 있으나 원인은 확정하지 않는다. 클라이언트는 PqChaList 전송 후 PrChaList를 대기했다.
  (세부: 버튼 눌림/색상 변화 있음, 캐릭터 생성 버튼 미표시, 슬롯 클릭 시 시각 반응만, 페이지 이동 버튼은 동작(2/3 표시는 사용자 조작 결과), 창 X 버튼 정상)
[USER_OBSERVED] 클라 종료(128 s, 코드 0)는 사용자가 창 X 로 직접 닫은 것 — 자동 종료 아님.
[CONFIRMED] W3 성공 기준 충족: PqAuthLogin 16 B → PrAuthLogin 16 B → PqChaList 4 B → PrChaList 대기.
다음: W4 (PqChaList → PrChaList).

## [2026-09-29] World Server W4 구현 + 실제 T1 GameClient 검증 (02:34)
변경: world_server.py 에 W4 분기만 추가 (W1~W3 유지) + 로그용 클래스명 보강(862 카탈로그 fallback, 응답 로직 무관). world_selftest.py 에 W4 케이스.
[CONFIRMED] 사전 검증: 캡처 PrChaList 1개, 133 B (len 필드 = hex 길이), hash 65ede578, T1 reader 133/133 소비.
  fixture replay(33939): 수신 PrChaList 가 캡처와 바이트 동일, 캡처 T2 클라의 다음 요청 = PqChaSelect → W4 SUCCESS (서버 로직 기준).
로그: logs/world-20260929-023425.log, login(동시각), client-*(02:34), 스크린샷 analysis/localtest/W4-shot1.png (캐릭터명 노출 — 로컬 전용).
[CONFIRMED] 실제 T1: PqChaList(4 B) → PrChaList(fixture 133 B, 같은 ms).
[OBSERVED] 화면 (스크린샷): 1번 슬롯에 캡처 캐릭터 표시 — 이름, "Lv.9 수습 마법사", 위치 문구(에버그린 보네리움 천문대), X(삭제) 버튼, 캐릭터 3D 모델(장비 포함),
  **"게임 시작" 버튼 표시**. 나머지 3 슬롯 자물쇠, 페이지 1/3. 캐릭터 생성 버튼은 화면에서 확인 안 됨.
  [NOTE] 슬롯 위치 문구는 n1:1(보네리움 천문대)인데 PdChaMoveZone 캡처값은 261(n1:5 Murain Wetlands) — 관계 UNKNOWN.
[CONFIRMED] PrChaList 후 약 15 s 뒤 클라가 보낸 다음 요청 = **PqWorldLeave** (hash 05a04686, 4 B, 페이로드 없음; 카탈로그 index 523, T2 캡처에 없음).
  PqChaSelect 는 오지 않음. 어떤 UI 조작이 PqWorldLeave 를 발생시켰는지 미확인.
  이후 57.3 s 클라 종료(코드 0) = 사용자가 X 로 직접 닫음.
[CONFIRMED][USER_OBSERVED] W4 핵심 패킷 검증 성공: PrChaList 133 B → T1 클라이언트가 실제 캐릭터 데이터/닉네임/레벨을 UI 에 표시
  (사용자가 기존 프리서버에서 만든 마법사 캐릭터, 닉네임, 레벨 8 로 확인; 스크린샷 문구는 "Lv.9" 로 보임 — 표기 차이 미확인).
[USER_OBSERVED] 단, UI 의 캐릭터 선택/생성 기능은 아직 정상 동작하지 않음:
  게임 시작 버튼 표시 / 캐릭터 생성 버튼 표시되나 눌러도 생성창 진입 안 함 / 슬롯은 클릭 전부터 눌린 색이고 실제 선택 상태로 진행 안 함 /
  뒤로가기 작동 안 함 / 2차 비밀번호 버튼은 첫 클릭에 설정 화면 표시, 두 번째에는 작동 안 함. 종료는 사용자가 X 로 직접 닫음.
[CONFIRMED] PqWorldLeave 시점: 두 로그를 월드 TCP 연결 시각으로 정렬(월드 34.432 ↔ probe 17.204, 오차 ±0.25 s) →
  PqWorldLeave = probe 기준 ≈32.6 s, 프로세스 종료 57.3 s / 연결 종료 ≈57.0 s → **종료보다 약 24.5 s 먼저 발생**, 종료 과정에서 나온 것 아님.
  어떤 UI 조작이 발생시켰는지는 미확인 → 캐릭터 선택 실패의 원인으로 해석하지 않는다.

## [2026-09-29] W5 사전 관찰 실행 (02:40, 서버 = W1~W4 그대로, W5 미구현)
목적: PrChaList 이후 T1 이 어떤 조건에서 PqChaSelect 를 보내는지 관찰. 사용자에게 동작 순서(대기→슬롯→게임 시작→뒤로가기→X)를 요청.
로그: logs/world-20260929-024027.log, login(동시각), client-20260929-0240*.log. 자동 스크린샷 루프는 **백신(AMSI)이 스크립트를 악성으로 차단** → 스크린샷 없음 (우회하지 않음, 스크립트 삭제).
[CONFIRMED] T2 캡처: PrChaList(87758) ~ PqChaSelect(119898) 사이 C→S 패킷 **0개** → T2 에서 슬롯 선택은 클라 로컬 동작, PqChaSelect 는 게임 시작 시 전송(LIKELY).
  T2 PqChaSelect = 44 B 페이로드, 거의 전 바이트 비0 (토큰/해시 형태, 의미 UNKNOWN).
[CONFIRMED] 이번 T1 실행: PrChaList 후 약 8 s 에 **PqUserPin2Check** (hash 1da13b1f, 36 B = 32 B 페이로드, 해시 형태; 카탈로그 index 516) 1건만 전송.
  PqChaSelect·PqWorldLeave 없음. 그 뒤 응답 대기 상태로 연결 유지, 클라 종료 probe 68.3 s (종료 원인·눌린 버튼은 사용자 확인 필요).
[NOTE] PqUserPin2Check 페이로드는 사용자가 입력한 2차 비밀번호에서 유래했을 수 있음 → 로컬 로그에만 두고 문서에 값 기록 금지.
[결정] PqChaSelect 미관측 → T2 PqChaSelect 와 비교 불가 → **W5(PrChaSelect 응답) 미구현** (추측 구현 금지 조건).

## [2026-09-29] W5 관찰 결과 확정 + T2 캡처의 2차 비밀번호 packet 확인 (실행 없음)
[USER_OBSERVED] 02:40 실행 UI: 슬롯 클릭 → 실제 선택 안 됨 / **게임 시작 클릭 → 2차 비밀번호 입력창 표시** / 비밀번호 입력 후 피드백·진행 없음 /
  게임 시작 재클릭 시 입력창 다시 안 뜸 / 뒤로가기·2차 비밀번호 설정 작동 안 함 / 사용자가 직접 강제 종료 (자동 종료 아님).
[CONFIRMED] 현재 흐름:
  PrChaList
  → 캐릭터 정보 표시 성공
  → 게임 시작 클릭
  → PqUserPin2Check (36 B, hash 1da13b1f, 페이로드 b32)
  → 현재 서버 응답 미구현
  → PqChaSelect 는 아직 관찰되지 않음
  → W5 를 PqChaSelect 로 정의하지 않고 "PqUserPin2Check → 서버 응답" 분석/재현 단계로 재정의. world_server.py 에 2차 비밀번호 응답 미구현(임의 구현 금지).
[CONFIRMED] T2 캡처(843 패킷 전체) 검색: **PqUserPin2* / PrUserPin2* 패킷 0건**. 인증 관련은 로그인 구간 S→C PcKeyAuthRequest(t=40723, 4 B) 1건뿐, 클라 응답 없음.
  T2 클라는 PrChaList(87758) → (C→S 0건) → PqChaSelect(119898) 로 바로 진행 → **T2 에서는 2차 비밀번호 확인 과정 자체가 없었음**.
  → PqUserPin2Check 의 대응 응답(PrUserPin2Check, hash 10215e5e, 카탈로그 index 697, 스켈레톤 b12)은 캡처로 재현할 수 없음 (구조는 정적 카탈로그의 기본 경로만, 의미 UNKNOWN).
[UNKNOWN] T1 만 2차 비밀번호를 요구하는 원인. 후보(미검증): 로그인 서버 PrLogin(클라 기본 객체 사용 — T2 PrLogin 과 필드 다름),
  PrAuthLogin +d(캡처값 0 → 핸들러가 연결객체+0x80 쪽으로 전달), 전역 [0xeb2779]/[0xe7f1f1] 비교. 정적 분석으로 확인 필요.

### [2026-09-29] T1/T2 차이 정리 — PrChaList 이후 다음 단계
T2 정상 캡처:   PrChaList → 약 32초 → PqChaSelect → PrChaSelect
T1 로컬 테스트: PrChaList → 사용자가 게임 시작 클릭 → PqUserPin2Check → 대응 서버 응답 없음 → PqChaSelect 미발생
[CONFIRMED] T2 캡처에는 PqUserPin2*/PrUserPin2* 가 전혀 없음 → **PIN2 request/response 는 현재 캡처만으로 재현 불가능**.
결정: PrUserPin2Check 추측 구현 금지, 임의의 b12 응답 생성 금지. 다음은 "왜 같은 PrChaList 후 T1/T2 가 다른 단계로 가는가" 정적 분석.

## [2026-09-29] PIN2 분기 정적 분석 (실행 없음) — `analysis/reports/pin2-gate.md`
[CONFIRMED] T1 게임 시작 함수 0x583340: `arg≠0 && 0x659500()≠0` 이면 PIN2 입력창(0x587940, 입력 콜백 0x587a50 → PqUserPin2Check), 아니면 PqChaSelect 생성.
  0x659500 = 세션 객체([0xea4614]) +0x20 보호 저장 1바이트(PIN2 플래그) 읽기.
[CONFIRMED] 세션+0x20 쓰기 = 보호쓰기 0xaf5bb0 호출 80곳 전수: 0x6570c0(PrLogin 처리 0x43d93b 에서 호출), 0x657490(PrUserPin2* 처리 5곳), 0x586edf(PrUserPin2Register 처리, 값 1).
  → 최초 값은 PrLogin 처리에서만 설정.
[CONFIRMED] PrLogin → 세션 매핑: **PrLogin +0x28 u8 → 표 0xe7b180[raw] → 세션+0x20 (PIN2 플래그)** (그 외 +0x1c,+0x20,+0x24,+0x26,+0x2c,+0x30,+0x32 → 세션 필드).
[CONFIRMED] 값: T2 캡처 PrLogin +0x28 raw=186 → 플래그 0 / 로컬 PrLogin(클라 기본 객체) +0x28 raw=0 → 플래그 79(≠0). 표에서 0 이 되는 raw 는 186 하나.
[LIKELY] 이것이 PrChaList 후 T1(PqUserPin2Check) / T2(PqChaSelect) 가 갈리는 원인 — 코드 경로와 두 관측이 모두 일치.
[LIKELY] T2 도 같은 분기 (패킹본이라 해당 주소 정적 대조는 UNKNOWN; 같은 빌드 + 런타임 6곳 코드 일치 + 캡처 결과가 예측과 일치).
[CONFIRMED] 이 분기가 참조하는 값은 서버 메시지뿐 — GameDb/Profile/설정/실행 인자는 이 함수들에서 참조 안 함 (전역 영향 전체 배제는 아님).
[UNKNOWN] PrLogin +0x28 의 명칭(PIN2 필요/등록 여부로 보임), 0x8c7e30 캐릭터 검사 의미.
제안(미실행): login_server PrLogin +0x28 raw 만 T2 캡처값 186 으로 치환 → PIN2 없이 PqChaSelect 기대. PrUserPin2Check 응답은 계속 만들지 않음.

## [2026-09-29] 인과관계 검증 실험: PrLogin +0x28 = 186 (02:53) — "PIN2 우회 구현"이 아니라 분기 인과 검증 실험
변경(로컬 테스트용 login_server 만): messages.pr_login(f28=...) + login_server `--prlogin-f28 N` (기본값 없음 = 기존 동작 그대로).
  PrLogin 와이어 offset 47 (계정명 'localtest' 기준) 한 바이트만 0 → 186 (T2 실서버 캡처값). 원본 reader 검증: 다른 필드 변화 없음, 151/151 소비, +0x28=186.
  로그 첫 줄에 원래값/변경값 기록. 월드 서버는 W1~W4 그대로 (PqChaSelect 가 와도 응답 안 함). PrUserPin2Check 응답 미구현 유지. 원본/T2/GameClient 무수정.
로그: logs/login-20260929-0253*.log, world-20260929-025305.log, client-*(02:53).
[CONFIRMED] 패킷 순서 (probe 시각 기준, 두 로그를 월드 연결 시각으로 정렬, 오차 ±0.25 s):
  PrLogin(151 B, +0x28=186) → … → PrChaList(133 B) 21.41 s → **PqWorldLeave(4 B) 24.08 s** (PrChaList 후 2.7 s) → 연결 종료 34.05 s → 프로세스 종료 34.45 s (코드 0, 오류창 관측 없음).
[CONFIRMED] **PqChaSelect 미발생. PqUserPin2Check 도 미발생.** PrChaList 후 C→S 는 PqWorldLeave 1건뿐.
[UNKNOWN] 이번 실행에서 사용자가 "게임 시작"을 눌렀는지, PqWorldLeave 를 낸 조작, 34.45 s 종료가 사용자 조작인지 — 사용자 확인 필요.
[판정] 가설 "PrLogin +0x28=186 → PIN2 플래그 0 → PqChaSelect" 는 이번 실행으로 **확인되지 않음(미검증 유지)**. 반증도 아님 — 게임 시작 조작 여부 미확인.

## [2026-09-29] 방향 전환: T1 localhost 복원 중단 → T1/T2 실서버 read-only 관찰 캡처 — 계획 `analysis/reports/capture-plan-T1T2.md`
- T1 localhost 의 PIN2 / PrLogin +0x28=186 인과 실험은 **중단** (미검증 상태로 보존, 결론 없음).
- 목표: "실제 정상 플레이에서 어떤 행동이 어떤 패킷/서버 응답을 만드는가" 확정 → 이후 localhost 복원에 사용.
- 금지: 원본/T2 수정, EP_INTEGRITY 변경, 패킷 주입·변조, localhost 서버, +0x28 실험, PIN2 우회, 기존 캡처 덮어쓰기.
- 조사 결과: nettrace 는 T1(--launcher PlayEverPlanet.exe)·T2(--wait GameClient.exe) 모두 지원, 같은 events.jsonl 형식.
  기존 T1 실서버 캡처(T1-20260928-204328)는 WorldSelect(정원초과)까지만 — ChaList 이후 없음. 세션 비교 도구 없음(신규 필요).
  [NOTE] net_analyze 의 id 교차참조 기준(analysis/dttb-csv/ids.tsv)은 K 데이터 → T1/T2 추출본 기준 옵션 필요.

## [2026-09-29] T1-1 실서버 캡처 (read-only) — 세션 `analysis/net/T1-20260929-030325` (03:03, 약 465 s)
방식: `nettrace.py run --set T1 --launcher EverPlanet_Free_Server\PlayEverPlanet.exe` (UAC), localhost 서버 미사용, 주입·변조 없음. 목록: analysis/net/sessions.md.
[CONFIRMED] 품질: code-match 후 게임 훅 설치, pkt 1876 (C2S 553 / S2C 1323), 104 클래스, **decode 1876/1876 정상**, t 단조 증가, hex 길이 = len 전부,
  최대 49 169 B (PdCsSendProductsInfo). events.jsonl sha256 기록(analysis/net/.T1-20260929-030325.events.sha256), decode 후에도 동일.
  기존 T2-20260928-205605 파일 수정시각 변화 없음.
[NOTE] code-mismatch 1건(t=301988): 두 번째 attach 스크립트가 이미 훅된(e9 jmp) 코드를 보고 훅을 생략한 기록 — 이중 훅 방지, 패킷 누락 아님(LIKELY).
[NOTE] **mark 0개** (marks.txt 비어 있음) → 행동 구간은 패킷 시퀀스로만 구분 가능.
[NOTE] 게임이 T1 폴더에 쓴 파일: Cspi.dat 생성, Profile\kr\ep.xml 변경 (클라/런처 자체 동작, 도구가 쓴 것 아님).
[CONFIRMED] 관측 흐름 (값 해석 없이 순서만):
  월드 연결 후 PqWorldMoveIn(45 B) → PrWorldMoveIn → PqAuthLogin → PrAuthLogin + **PrUserPin2Check(16 B, 요청 없이 서버 선송신)** → PqChaList → PrChaList(157 B)
  → PqUserPin2Register(36)/PrUserPin2Register → PqWorldLeave/PrWorldLeave → WorldList → WorldSelect(PrWorldSelect 53 B) → 재접속 … (2회 반복)
  → PqUserPin2Check(36)/PrUserPin2Check ×2 → **PqChaSelect(48 B) → PrChaSelect(3879 B) + PdChaMoveServer(49 B)** → PqEsaleSearch
  → 새 연결(포트 3395) PcFirstMessage → Sync ×8 → **PuChaEnterServer(41 B) → PdChaMoveZone(62 B)** → PuChaMoveZoneAck … → 맵 진입
  → NPC(PuNpcInteractHello/Action, PdNpcInteractResponse), PqQuestReport/PrQuestReport, PqQuestAccept/PrQuestAccept, 전투(PuCharUseSkill_Dd, PdStatArchive, PdItemSpawn, PdChangeLevel),
  PqItemGet/PrItemGet, PqSchoolSkillLearn, PuEnterPortal → PdChaMoveZone(73 B), PqShopBuy/Sell, PqInvenUse, PqChaOut/PrChaOut → PqChaList → 재진입, PqChannelInfo/PuTransferChannel, 종료.
[NOTE] T2 와의 차이 후보 (비교 도구 전, 관찰만): T1 실서버는 PrChaSelect 뒤 PdChaMoveServer 로 별도 게임 서버(포트 3395) 재접속 → PuChaEnterServer → PdChaMoveZone.
  T2 캡처는 같은 월드 연결에서 PrChaSelect → PdChaMoveZone. PrWorldSelect 길이 T1 53 B / T2 17 B, PqWorldMoveIn T1 45 B / T2 9 B. (해석·확정은 비교 단계에서)
[USER_OBSERVED] T1-1 행동 대응 (사용자 확인): **PqUserPin2Register = 2차비밀번호 신규 등록**, **PqWorldLeave = 캐릭터 선택 화면에서 뒤로가기**.
  (앞선 localhost 실행의 PqWorldLeave 들도 같은 조작일 가능성 — 해당 실행에서는 미확인으로 유지)
[결정] T1-1 캡처는 범위가 넓지만 그대로 보존·분석 대상으로 사용 (재캡처 안 함).

## [2026-09-29] T2-A 실서버 캡처 (read-only) — 세션 `analysis/net/T2-20260929-031832` (03:18, 약 189 s)
방식: `nettrace.py run --set T2 --wait GameClient.exe` (UAC) + 사용자가 T2 런처로 정상 로그인. 주입·변조 없음. (직전 시도 T2-20260929-031614 = 실행 직후 X 종료, 24 pkt, 보존)
[CONFIRMED] 품질: code-match 후 훅, pkt 1554 (C2S 238 / S2C 1316), decode 1548/1554 (실패 6 = PrChangeQuickSlot, 기존과 동일 에뮬 한계), t 단조, hex 길이 일치,
  events sha256 기록·decode 후 동일. 설치본 변경 = HShield 로그 2개(정상 동작), F: T2 폴더 변경 없음.
[CONFIRMED] mark 텍스트는 UTF-8 로 정상 저장 (콘솔 출력만 깨짐).
[CONFIRMED][주의] **mark 시점이 실제 행동보다 늦음** — "캐릭터 목록 표시" t=45236 (PrChaList 는 이미 t=27134), "게임 시작" t=67285 인데 실제 PqChaSelect t=55843 (11.4 s 앞섬),
  "월드 진입 완료" t=147862 인데 실제 PdEnterEield t=56552 (≈91 s 앞섬). → 이 세션에서 mark 는 행동 경계로 쓰지 않고 패킷 시퀀스로 구분.
  원인: 사용자 입력 → Claude 가 mark 명령 실행까지의 지연 + 행동이 mark 확인 전에 수행됨.
[CONFIRMED] 관측 흐름: 로그인(PqLogin 78 B → PrLogin 159 B → PcKeyAuthRequest) → WorldList/Select(PrWorldSelect 17 B) → 월드 연결
  → PqWorldMoveIn(9 B) → PrWorldMoveIn → PqAuthLogin → PrAuthLogin → PqChaList → PrChaList(133 B) → **PqWorldLeave(뒤로가기로 보임, 미확인)** → 재선택·재접속
  → PqChaSelect(48 B, t=55843) → PrChaSelect(3258 B) → 부가 5종 → PrEsaleSearch + PdChaMoveZone(73 B) → Ack → PdStatArchive, 포털·NPC, **PdEnterEield**, 퀵슬롯, FunEvent, 리액터, 몬스터 …
  → 이후 사용자 플레이(스킬 전투, 리액터 상호작용 PqReactorTrigger, NPC 대화, 버프). **PqUserPin2*/PrUserPin2* 없음**, PdChaMoveServer 없음 (같은 월드 연결에서 진입).
  → 09-28 T2 캡처의 월드 진입 순서와 같은 형태 (세부 비교는 net_compare 단계).

## [2026-09-29] T1-1 vs T2-A 비교 (수동, 도구 설계 전) — `analysis/reports/compare-T1-1-vs-T2-A.md`
[CONFIRMED] 로그 구조 동일 (events.jsonl ↔ decoded.jsonl 1:1). 단 **T2-A 는 sock connect 미기록** → 연결 구분은 PcFirstMessage + 첫 요청으로.
[CONFIRMED] 서버 구성: T1 = login → world(×3) → **game(3395)**(×2) / T2 = login → world(×2). T1 은 PrChaSelect + PdChaMoveServer → 게임 서버 재접속 → PuChaEnterServer → PdChaMoveZone.
[CONFIRMED] T1 실서버는 토큰 블록 [1, 32, 64자] 사용: PrWorldSelect 53 B / PqWorldMoveIn 45 B / PdChaMoveServer 49 B / PuChaEnterServer 41 B. T2 는 PrWorldSelect 17 B([…,0]) / PqWorldMoveIn 9 B.
[CONFIRMED] T1 맵 진입(2회)에 **PdEnterEield 없음**, PrChangeQuickSlot·FunEvent·부가 5종·PrEsaleSearch 도 없음. 맵 T1=257(n1:1) / T2=261(n1:5). PdChaMoveZone T1 62 B(14 필드) / T2 73 B(16 필드).
[CONFIRMED] PrLogin T1 1689 B(437 필드) / T2 159 B(52 필드). **+0x28 은 T1·T2 모두 186.**
[CONFIRMED] PIN2: T1 = 월드 인증 뒤 PrUserPin2Check 서버 선송신(매 입장), 게임 시작 시 PqUserPin2Check→Pr→PqChaSelect, 사용자 등록 1회. T2 = PIN2 없음, 로그인 때 PcKeyAuthRequest.
[LIKELY] T1 실서버 PIN2 경로 원인은 +0x28 이 아니라 등록된 PIN2 / 선송신 PrUserPin2Check (0x657490·0x586edf 경로).
[NOTE] 한쪽에만 있는 클래스 다수는 사용자 행동 차이(T1 퀘스트·상점·포털 / T2 리액터·버프) → 서버 차이로 단정 안 함.
비교 도구 필요 기능 확정: 연결 레이블, 앵커 기반 구간 정렬, 반복 접기, 구간별 클래스 집합, 같은 클래스 길이/필드 비교(비민감), 마스킹, 세트별 ID 기준.

## [2026-09-29] net_compare.py 구현 + T1-1 vs T2-A 실행 (추가 캡처 없음) — `analysis/net/compare/T1-20260929-030325__T2-20260929-031832/compare.md|json`
도구: `python tools/net_compare.py <T1 세션> <T2 세션> [--out DIR]` (신규, 기존 net_analyze 등 무수정). 인자 세트 검사(1번째 T1, 2번째 T2), 세션 폴더 안 출력 거부.
범위(7항목): 연결 레이블(PcFirstMessage + 첫 C2S) / 앵커 구간(mark 는 보조) / 반복·잡음 접기 / 구간 종류별 클래스 집합 / 같은 클래스 길이·레이아웃·상수값(마스킹) + 공통 구조 탐색 / 마스킹 / 세트별 ID 대조(extracted/T1|T2).
[CONFIRMED] 원본 무결성: 두 세션 events/decoded sha256 실행 전후 동일, 저장 해시와 일치.
[CONFIRMED] 연결: T1 login→world×3→game×2 / T2 login→world×2. 선택→진입 경로: T1 = CHA_SELECT → MOVE_SERVER(PdChaMoveServer) ⇒ [새 game 연결] SERVER_ENTER(PuChaEnterServer) → ZONE_ENTER (2회, 2번째는 game→game),
  T2 = CHA_SELECT → ZONE_ENTER 같은 연결.
[OBSERVED] 길이-접두 블록 [1, 32, <hex:64>] 은 T1 의 PrWorldSelect/PqWorldMoveIn/PdChaMoveServer/PuChaEnterServer 에서만 관찰 (의미 추정 안 함).
  값 재사용: PrWorldSelect[4]→PqWorldMoveIn[3] 3회, PdChaMoveServer[3]→PuChaEnterServer[2] 2회, PrWorldSelect[1]→PdChaMoveServer[0](i64) 1회.
[OBSERVED] 구간별: LOGIN 에 T2 만 PcKeyAuthRequest / CHA_SELECT 에 T2 만 부가 7종 (T1 은 PqEsaleSearch 가 MOVE_SERVER 구간에 있음) / ZONE_ENTER 에 T2 만 PdEnterEield·PrChangeQuickSlot·FunEvent 등.
[OBSERVED] ID: T1 자기 세트 누락 0. T2 ItemTable 2, ReactorTable 1073741835/42 누락 = POS 위치 추출 오탐 LIKELY (런타임 핸들 형태).
[한계] 소켓 id 없음(동시 연결 구분 불가), ZONE_ENTER 종료 휴리스틱(진입 C2S 목록 + 5 s), PLAY 내부 미분할, 구간 정렬은 종류 이름 기준(반복 회차 짝 임의),
  상수값 비교는 위치 기준(조건부 필드 뒤는 어긋남), 마스킹은 규칙 기반(외부 공유 전 검토 필요), ID 는 존재만(T1/T2 이름 없음, Map 만 이름).
다음: 사용자 결과 확인 후 추가 T2 캡처.

## [2026-09-29] T2 기존 캡처 기준 행동↔패킷 대응 분류 (추가 실행 없음) — `analysis/reports/t2-action-mapping.md`
T2-B 캡처 세션 `T2-20260929-191400` (19:14, 3257 pkt, mark 7개, 정상 end) → 사용자 요청으로 **분석 보류**, 보존만 (events sha256 = analysis/net/.T2-20260929-191400.events.sha256, decode 안 함).
주 자료 T2-20260928-205605, 보조 T2-A. T1-1 은 참고 후보로만.
[CONFIRMED] 전투 체인 (3회 동일, 대상 인스턴스 id 연결): PuCharUseSkill_Dd → PdChangeLevel(27) → PdStatArchive → PdIntelChangeState → PdChangeLevel(36, exp) → PdItemSpawn×0~2 → PdSkillCast → PcZoRemove.
[CONFIRMED] 드롭 생성 = 처치 응답 묶음 안 PdItemSpawn (드롭표 일치). 줍기는 T2 미관측.
[CONFIRMED] 리액터 채집 (T2-A 2회): InteractWithReactor → PqReactorTrigger/Pr → PdReactorRemovedNotify + PdItemGet(231003900/231003901) + PdQuestUpdateMission(quest 39).
[OBSERVED 1회] NPC 대화: PuNpcInteractHello → PdNpcInteractResponse(392) → PuNpcInteractAction(u64, 하위 4B=npc 인스턴스) … Action 0 (종료 LIKELY).
[LIKELY] 진입 시 PrQuestAccept×5 (요청 없음) = 보유 퀘스트 전송. PqQuestAccept/Report, 상점, 포털 이동, 줍기 = T2 미관측.
T2-B 대상: NPC 대화 반복·선택/종료, 퀘스트 수락, 퀘스트 보고, 줍기, 상점, 포털 (+선택: 소모품). 재캡처 불필요: 전투, 드롭 생성, 채집, 퀘스트 진행 갱신, 리스폰.

## [2026-09-29] T2-B 세션 decode + 행동↔패킷 분석 (새 캡처·재실행 없음) — `analysis/reports/t2-action-mapping.md` (갱신)
decode: `nettrace.py decode analysis/net/T2-20260929-191400` → 3245/3257 정상 (실패 12 = PrChangeQuickSlot). events sha256 전후 동일(저장 해시 일치).
비교: `net_compare.py T1-1 T2-B` → analysis/net/compare/T1-20260929-030325__T2-20260929-191400/. T2 QuestTable 을 dttb_emu 로 T2 세트에서 읽어 대조(39, 64).
[주의] mark 순서와 실제 패킷 순서 다름: 보고(퀘스트 39) t=245441 → 수락(퀘스트 64) t=265462.
[CONFIRMED] NPC 대화 시작: PuNpcInteractHello[npc] → PdNpcInteractResponse → Action[npc,04] → 같은 Response 재전송 (6/6, NPC 3종).
[CONFIRMED] Select[npc] → Response(상태 "start"→"First") → PdChaMoveScene (열기구, npc 4010044). Select 상위 4B=선택지 번호 LIKELY.
[DISPROVEN] Action 0 = 대화 종료 (대화 도중 반례 2). 종료 전용 패킷 UNKNOWN.
[CONFIRMED] Action u64 하위 4B = 현재 npc 인스턴스 또는 0. 바이트4 04/06/05/00 = 대화창 종류 LIKELY (06=보고, 05=수락 직전; T1 PdNpcInteractAction S2C 의 같은 코드와 일치).
[CONFIRMED] 퀘스트 수락 PqQuestAccept[64,""] → PrQuestAccept[64,…] (126 ms). 진입 자동 PrQuestAccept 는 같은 레이아웃, 앞선 Pq 유무로 구분, 포털 존 진입 때는 재전송 없음.
[CONFIRMED] 퀘스트 보고: PdQuestShowDialog[39] (미션 충족 뒤 보고 NPC 4010006 대화에서만) → PqQuestReport[0,39,1] → PrQuestReport[0,39,…] + PdChangeLevel(9→10 LIKELY) + PdItemGet(201012601 = QuestTable 39 b37 보상) + PdStatArchive.
  PqQuestReport[2]=보상 선택 번호 LIKELY. 퀘스트 아이템 회수 메시지 UNKNOWN. T1 PrQuestReport 는 보상 포함 59~77 B, T2 는 36 B + 별도 메시지.
[CONFIRMED] PdChaMoveScene = NPC 선택으로 시작하는 같은 맵 안 연출 이동 (Progress float [x,y,z,0→1] 1 s 주기 ×34 ↔ PdChaMoveSceneEnd, 맵 전환 없음). SceneEnd 의미 UNKNOWN.
[CONFIRMED] 드롭 줍기 (3회): PqItemGet[바닥 인스턴스] → PdItemGet → PdItemGet(아이템) → PcZoRemove → PrItemGet. 포털 (1회): PuEnterPortal[0x60000008] → PdChaMoveZone(262) → Ack → PdEnterEield[262].
[CONFIRMED] 소모품 PuCharUseSkill_Buff[..,400/401] → PrInvenUse[1,400/401] 2회.
추가 T2 캡처 필요: 상점 구매/판매, NPC 대화 종료 표지, 선택지 번호(첫 번째 아닌 선택), (선택) 보상 선택 번호·NPC 수주 퀘스트 수락. 줍기·포털은 후보에서 제거.

## [2026-09-29] T2-C 캡처 (read-only, 사용자 승인) + 분석 — 세션 `analysis/net/T2-20260929-200603` (20:06, 1715 pkt) — `analysis/reports/t2-action-mapping.md` 7·8장
방식: `nettrace.py run --set T2 --wait GameClient.exe` (UAC), 사용자 mark 12개 (mark 순서 = 패킷 순서). decode 1703/1715 (실패 12 = PrChangeQuickSlot). events sha256 기록·decode 후 동일.
[CONFIRMED] 상점: PuNpcInteractService[npc,02] → PdInvokeGameService (4회 동일). PqShopBuy[npc, item, 0, 5, 200] → PdItemGet + PrShopBuy(25B) + PdSkillCast(금액 -200, 슬롯 408 보유 10).
  PqShopSell u64 [슬롯, 수량] (408×10 → +100, 406×3 → +45) → PrShopSell(29B) + PdSkillCast(금액, 슬롯 제거). [LIKELY] Buy [3]=수량 [4]=총액 (203010001 b53=40), 판매가 = 1/4.
[CONFIRMED] 대화 닫기(버튼·ESC 동일) = PuNpcInteractAction[0, 00] 1개, 서버 응답 없음. 같은 값이 대화 중에도 쓰임 → Action = UI 상태 통지 모델 LIKELY.
[CONFIRMED] PuNpcInteractSelect = [npc u32][선택지 번호 u8, 0부터] — 사용자 "두 번째" 직후 01, 번호→상태명(MCcard/MCbook/MCfaq/end) 결정적.
[CONFIRMED] NPC 퀘스트: ShowDialog[quest] → Action 바이트4 06(보고)/05(수락) → PqQuestReport/PqQuestAccept. 수락 3건(5112, 2, 3544) 수주 NPC = QuestTable b15 3/3.
  보고 5111·3574 의 PqQuestReport[2] = -1 (보상 없음/1개), 39 = 1 (7개 중 선택) → 보상 선택 번호 LIKELY.
[정정] Response 재전송은 Hello 23회 중 11회 (조건 UNKNOWN). 퀘스트 64 알림형 수락 근거에서 "Action lo=0" 제외 (b15 부재·Hello 없음만).
추가 T2 캡처: 필수 없음. 선택 = 보상 선택형 퀘스트에서 다른 보상, (낮음) 다른 수량·품목 구매.

## [2026-09-29] T1-1 기능 커버리지 분석 (새 캡처·코드 수정 없음) — `analysis/reports/t1-coverage.md`
T2 추가 캡처 중단 (사용자 결정). T1-1(mark 0) 을 체인·id 값으로 재분석, T1 QuestTable(extracted/T1) 대조.
[CONFIRMED] T1 에서 확인: NPC 대화, 창 코드 04/05/06, 퀘스트 수락 5·보고 5 (b15/b32 NPC 전부 일치), 진행(줍기·아이템 사용), 보상(PrQuestReport 내장),
  전투(단일·범위 AreaEvent), 드롭(아이템·돈), 줍기 10, 재진입 PdItemAppear, 포털 1, 상점 구매·판매, 퀘스트 아이템 사용(PqInvenUse), 스킬 습득, 재선택→게임서버, 채널 정보·이동 실패.
[CONFIRMED 차이] id 체계, T1 서버 PdNpcInteractAction 에코, PdQuestShowDialog 없음, PqQuestReport[0]=npc(T1)/0(T2), 보상·상점·줍기 응답 내장(T1) vs 알림 분리(T2),
  처치 후 제거 5.6 s + 같은 id 재등장(T1) vs 0.2 s + 새 id(T2), PdEnterEield 없음(T1).
T1 추가 관측 필요: 리액터 상호작용, NPC 선택지, 소모품 사용 (필수 후보) / 채널 이동 성공, 선택 없는 닫기, 보상 선택형 보고(퀘스트 23), 연출 이동 (선택).

## [2026-09-29] T1 기준 localhost 서버 상태 머신 설계 (코드·실행 없음) — `analysis/reports/t1-server-state-machine.md`
기준: T1-1 실서버 캡처 + W1~W4 로컬 실험 + pin2-gate. tools/local_server/ 검토만 (수정 없음).
[정정][CONFIRMED] T1 게임 서버 포트 3395 기록은 틀림: 게임 패킷이 오간 6개 연결(login·world×3·game×2) 모두 로그인과 같은 IP:3392.
  3395 connect(sock 0x124c, rv=-1)는 게임 패킷 없는 별도 소켓(용도 UNKNOWN). PrWorldSelect·PdChaMoveServer u64 = 같은 값 = 로그인 IP + 3392.
[CONFIRMED] PrLogin[4] acct → PqWorldMoveIn[0], PqAuthLogin[0:4], PrUserPin2Check[8:12], PrChaSelect 에 재사용 (로컬 [0,0] / T2 [1,0] 차이도 이것으로 설명).
[CONFIRMED] T1 PrAuthLogin = [1, 0×11] (IP/포트 없음, 3/3). PrUserPin2Check 선송신 [0, 186→(등록 후)124, acct]. PrChaList charId 899 = PdChaMoveZone 플레이어 인스턴스.
[CONFIRMED] 토큰A(PrWorldSelect→PqWorldMoveIn), 토큰B(PdChaMoveServer→PuChaEnterServer) 반송. PqEsaleSearch 무응답으로 게임 연결 이동. PdEnterEield 없이 T1 월드 진입.
[CONFIRMED] PdChaMoveZone zoneKey = [1, 맵, 0, 0]; [8]=1 → wstr 2개 없음(62 B). PrSyncTick 형식 T1≠T2 (로컬 epoch ms 로 통과).
PIN2: 사실만 기록 (186 상태에서 게임 시작 관측 없음 → 미검증). 로드맵 Phase 1~8, 최대 위험 = Phase 3 PIN2 → PqChaSelect.

## [2026-09-29] T1-1 기반 최소 서버 구현 (ep_server) + 오프라인 검증 — 실제 클라 실행 전
폴더 기준 (사용자 명시): 루트 = 한국 원본 클라, EverPlanet_Free_Server = 태국 프리서버 T1, EverPlanet_Free_Server_2 = 태국 T2. 프로토콜 기준 = T1-1 실서버 캡처.
신규 (tools/local_server/): extract_t1_fixtures.py → fixtures/T1-1.json (연결 6개 원본 바이트, 로컬 전용, 캡처 sha256 기록·불변),
  fixture_set.py (범용 로더), profile_t1.py (T1-1 데이터 선택만 — 응답 슬롯별 fixture, PIN2 모드), ep_server.py (T1 실서버 흐름 상태 머신, 한 포트 3392 에서 첫 요청으로 login/world/game 판정),
  ep_selftest.py. messages.py 에 T1형 빌더 추가만 (addr_u64, token_block, pr_world_select_t1, pd_cha_move_server). login_server.py / world_server.py / T2 fixture 무변경.
응답: PrLogin/PrWorldList/PrWorldMoveIn/PrAuthLogin/PrChaList/PrChaSelect/PrUserPin2Check/PdChaMoveZone/PrAchvInit/PrEsaleQueryMySales = T1-1 원본 바이트,
  PcFirstMessage(K=0)·PrSyncTick·PrWorldSelect(주소+tokenA)·PdChaMoveServer(주소+tokenB) = 생성. PrUserPin2Check 는 PrAuthLogin 직후 선송신 (기본 registered = c3 그대로).
  NPC/몬스터/퀘스트/전투/상점 미구현 (로그만). --entry-batch state 는 진입 직후 PdChangeLevel×2 (기본 none).
[CONFIRMED 오프라인] ep_selftest: S→C 21종 원본 T1 reader 정확 소비, T1형 빌더 == T1-1 원본 바이트 (PrWorldSelect, PdChaMoveServer),
  루프백 재생(T1-1 C2S, 토큰만 교체) 마일스톤 13개 LOGIN→…→ZONE_ACK 순서대로, tokenA/tokenB/zoneKey MATCH. 기존 selftest/world_selftest 도 ALL OK.
다음: 실제 T1 클라 실행 (client_probe, UAC) — 맵 257 진입 여부 확인.

## [2026-09-29] T1 localhost 실제 실행 (21:05) + 누락 기능 원인 분석 (코드 변경 없음) — `analysis/reports/t1-localhost-gap-analysis.md`
실행: ep_server.py (pin2=registered, entry-batch=none) + client_probe (UAC), T1 클라. 로그 logs/ep-20260929-210511.log, client-20260929-210525.log.
[CONFIRMED][USER_OBSERVED] Phase 1~5 성공: 로그인 → 월드 → 캐릭터 목록 → 선택 → PIN2(PrUserPin2Check 선송신 + 응답 재생) → PdChaMoveServer → 새 게임 연결 (tokenB MATCH)
  → PdChaMoveZone → PuChaMoveZoneAck (zoneKey MATCH) → **맵 257 진입** (PdEnterEield 없이).
[CONFIRMED] 누락 원인: (1) Ack 후 Appear 묶음(NPC 3·포털 1·리액터 1·몬스터 27) 미전송, (2) PqChaOut ×3 도착·PrChaOut 미전송,
  (3) PqSchoolSkillLearn 은 서버에 도착하지 않음 (클라 미요청 — 레벨 1 상태 LIKELY), (4) 투사체 = 2160003 Hammer Throw (PuCharUseSkill_AreaEvent) 도착·무응답.
[정정][CONFIRMED] 복귀 흐름: PqChaOut → PrChaOut[0] → PqChaList 는 **같은 게임 연결** (재접속은 재선택 후 PdChaMoveServer 에서).
[CONFIRMED] 인스턴스 id = 0x70000000 | 맵<<12 | 순번. 배치 좌표는 T1 GameDb XML 에 없음 (캡처에만).
[CONFIRMED] T1-1 캐릭터 = 망치 계열 (2160001~2160004, 2160050). 스킬 id u64 = (레벨<<32)|id. AreaEvent 체인: PdStatArchive36 → PdSkillCast → PdAreaEventCreate(요청 x,y) → PdAreaEventMove → (명중 PdStatArchive51…) → PcZoRemove(영역).
[UNKNOWN] 클라가 게임 서버 IP:3395 로 보조 연결 시도 (localhost 수신자 없음, SYN_SENT) — 용도 미상. Heal/PuChaSay/PuChaEmotion T1 응답 미관측.
계획 Phase 5.1 맵 초기화 → 5.2 상태 → 6 복귀(PrChaOut) → 7 스킬 습득(late 상태) → 8 투사체 → 9 NPC/퀘스트/아이템. 구현은 승인 후.

## [2026-09-29] Phase 5.1 구현·검증 + 실행 로그 분석 — `analysis/reports/t1-localhost-gap-analysis.md` (추가 절)
구현: extract_t1_zones.py → fixtures/T1-1-zones.json (맵 257: PdNpcAppear×3·PdPortalAppear·PdReactorAppear·PcMonsterAppear×27 + PdChangeLevel×2, 원본 바이트,
  kind/table_id(T1 GameDb 존재 5/5) 와 inst/pos(캡처 전용) 분리). profile_t1 entry-batch 'zone', ep_server --entry-batch zone. 기존 T1-1.json·원본 캡처 무변경.
selftest: ALL OK (스냅샷 34개 원본 reader 소비, 루프백에서 Ack 뒤 34개 수신, 마일스톤 13개).
[CONFIRMED][USER_OBSERVED] 실제 T1 클라: 맵 257 진입, NPC 3·포털 1·몬스터 표시 (리액터는 전송 확인, 표시 보고 없음) → **Phase 5.1 초기 오브젝트 생성 성공**.
[CONFIRMED GAP] C 키 = PuCharUseSkill_AreaEvent(2160003, x177 y1424) 무응답 / 물약 Heal×11(2111103·2111104, T1 응답 UNKNOWN) /
  PuEnterPortal[0x7010101E] 무응답 → PdChaMoveZone 미전송으로 존 이동 대기 (클라는 이후에도 패킷 송신 — 멈춤 = 대기 LIKELY) /
  PuNpcInteractHello×5 무응답 (T1-1 Response 원본은 4010041 만). 캐릭터 생성 PqChaCheckName 무응답 (범위 밖).
다음 우선순위: 포털 → Phase 6 복귀 → NPC 4010041 → Hammer Throw → 물약(추가 캡처).

## [2026-09-29 21:54] 포털 이동 + Phase 6 구현·검증 — `analysis/reports/t1-localhost-gap-analysis.md` (추가 절)
구현: extract_t1_zones.py 일반화 (맵별 첫 진입 스냅샷 + portals: PuEnterPortal→PdChaMoveZone 원본; 257 스냅샷 바이트 동일 확인, 258 추가: NPC3·포털2·리액터4·몬스터29),
  profile_t1 (맵별 entry_batch, portal_move, PrChaOut), ep_server (on_PuEnterPortal, on_PqChaOut, 연결별 기대 zoneKey, EXTRA 마일스톤). selftest ALL OK (포털·복귀·재진입 18 마일스톤).
[CONFIRMED] 실제 T1: **Phase 6 성공** — PqChaOut→PrChaOut→PqChaList→…→PqChaSelect→PdChaMoveServer→새 게임 연결→257 재진입 (스냅샷 동일).
[CONFIRMED] 포털 0x7010101E: 257 → **258** 성공 (사용자 "256" 보고 — n1:0 맵 없음, 표기 착오로 보임). 258 스냅샷 표시 (NPC 확인).
[CONFIRMED] 포털 0x70102020 (258 →) 무응답 → 클라 대기. T1-1 에 258→257 포털 이동 **없음** (포털 이동 1회뿐) → 목적지 데이터 없음. 목적지 257 LIKELY (도착 위치가 이 포털 옆).
[결함] Log 클래스가 콘솔 인코딩 오류 줄을 콘솔에서만 누락 (파일은 완전).
다음 (하나): 포털 0x70102020 응답 — (a) T1 실서버 258→257 캡처 또는 (b) 257 진입 PdChaMoveZone 재사용(가정) 중 선택 필요.

## [2026-09-29 22:12] T1-2 실서버 캡처 — 258→257 포털 + 채팅 조사 — `analysis/reports/t1-2-portal-chat.md`
세션 analysis/net/T1-20260929-221218 (read-only, 2975 pkt, decode 2973, sha256 기록). localhost 코드·fixture·T1-1 무변경.
[CONFIRMED] PuEnterPortal[0x70102020] → PdChaMoveZone 73 B 맵 257, 도착 (88.16, 400.33, -0.90), zoneKey (1,0x101), Ack 반송 — 2회 동일.
[CONFIRMED] 포털 도착 위치는 세션 무관 (T1-1/T1-2 257→258 바이트 차이 = [2] 세션값·플레이어 id 뿐). 도착 = 짝 포털 위치 ±2 y (규칙 UNKNOWN).
[CONFIRMED] 0x70102021 → 맵 259 (Working Camp, NPC 12, 몬스터 없음). 257 재진입 초기화 = 최초 진입과 같은 구조·같은 고정 inst, 몬스터/아이템/다른 플레이어 수만 라이브.
[CONFIRMED] 채팅: PuChaSay 071fd014 [u32 0][wstr ""][wstr 본문 UTF-16LE] → PdChaSay 4e45f983 [캐릭터 id][0][이름][0][같은 본문] ~220 ms 5/5.
[UNKNOWN] /test 미수행 → `/` 명령어 전송 방식 미관측. PuGmCommand 등 GM 클래스는 카탈로그에 존재만.

## [2026-09-29 22:39] Phase A 완료 — T1-2 포털 원본 localhost 적용, 257↔258 왕복 성공
fixtures/T1-2-zones.json 신규 (T1-2 raw 추출), profile_t1 병합 (T1-1 우선, T1-2 는 새 포털·맵만), T1-2 PdChaMoveZone 은 플레이어 id(+28)만 899 로 교체·[2] 원본 유지.
selftest ALL OK. 실제 T1: 257→258→257→258→259 전부 Ack MATCH·스냅샷·멈춤 없음 (사용자 왕복 성공 확인). 259 출구 포털은 데이터 없음 (무응답).
다음: Phase B (T1 실서버 /test 캡처 + 채팅/GM 클래스 조사).

## [2026-09-29 22:44] Phase B — T1-3 실서버 캡처: `/` 명령어 조사 — `analysis/reports/t1-3-chat-commands.md`
세션 analysis/net/T1-20260929-224433 (808 pkt, decode 808, sha256 기록). 첫 시도 224219 는 attach 없음 (보존).
[CONFIRMED] `/test`(잘못된 명령)·`/?`(목록) 은 클라가 로컬 처리 — 패킷 전송 없음. PuChaSay 는 "hello" 1건뿐.
[CONFIRMED] `/누구 <닉네임>` → 클라가 해석해 전용 패킷 **PqWhoIs** (6a0c5767, [wstr 닉네임]) → **PrWhoIs** (0038b8a6, 필드 의미 UNKNOWN). 명령어 문자열은 전송 안 됨.
[CONFIRMED] GM 계열(PuGmCommand/PuGmWarpZone/PuGmWarpPos/PdGmCommandMsg) 0건. [UNKNOWN] 서버의 채팅 문자열 명령 해석, GM 패킷 사용 조건, 명령어 목록 저장 위치 (exe·GameDb 평문에 없음).

## [2026-09-29 23:00] 일반 채팅 localhost 구현 + 실제 T1 검증
구현: messages.py (추가만) parse_pu_cha_say, pd_cha_say [u32 id][u32 0][wstr 이름][u32 0][wstr 본문] / profile_t1.character() (PrChaList +12 id, +18 wstr 이름 — 원본 reader decode 와 일치 확인)
  / ep_server on_PuChaSay: 관측된 형태 [0, "", 본문] 만 응답, 그 외 형태는 로그만. /누구(PqWhoIs)·/test·/?·GM 패킷·259 출구 포털 미구현.
사용한 원본: T1-2 채팅 5쌍 (analysis/net/T1-2-portal-chat-raw.json) + T1-3 hello 1쌍 (T1-20260929-224433 events).
selftest: 캡처 6쌍 모두 빌더 재생성 == 원본 PdChaSay 바이트, 루프백 T1-3 hello → [899, 0, 이름, 0, "hello"], 비관측 형태 무응답 — ALL OK. raw 3개 sha256 불변.
[CONFIRMED][USER_OBSERVED] 실제 T1 클라 (logs/ep-20260929-230021.log): PuChaSay 4건 → PdChaSay 4건, 채팅창·이름·말풍선 정상 표시.
  PqWhoIs 도착·무응답 (의도), 259 포털 0x7010300D 무응답 (데이터 없음).

## [2026-09-29 23:18] NPC 대화 localhost 복원 + 실제 T1 검증 — `analysis/reports/t1-npc-dialog.md`
구현: extract_t1_npc.py → fixtures/T1-npc.json (NPC 6명 원본 Response, T1-1 우선), messages.pd_npc_interact_action, profile.npc_response, ep_server Hello/Action 처리기. selftest ALL OK (에코 112건 == 원본).
[CONFIRMED] 에코 규칙: 대화 NPC 가 있는 동안 모든 Action → PdNpcInteractAction [npc, player, Action 바이트 4..7] (T1-1 71/71, T1-2 41/41).
[CONFIRMED][USER_OBSERVED] 실제 T1: 4010041(257), 4010004·4010003(258) 대화창·대사 표시. 클라가 이어서 PqQuestReport[18], PqQuestAccept[20]·[21], PuNpcInteractService[02](상점) 전송 → 미처리 (범위 밖).
[CONFIRMED] 259 NPC 12명은 캡처 Response 없음 → 무응답 (길드 게시판 등 대화 안 열림). 4010001·4010002 는 이번에 클릭 안 함 (미검증).

## [2026-09-30] 퀘스트 수락·보고 / 상점 진입 — 원본 쌍 분석 + 1단계(퀘스트 수락) 구현 — `analysis/reports/t1-quest-shop.md`
원본 (T1-1 단일 표본, T1-2 에 없음): 수락 20 → PrQuestAccept 52 B (+296 ms, 대화 0x70102000), 수락 21 → 32 B (+425 ms, 0x70102001),
  보고 18 → PrQuestReport 77 B (+426 ms, 0x70101002), Service[0x70102001, 02] → PdInvokeGameService 28 B [02, npc, 0×16] (+240 ms).
[CONFIRMED] localhost 요청 payload 4종 = T1-1 원본 바이트 동일. 차이는 상황뿐 (T1-1 은 18보고→19→19보고→20 순, localhost 는 세션 시작 상태에서 20·21 직접 요청).
[UNKNOWN] 응답의 quest id·npc·보상 아이템 외 필드 전부 → 원본 바이트 재생. 동반 S2C (보고 18 뒤 PdAchvUpdateMission×7 등) 는 재생 안 함. 상점 창 Action 3건 → 에코 1건 (대응 UNKNOWN).
구현: extract_t1_quest.py → fixtures/T1-quest.json (쌍 11개, enabled 4개), profile_t1.quest_answer (캐릭터·요청 바이트·대화 NPC 가 T1-1 과 같을 때만), ep_server on_PqQuestAccept (1단계만).
selftest ALL OK (응답 4종 원본 reader 소비, 수락 20·21 == 원본, 다른 NPC/비활성 19 무응답). raw 3개 sha256 불변.
다음: 실제 T1 클라에서 퀘스트 20·21 수락 확인 → 보고 18 → 상점.

## [2026-09-30 11:44] 1단계 실제 T1 검증 + 성공/실패 차이 분석 (코드 무변경) — `analysis/reports/t1-quest-shop.md` 5~7장
로그 logs/ep-20260930-114412.log. [CONFIRMED][USER_OBSERVED] 퀘스트 20·21 수락 성공 (원본 52 B/32 B). 20 뒤 클라가 PqInvenUse[406] 전송 → 지급 슬롯 반영 (간접 CONFIRMED).
[CONFIRMED] "수락 실패 퀘스트" = 4010041 창 코드 06 → **PqQuestReport[18]** ×2 (수락 아님). 세 번째 PqQuestAccept 는 도착하지 않음. 원인 = 보고 처리기 미구현 (원본 fixture 있음).
  19 수락은 18 보고 뒤에만 나옴 → 19 활성화로는 해결 안 됨.
[CONFIRMED] 상점: Service payload T1-1 동일 ×2 도착, PdInvokeGameService 미전송 (처리기 없음). T1-1 서비스 뒤 Action 3건 → 에코 1건, 두 후보 Action 의 에코 바이트가 동일해 대응 UNKNOWN.
제안 (미적용): 2단계 on_PqQuestReport 원본 77 B 재생 / 3단계 on_PuNpcInteractService 원본 28 B 재생 + 에코 (a) 무변경 또는 (b) T1 출력 1건 재생 — 사용자 선택.

## [2026-09-30 12:04] 2단계 퀘스트 18 보고 구현·실제 검증 + 후속 19 분석 + 3단계 상점 진입 구현 — `analysis/reports/t1-quest-shop.md`
구현: ep_server on_PqQuestReport (원본 PrQuestReport 77 B, 업적·스탯 동반 패킷 미전송). selftest ALL OK.
[CONFIRMED][USER_OBSERVED] 실제 T1 (logs/ep-20260930-120449.log): 보고 18 → 원본 77 B → 보상·경험치 반영 확인.
[CONFIRMED] 후속: 보고 직후 창 코드 05 → PqQuestAccept[19] ×2 (0x70101002, T1-1 원본과 바이트 동일, T1-1 과 같은 순서) → fixture disabled 로 무응답 = "후속 퀘스트 수락 안 됨" 원인.
  업적·스탯 패킷 없이도 클라가 19 수락 요청까지 진행함. 조치: accept 19 enabled (원본 32 B 그대로, 새 값 없음).
[관측, 범위 밖] 보고 18 이후 PqSchoolSkillLearn ×4 도착 (레벨 변화 뒤 스킬 습득 가능 — 이번 단계 미처리 유지).
구현 (3단계, 에코 (a)): ep_server on_PuNpcInteractService → 원본 PdInvokeGameService 28 B, 에코 규칙 무변경. selftest ALL OK (수락 19·서비스 원본 일치, 다른 NPC 대화 중 무응답). raw 3개 sha256 불변.
다음: 실제 클라에서 19 수락 + 4010003 상점 UI 확인 (12:10 실행 중).

## [2026-09-30 12:10] 수락 19·상점 진입 실제 검증 + 구매/판매·타 맵 상점 분석 → T1-1 정확 일치 재생 추가
[CONFIRMED][USER_OBSERVED] (logs/ep-20260930-120959.log) 수락 19 성공, 4010003 상점 UI 열림 (PdInvokeGameService 원본 28 B, 에코 규칙 무변경).
[CONFIRMED] 구매 실패 원인: localhost PqShopBuy = [0x70102001, **203020001**, 2, 1, 120] — T1-1 원본 [0x70102001, 203010001, 0, 5, 200] 과 다름 → 원본 응답 없음 (처리기도 없었음).
  판매 = PqShopSell [**1001**, 1] ×8 — T1-1 원본 [406, 5] 과 다름. [UNKNOWN] 구매 [2]/[3] 필드 의미, 슬롯 1001 내용.
[CONFIRMED] 타 맵 상점: 시도한 NPC = 259 의 0x70103001/08/09/0A — Hello 원본 Response 자체가 없음 (T1-1/2/3 에 259 NPC 대화 없음) → 대화·상점 불가. 원본 확보 = T1 실서버 캡처 필요.
[CONFIRMED] T1-1 상점 전제: PrShopBuy 가 203010001×5 를 슬롯 406 에 넣음. 406 은 수락 20 지급 퀘스트 아이템 자리 → T1-1 은 먼저 PqInvenUse[406] → PrInvenUse 로 비움.
구현: extract_t1_quest 에 PqInvenUse→PrInvenUse, PqShopBuy→PrShopBuy, PqShopSell→PrShopSell 추가 (enabled: 406 / 203010001 / 406), ep_server _replay 처리기 3개 — 요청 바이트 정확 일치만 응답,
  PrInvenUse 옆 PdQuestUpdateMission·PdStatArchive 미전송, invenuse 는 대화 NPC 조건 제외. selftest ALL OK (원본 일치 3종, 다른 아이템/슬롯 무응답). raw 불변.
다음: 실제 클라에서 퀘스트 아이템 사용 → 203010001×5 구매 → 슬롯 406×5 판매 검증 (12:16 실행 중).

## [2026-09-30 12:16] 아이템 사용·구매·판매 실제 검증 + 되사기 분석 (코드 무변경) — logs/ep-20260930-121607.log
[CONFIRMED][USER_OBSERVED] PqInvenUse[406] → 원본 PrInvenUse, PqShopBuy[203010001×5, 200] → 원본 PrShopBuy, PqShopSell[406, 5] → 원본 PrShopSell — 구매·판매 성공, 돈 변화 정상.
[CONFIRMED] 다른 아이템 (203020001 구매, 슬롯 1001 판매) 은 원본 없음 → 무응답 (의도).
[CONFIRMED] 되사기: 클라가 PqShopRebuy 653a91dc [u32 0] ×5 전송 → 처리기·원본 없음. 원본 캡처 전체 (T1 7세션·T2 5세션) 에 PqShopRebuy/PrShopRebuy 0건.
  PrShopRebuy 정적 구조 {u32 u8 b15 u8 u8 n} 만 알려짐 (카탈로그). [UNKNOWN] 요청 [0] 의미 (되사기 목록 번호 LIKELY), 응답 값 전부 → 추측 구현 안 함.
필요: T1 실서버 캡처 (T1-4) — 상점 판매 후 되사기, 다른 아이템 구매/판매, 259 NPC 대화·상점.

## [2026-09-30] T1-4 캡처 계획서 작성 (실행 전) — `analysis/reports/capture-plan-T1-4.md`
대상: A 되사기 (PrShopRebuy, 전 캡처 0건) / B 구매 변형 (수량·아이템·[2] 값) / C 판매 변형 (슬롯·수량) / D 259 NPC 12명 Response + 259 상점 / (선택) E 퀘스트 20 진행, F 259 출구 포털.
순서 B → C → A (판매 뒤 같은 창에서 되사기) → D. T1-1 캐릭터(899) 권장 (응답 슬롯·돈 재사용). mark 필수, 행동 간 3 s. fixture 반영은 캡처 분석 후 별도 승인.

## [2026-09-30 12:58] T1-4 실서버 캡처 + 분석 — 세션 `analysis/net/T1-20260930-125822`, `analysis/reports/t1-4-shop-npc.md`
4850 pkt, sha256 9e42d12f…, 이전 raw 불변. 캐릭터 = 899 (T1-1 과 같음, 이후 상태), 258→259→260→261→260→261→262→263. mark 는 대부분 행동 뒤 입력 → 패킷 내용으로 구간 판정.
[CONFIRMED] 되사기: PqShopSell[1001,5] → PrShopSell 50 B, PqShopRebuy[0] → PrShopRebuy 51 B (202010004×5, 슬롯 1001, −75), 2회 바이트 동일. [0] 의미 UNKNOWN (항목 1개뿐).
[CONFIRMED] 259 NPC 0x70103001/08/09/0A Response + 서비스 (02 상점 ×2곳, 03/04/0x21/0x26), 260 우체통 0x0e → PdOnOpenPostBox, 263 카드북 0x33·길드 0x16·수리 0x21→PqRepair·운송 09→PqChaTransport (이동 미관측).
[CONFIRMED] 서비스 창 에코: 21회 중 20회 정확히 1건 [npc,899,00], 우체통 0x0e 는 0건. 어느 Action 인지 UNKNOWN 유지.
[CONFIRMED] 물약 = PuCharUseSkill_Buff[슬롯 404, 2119009] → PdStatArchive×3 + PdSkillCast (Pr 없음). 탈것·퀵슬롯·스킬 레벨업·채널 이동 실패 관측.
[없음] PqShopBuy 0건 (구매 변형 미확보), 되사기 2번째 항목, 운송·채널 이동 성공, 이동 지점 기록대 요청.
제안 (미적용): 259 NPC Response·서비스 창, 259~263 포털·스냅샷을 T1-4 추가 소스로 (T1-1 우선). 되사기는 263 슬롯 1001 상태 조건 때문에 보류.

## [2026-09-30] Data Catalog 1단계 — ItemTable 구조 분석 (서버·fixture 무변경) — `analysis/reports/item-table-structure.md`
신규: analysis/dttb-json/T1|T2/ItemTable.json (원본 역직렬화, 22943건 clean, **T1 dttb == T2 dttb**), tools/item_structure.py → analysis/catalog/item-enums.json · item-field-profile.json · item-crosstab.json.
[CONFIRMED] exe enum 이름 배열 (위치 = 값, none=0) — GameServiceType 이 캡처 서비스 번호 7/7 일치 (02 상점, 09 운송, 0x0e 우체통, 0x10 길드검색, 0x16 길드가입, 0x21 수리, 0x33 카드북).
[CONFIRMED] 분류 결정: b45 = ItemClass (0–125), ID 4–5자리(201/251) = 장비 종류 = 아바타 폴더 (Equip/%s/E%06d, Overlay/…/V%06d, _Icon.png), b43 = ArmorMaterial.
[CONFIRMED 캡처] b53 가격 (구매 40×5=200, 판매 = 1/4 ×2건), b30 사용 시간 (2000·2500 ms), b28 사용 스킬 (2119009 등), b32 사용 효과 (퀘스트 20 진행, 203080710 지급).
[LIKELY] b8 중첩, b9 귀속, b15 퀘스트 아이템, b41 성별, b46 등급, b52 내구도, b38/b44 레벨. [UNKNOWN] 가방(BagCategory)·장착 슬롯의 직접 필드 없음, b40 값 체계 등.
부수: PqShopBuy [3]=수량, [4]=수량×b53 (2/2). 다음: 확인 후 2단계 Item Catalog 생성.

## [2026-09-30] Data Catalog 2단계 — Item Catalog 22,943건 생성·검증 (서버·fixture 무변경) — `analysis/reports/item-catalog.md`
tools/item_catalog.py → analysis/catalog/item-catalog.{json,csv}, item-field-definitions.json, item-category-tree.json, item-catalog-verify.json. T1 전 DTTB 디코드 (analysis/dttb-json/T1, 0 not clean).
검증 전부 통과: 행 22,943 = ItemTable = CSV, ID 중복 0, JSON·CSV round-trip 불일치 0, T1==T2, enum 오류 0, UNKNOWN 필드 파생 0.
분류: ItemClass 20,251 (없음 2,692), ItemCategory 경로 11,158 (armor 4,504 · weapon 2,843 · consume 1,302 · accessory 1,111 · ingredient 506 · recipe 496 · furni 396) / UNKNOWN 11,785. staff 부모 AMBIGUOUS.
필드: CONFIRMED 6 · LIKELY 20 · UNKNOWN 39 · ABSENT 4. [신규 LIKELY] b2 = 모델/아이콘 원본 아이템 (5,076/5,076).
[CONFIRMED 교차참조] NpcTable.b9 = NPC 상점 목록 (4010003: 203010001·203020001), QuestTable.b26 = 수락 지급 (20→231002000), b37 = 보상 (18→203021101).
캡처 관측 145 항목 (NOT_OBSERVED 22,798 ≠ 사용 불가). 특별 검증 6건 (203010001, 202010004, 203020001, 231002000, 203080710→Vehicle 24000710, 203031003=b28 2119009) 확인.
주의: K 이름은 T1 이름과 다를 수 있음 (203031003 K "III" / T1 "I"). 다음: NPC Catalog 여부 결정.

## [2026-09-30] 건수 정리 + Data Catalog 3단계 — NPC Catalog (서버·fixture 무변경) — `analysis/reports/npc-catalog.md`
[CONFIRMED] 23,278 (Item) / 1,164 (Npc) = **K (@kr) 데이터** 집계, T1·T2 = 22,943 / 1,154 (dttb 동일). 기존 숫자는 그대로 두고 dttb-schema.md·dttb-fields.md 에 K 기준 주석 추가.
tools/npc_catalog.py → analysis/catalog/npc-catalog.{json,csv}, npc-field-definitions.json, npc-services.json, npc-shop-links.json, npc-quest-links.json, npc-catalog-verify.json (+ analysis/dttb-json/T2/NpcTable.json).
검증 전부 통과: 1,154 행, 중복 0, round-trip 0, T1==T2, enum 오류 0, b8/b9 해석 실패 0, 상점 아이템 1,709 종 전부 Item Catalog 연결, 퀘스트 NPC 참조 누락 0, instance 충돌 0.
[CONFIRMED] NpcTable.b8 = 서비스 목록 (캡처 13 NPC 전부 일치), b9 = 상점 목록 (171 NPC, 5,545 항목), b11 = 대화 (Response 21/21), QuestTable b15/b32 = 시작/보고 NPC (T1 15/15),
  instance = 0x70000000|map<<12|K 맵 MoNpc 순번 (50/50), 캡처 좌표 = K 맵 좌표 ×4 (50/50), map id = 그룹×256+MapDb id. [LIKELY] b9 qty = 판매 묶음, NPC ID 40X = 행성.
캡처 NPC 47 (NOT_OBSERVED 1,107). 263 의 0x70107045 (4010051) 는 K 맵 파일에 없음. 259 특별 검증 4명 (0x70103001/08/09/0A): 정적·spawn·대화·서비스 확인, 구매/판매 NOT_OBSERVED.

## [2026-09-30] Data Catalog 4단계 — Quest Catalog (서버·fixture 무변경) — `analysis/reports/quest-catalog.md`
tools/quest_catalog.py → analysis/catalog/quest-catalog.{json,csv}, quest-field-definitions.json, quest-links.json, quest-catalog-verify.json (+ analysis/dttb-json/T2/QuestTable.json).
T1 QuestTable 2,337 (T1==T2; K 2,349). 검증 전부 통과: round-trip 0, 구조 해석 실패 0, NPC/Monster/Item/Quest 참조 누락 0.
[CONFIRMED] b14 다음 퀘스트 ↔ b19 선행 목록 987/987 상호 일치 + T1-1 전이 3/3, b15/b32 NPC (T1 15/15), b26 수락 지급, b37 보상 (3/3),
  b30 미션 [mask, kind, target, count, extra, text] — kind 0 몬스터 181 / 2 아이템 1,324 (진행 수 5/5 일치), b31 퀘스트 드롭 — 캡처 드롭 출처 15/15 일치.
[LIKELY] b17 레벨, b21 직업 (64 = cadetMagician ↔ 마법사 전직), b35 보고 보상 값 (PrQuestReport 에 7/7, 종류 UNKNOWN), kind 3 스크립트 미션. [UNKNOWN] b7, b9, b34, b38, b39, kind 1 등.
로드맵 (사용자 지정): Monster Catalog → Skill Catalog → 교차 검증 → localhost (NPC/Dialogue → Service → Shop → Quest → Map/Portal → Monster Spawn → Player State → Combat → Drop/EXP).

## [2026-09-30] Data Catalog 5단계 — Monster Catalog (서버·fixture·기존 카탈로그 무변경) — `analysis/reports/monster-catalog.md`
tools/monster_catalog.py → analysis/catalog/monster-catalog.{json,csv}, monster-field-definitions.json, monster-{quest,drop,spawn,capture}-links.json, monster-catalog-verify.json (+ dttb-json/T2/MonsterTable.json).
T1 MonsterTable 1,668 (T1==T2; 요청서 1,711 = K). 검증 전부 통과: round-trip 0, Quest→Monster·Monster→Item 누락 0, 양방향 613/613, instance 충돌 0.
[CONFIRMED] b7 = CombatStatPresetDb Preset 이름 (1,668/1,668), T1 등장 HP = DefaultPreset[레벨].maxHp × hpMultiplier (663/667),
  스폰 레벨 = K 맵 MonsterSpawn minLevel..maxLevel (410/410), T1 instance = 0x70000000|map<<12|(NPC 수+MoMonster 순번) (단일 스폰 맵 109/109; 261·262 는 2마리 스폰 지점이라 미적용),
  b31 = [스킬(7/7 캡처)·버프·스크립트·배율·드롭 목록]; 캡처 처치 드롭 62 건 전부 설명 (일반 23, 퀘스트 15, 돈 24), 퀘스트 드롭 ≠ 일반 드롭.
[LIKELY] 확률 스케일 1048576 = 100 % (BML P값 합), MonsterCardTable 이름 (101), b27 기본 레벨. [UNKNOWN] 이름 없는 1,567, b37 (맵 목록 아님 12/24), EXP, T2 등장 값·instance 규칙.
주의: tools 편집 중 heredoc 이 정규식 \b 를 백스페이스(\x08)로 바꾼 버그 발견·수정 (monster_catalog.py), 다른 도구 파일 검사 결과 이상 없음.

## [2026-09-30] Monster 보고서 표현 정리 + Data Catalog 6단계 — Skill Catalog — `analysis/reports/skill-catalog.md`
monster-catalog.md: 행 수 구분 (카탈로그 = T1 1,668 전부, 1,711 = K), HP 초과 1건 = ANOMALY/UNKNOWN, regenTime = "관측과 부합", instance 규칙 = 부분 CONFIRMED, 이름 = 부분 자료.
  tools/monster_catalog.py 라벨만 변경, 재생성 monster-catalog.json 바이트 동일 (회귀 없음).
tools/skill_catalog.py → analysis/catalog/skill-catalog.{json,csv}, skill-field-definitions.json, skill-{links,buff-links,item-links,monster-links,capture-links}.json, skill-catalog-verify.json (+ dttb-json/T2/SkillTable·BuffTable).
T1 SkillTable 4,415 (T1==T2; K 4,489), BuffTable 4,592 (T1==T2). 검증 전부 통과: round-trip 0, Monster→Skill 3,481 양방향, Item→Skill 787 양방향, Skill→Buff 3,960 누락 0, 캡처 스킬 누락 0.
[CONFIRMED] b17 = 레벨 목록 (4,406/4,406, 캡처 레벨 ≤ n 36/36), SrBuff → Buff (2119009→1118006, 2110322→1011102, 2110323→1011103 캡처 일치),
  캡처 참조맵 0xea4560=Buff / 0xea4590=ItemStatPreset / 0xea4584=Achv / 0xea470c=Quest. [UNKNOWN] Skill 객체 비트 의미 (시전 시간·쿨다운 등 해석 안 함).
[T1/T2 차이] T2 탈것 2110230 사용 후 버프 1011001 (스킬 SrBuff 1011101 과 다름, 4/4). [ANOMALY] 이름 태그 몬스터 없음 7, 태그≠b31 사용 몬스터 12.
다음 (사용자 지정): Cross-Catalog Validation (Item → Skill → Buff → Monster → Quest → NPC → Map). localhost 전투/스킬 구현은 별도 지시 전까지 보류.

## [2026-09-30] Data Catalog 7단계 — Cross-Catalog Validation (카탈로그·원본·서버 무변경) — `analysis/reports/cross-catalog-validation.md`
tools/cross_catalog.py → analysis/catalog/cross-catalog-links.json, cross-catalog-verify.json, cross-catalog-summary.csv.
관계 14종 (Item→Skill, Quest→Item ×3, Skill→Buff/Monster/Item/Quest, Monster→Skill/Item ×2, Quest→Monster, Quest→NPC, NPC→Item) BROKEN_REFERENCE 0,
  양방향 전부 일치 (787, 3,052, 3,481 원참조/3,062 고유, 613/557, 4,298, 5,545/5,534). DUPLICATE (반복 참조) 분리 기록. 이전 단계 수치 11개 전부 재현, 변경 0.
T1/T2: 5개 카탈로그 테이블 전부 동일, 세트 표시 없는 캡처 레코드 0. 차이 4건 별도 기록 (2110230 버프 ANOMALY 유지 등).
캡처 체인: Item→Skill→Buff 1, Map→Monster→Skill/Drop→Quest 11, Quest→NPC→Map 15. 새 CONFIRMED 승격 없음 (후보만 기록).
다음: 사용자 지시 대기 (Skill 객체 수치·Buff 구조 해석, localhost 전투/스킬/AI 구현은 다음 단계).

## [2026-09-30] Data Catalog 8단계 — Map Catalog (원본·서버·기존 카탈로그 무변경) — `analysis/reports/map-catalog.md`
tools/map_catalog.py → analysis/catalog/map-catalog.{json,csv}, map-field-definitions.json, map-{npc,monster,portal,reactor,capture}-links.json, map-catalog-verify.json.
행 = T1 MapDb 452 (T1==T2 MapDb; K 455, K 전용 i78 3개 제외), K 맵 파일 있는 행 440 (파일 356), 오브젝트: NPC 843 · 몬스터 지점 10,679 (후보 16,630) · 포털 682 · 리액터 14,189 · 파괴물 1,519.
[CONFIRMED] 포털 targetMapId: 캡처 이동 19/19 (T1 17, T2 2, 포털 등장 좌표로 매칭), 캡처 간선 9 (한 방향씩), 포털·리액터 instance+좌표 T1 257–263 (리액터 144/144), 숫자 맵 id (n 그룹, 257–263).
재현: NPC 737 · 몬스터 11,762 · 캡처 맵 ⊂ K (50/51, 27/28, 15/15, 9/9) · instance 109/109 — 변경 없음. 261·262 몬스터 instance UNKNOWN 유지, 0x70107045 ANOMALY 유지.
[SOURCE_MISMATCH] n8:1 → K 전용 NPC 4081190, 포털 목적지 i78. Quest 에 맵 필드 없음 → Map→NPC→Quest 정적 간접 관계만 기록.
주의: 요청서 예시 "259→263" 은 캡처·정적 포털 모두 없음 (실제 259→260→261→262→263).

## [2026-09-30] Catalog baseline 고정 + localhost ↔ Catalog 연결 사전 조사 (코드 무변경) — `analysis/reports/catalog-baseline.md`, `localhost-catalog-integration.md`
tools/catalog_baseline.py → analysis/catalog/catalog-baseline.json (카탈로그 7종 파일 sha256·소스 해시·마지막 검증·필드 상태, 캡처 13 세션 해시). 카탈로그 재생성·수정 없음.
조사: localhost fixture 는 전부 캡처 원본 바이트 (T1-1.json, T1-1/T1-2-zones, T1-npc, T1-quest). 존 fixture 엔티티 154/154 가 Map/NPC/Monster Catalog 예측과 일치.
카탈로그 = fixture 검증자 + T1-4 캡처 확장의 근거. 응답 바이트·PrChaSelect·에코 규칙은 캡처 유지, 보상·상점 응답 생성·261/262·i/e/h·서비스 03/04/26 은 일반화 금지.
제안 순서: A-0 카탈로그 검증 (행동 불변) → A-1 T1-4 존·포털 6개 추가 → A-2 T1-4 NPC 응답 11·서비스 16쌍 → B-1 퀘스트 NPC 교차 확인 → C-1 상점 판정 로그. 회귀 기준 selftest ALL OK + fixture sha256 저장.

## [2026-09-30] 한국 서비스판 (K) — 추가 evidence source 조사 (실행·수정 없음) — `analysis/reports/korean-client-analysis.md`, `analysis/catalog/korean-client-comparison.json`
K 빌드 1842 (2015-11-26, 패킹) > T1/T2 1828 (2014-04-07). K PIN = Nexon 서버 (종료), Nexon 로그인·HShield 5.6 전체 → 그대로 실행은 안전하지 않음 (드라이버·외부 IP), 동적 실험은 승인 필요.
[CONFIRMED 정적] DP(K 덤프) vs T1: P* 클래스 이름 856 동일 (해시 동일), 암호·프레이밍 코드 명령어 동일, 로그인~진입·NPC·퀘스트·상점·채팅 read 함수 29/29 명령어 100 % 동일.
GameDb: 모든 테이블 T1 id ⊂ K id, 텍스트 제외 대부분 동일 (Monster 1,581/1,668, Buff 4,589/4,592). Data 335 중 263 동일·72 다름, T1 전용 9.
[발견] T1 GameClient.exe 가 2026-09-29 22:43 T1 런처 패치로 바뀜 (62e567f8 → 7ce14cdb, patch.applied.json). T1 exe/Data 는 런처 실행마다 변할 수 있는 소스 — baseline 에 T1 exe 해시 추가 제안 (이번엔 baseline 변경 안 함).
A/B/C/D: K 런타임 관측 없음 / K 정적만 / 서버 흐름은 T1 전용 / K 전용 데이터 (Item 335 등). 제안: 전체 862 클래스 서명 대조 → K 초기화 분기 정적 분석 → (승인 시) 복사본·네트워크 차단 계측 실행 → PIN 사본으로 ep_server 접속 비교.

## [2026-09-30] K 정적 분석 — 862 클래스 비교 + 로그인→진입 흐름 + T1 패치 시점 (실행·접속·수정 없음) — `analysis/reports/korean-client-message-compare.md`, `korean-client-static-flow.md`, `t1-launcher-patch-timeline.md`
tools/k_message_compare.py → analysis/catalog/korean-client-message-compare.json: 각 exe 자체 등록 코드 (T1 Register 0xae8680, K 0xae9320) 1,378 = 1,378 → 팩토리 → vtable → read(+0xC)/write(+0x14) 명령어 비교 (피호출 깊이 2).
결과: CONFIRMED_SAME 859 (부분 비교 18, 점프 테이블) / DIFFERENT 0 / K_ONLY 0 / T1_ONLY 0 / UNKNOWN 3 (PdDunFightResult, PhysicsProperty, PqGuildSearch — T1 에서도 vtable 정적 탐색 실패). 기존 29/29 와 모순 없음.
tools/k_flow_map.py → analysis/catalog/korean-client-flow.json: T1 흐름 함수 35 중 28 같은 코드. 차이: ① 서버 접속 국가 코드 검사 (K `cmp al,[0xe97a78]` ↔ T1 `cmp al,al`+nop — T1 패치 제거), ② 월드/게임 접속 하위 함수 (K 는 패커 영역 0xfb1c2a 로 점프, T1 은 단순화). HShield: K 덤프에 문자열 0, 서명 일치 0xad25f0 은 거짓 일치 → UNKNOWN.
T1 패치: 2026-09-29 22:43:29 런처가 GameClient.exe (62e567f8→7ce14cdb)·aaa.pk·pk_24460834.chi 교체. GameDb 114/115 동일, BuffTable 1018502 b5 만 변경 (x100→x1). → baseline update required (T1 exe 해시·Data 해시·패치 스냅샷·K 별도 항목), 이번엔 미수정.
다음: 3번 (통제된 K 실행) / 4번 (K localhost) 은 사용자 결정 대기.

## [2026-09-30] baseline v2 + T1 drift + 커뮤니티 제보 검증 + Drop Table 조사 (실행·접속·Catalog 재생성 없음) — `analysis/reports/drop-table-analysis.md`, `community-evidence.md`, `catalog/catalog-baseline-v2.json`
baseline: tools/catalog_baseline_update.py → catalog-baseline-v2.json (v1 무수정). T1 drift = 09-28 스냅샷 대비 변경 7 (exe·aaa.pk·GameDb chi·nmcogame×2·patch.applied·Profile/kr/ep.xml) / 추가 2 / 삭제 1. K 별도 항목.
Drop: GameDb pk_24460834.chi → GameConstDbLocal.lmb (BML) WorldDropCountProb (n0, 난이도×rank×count) + WorldItemDropTable (n1–n8 × rank/treasure 유형, 등급·분류 확률) + NeGradeProb + LevelRange. b31 과 별개 (C), 교집합 0.
[STATIC_CONFIRMED] ItemTable b21 = isWorldDrop (DTTB 리더와 XML 로더가 같은 +0x46 에 기록; b15–b27 13 개 이름 확정). 후보 1,120 = 장비 1,072 + food/potion 48.
커뮤니티 E (3.6 % / 100 % 2개 / 60·40 %) = K GameConstDbLocal 과 정확히 일치, T1 (1.8 % / 50·50 / 80·20) 과 다름 → Catalog 미반영.
flags=0 제보: DTTB 143 개 kind0·flags0·체크섬 0 확인 (tools/dttb_flags_check.py). 정정: DTTB 헤더 u32 = QuickLZ 블록 길이, T1 DTTB 52 개는 비압축 저장, flags0 은 kind0 전체 성질. docs/chi-format.md §5-3.
확률: K 맵 spawnNumberPb 합 = 2^20 (9,612/9,814) → b31 2^20 척도 근거 강화, 의미 UNKNOWN 유지.
K 정적: 국가 코드 setter 0xaddfc0 + 상수표 (f1 | 76 kr 6e jp 2f db e0 d1 th, T1 동일). T2 서버 209=0xd1 → K 기대값 후보 0x76 (LIKELY). K MainAppShell·0x753890·0x75b000·0x75b070 = VM 가상화 (push imm; jmp 0xeac236, 스텁 254). T1 HShield 초기화 0x7e4340 = mov eax,1;ret (패치). 이전 "HShield=0x7e4240" 정정.
새 사실: T1 전용 GameDb/@jp·@kr·@us DTTB 세트 존재 (로캘 선택 UNKNOWN).

## [2026-09-30] Catalog/Data Model 정리 — World Drop Catalog + Item b15–b27 이름 + provenance (K 실행·localhost 수정 없음) — `analysis/reports/world-drop-catalog.md`, `catalog-regeneration-20260930.md`, `catalog-provenance.md`, `localhost-catalog-readiness.md`
재생성 전 스냅샷·사본: analysis/catalog-archive/2026-09-30-pre-regen/. 수정 전 도구 재실행 16/16 바이트 동일 (결정성).
tools/item_flag_names.py → item-flag-name-evidence.json: b15–b27 13/13 DTTB 리더 오프셋 = XML 로더 오프셋 (+0x40…+0x4c). item-field-definitions 에 이름·근거·behaviour_status 반영 (b21 isWorldDrop LIKELY 동작).
tools/world_drop_catalog.py → world-drop-catalog.* (T1 Thai, T1=T2, raw 496/496, 합 1.0, map group 참조 0 누락, 풀 1,120 = armor 855 weapon 197 ornament 20 food 30 potion 18). 캡처 드롭 96 건 중 풀 아이템 0 → NOT_OBSERVED.
monster-field-definitions `_b31_parts`: probability_scale LIKELY / semantics UNKNOWN / World Drop 관계. 값 변경 없음: 6 catalog 행 바이트 동일, row count 동일, broken 0, 기존 verify 동일. cross-catalog-links 는 순서만 다름 (기존 set 순회).
baseline v3 (tools/catalog_baseline_v3.py). docs/chi-format.md §5-3 확대 해석 금지 문구 추가.
다음: localhost A-0 (읽기 전용 catalog 로더 + 검증 로그) — 사용자 승인 대기.

## [2026-09-30] localhost A-0 — Catalog read-only validation (행동 불변) — `analysis/reports/localhost-a0-catalog-validation.md`, 증거 `analysis/localhost-a0/`
신규 tools/local_server/catalog_source.py (CatalogSource + fixture 검증, baseline v3 해시·row count 대조, source T1 @th 명시). ep_server.start() 에 try/except 검증 호출 1 곳 (로그 + logs/catalog-validation.json). ep_selftest.py part 4 (catalog mismatch/error → 실패).
결과: zone entities 154/154 (NPC 24, Monster 111, Portal 8, Reactor 11), PortalMove 4/4, NPCResponse 6/6, Quest 10/10, Service 1/1, Shop buy 1/1, UNKNOWN 2 (sell/invenuse slot 406), Mismatch 0, Error 0. 음성 시험 6/6 검출.
회귀: selftest ALL OK → ALL OK, S→C 269 순서 동일·fixture 234 byte 동일 (생성값 35 만 다름 = 적용 전 반복 실행과 같음), fixture sha256 불변.
실제 T1 클라: 로그인~257 진입~퀘스트 18/19~257→258→259 정상, 259 포털 0x7010300C 에서 멈춤 = 캡처 목적지 없음 (A-0 이전 09-29 22:39 실행과 동일, T1-4 = A-1 범위).
다음: A-1 (T1-4 존·포털 fixture) — 사용자 승인 대기.

## [2026-09-30] localhost 확장 (T1 캡처 전면 적용) + T1 reference 플레이 시험 + 한국 클라이언트 launcher
확장: T1-3/T1-4 zone fixture (맵 257–263, 포털 9), T1-npc-extra (NPC 17), extract_t1_pairs.py → T1-pairs.json (캡처 요청→응답 83: 퀘스트·서비스·상점·수리·스킬 습득·퀵슬롯·카드북·운송·채널·방 목록·캐시샵·버프/해제·탈것 카드; state 종류는 같은 캐릭터 899 만, 반복 요청은 시간순 다음 캡처),
전투 (PuCharUseSkill_Dd → PdStatArchive HP = max(0, HP+delta), 캡처 33 타격 검증: exact 20 / field[10] 만 12 / 늦은 응답 1; 사망 PdIntelChangeState 33/33; 제거 +2 s; 재생성 = regenTime 후 스냅샷 appear 재생), 감정 표현 (캡처와 byte 동일), --country 옵션 (기본 209 유지).
regression: selftest ALL OK (part5 전투 재구성 추가), T1-1 loopback packet 동일, catalog mismatch 0 (0x70107045 = 기록된 ANOMALY).
T1 reference 플레이 (ep-play-1.log): 맵 이동·몬스터 사망/재생성·채널 정보·탈것 아이템 OK / 상점 구매·판매·재구매·수리·탈것 스킬·투사체·몬스터 AI·드랍·EXP·내구도 실패 → analysis/reports/localhost-play-test-20260930.md.
최종 대상 = F:\dev\EverPlanet\GameClient.exe (사용자 지정). 이 파일 = K 빌드 (SHA256 82bbcf10…, 1842, HShield) 와 동일 파일임을 확인 → 실행 전 사용자 결정 필요. RunEverPlanet.bat (-login -loginserveraddr:127.0.0.1:3392, 환경변수 없음, 확인 프롬프트) / RunEverPlanetServer.bat 작성, 아직 실행 안 함.

## [2026-09-30] 한국 클라이언트 (F:\dev\EverPlanet\GameClient.exe) 실제 실행 — `analysis/reports/korean-client-launch.md`
실행 확인 (client_probe, RunAsInvoker, exe 무수정). 국가 코드: 209 → invalidCountryCode, **118 → 통과 (CONFIRMED)** → Login 대화상자.
인자: `-login` 없으면 webLaunching ("파일을 직접 실행할 수 없습니다"), `-loginserveraddr` 없으면 기본 서버로 Connect 대기 → 현재 launcher 인자가 맞음. RunEverPlanetServer.bat 기본 --country 118 로 변경 (ep_server 기본 209 = T1/T2 유지).
막힌 지점: 로그인 = nmcogame.dll (Nexon 정식, T2 와 동일 파일) 의 Nexon 인증 (`Nmco::login` 존재하지 않는 아이디 / `-passport:` 는 패스포트 불일치). localhost 는 PqLogin 을 받지 못함. "Use Custom Server" 체크박스는 클라이언트가 비활성화. T1 은 135 KB 대체 nmcogame.dll 로 통과.
서버: 같은 포트 두 번째 실행 시 즉시 실패하도록 SO_EXCLUSIVEADDRUSE. 도구: client_watch.py, login_dialog_driver.py.

[2026-09-30 22:19] RunEverPlanet.bat "무반응" 원인 CONFIRMED: 3392 서버 미실행. GameClient(K) 는 UAC 승격 후 실행되어 "Connect... Ver.0680" 창 + "접속 오류 / 서버 점검 등의 사유로 접속할 수 없습니다" 대화상자(창 뒤에 가려질 수 있음). 같은 실행 중 GameClient 가 외부 211.39.128.249:80, 52.78.153.209:443(AWS 서울), 20.194.34.243:80, 23.216.159.210:80(Akamai) 로 연결 관찰 (HShield/Nexon 모듈 추정, UNKNOWN). RunEverPlanet.bat 에 3392 Listen 사전검사 추가.

[2026-09-30] A안 1단계(정적) 완료 → analysis/reports/k-nmco-callmap.md. 핵심: exe 는 nmcogame 을 LoadLibrary/GetProcAddress 로 이름 5개만 사용(__cdecl), CallNMFunc(code,in,out,outLen) 공통 래퍼 0x672220, LoginAuth=0x110f (0=성공, 오류 20000+n), Initialize 0x1111(!=0 성공), 성공 후 GetNexonPassport 0x2105 / GetNxHWID 0x2107. 원본 nmcogame.dll PDB = Thailand THEP 빌드. UNKNOWN: T1 범용응답(int 1) 로 LoginAuth 통과하는 이유 — 동적 관찰 필요. 다음: 방화벽 차단+실험 디렉터리 승인 대기.

[2026-09-30 23:06] KShim 실험 환경 구성: F:\dev\EverPlanet_KShim (복사 검증 완료) + tools/kshim/fw_apply|fw_remove|fw_status|netwatch.ps1. 규칙은 아직 미적용(관리자 실행 대기). 상세 analysis/kshim/README.md

[2026-09-30 23:13] KShim 방화벽 검증 1 완료 → analysis/kshim/verify-1.md. [1] localhost 3392 연결 OK [2] 외부 차단 OK (nmcogame WSAConnect 23.76.153.105:80 ret=-1, WinINet wiselog 비콘 실패) [3] 주체=GameClient in-process (nmcogame.dll 포함), 자식 프로세스 없음 [4] NexonPlug baseline 외 새 연결 없음 [5] HShield 미도달. 동적: SetPatchOption(1)->SetLocale(1)->CallNMFunc 0x2104 실패(0) -> PcFirstMessage 후 ExitProcess(1). 다음: shim 작성.

[2026-09-30 23:40] KShim shim 첫 실행 SUCCESS → analysis/kshim/run-1.md. 한국 GameClient(KShim) + shim nmcogame.dll(84e555cb) 로 LoginAuth(0x110f) 호출→반환0(성공)→GetNexonPassport(0x2105)→GetNxHWID(0x2107)→PqLogin(74B)→PrLogin→WORLD_SELECT→CHA_LIST→CHA_SELECT→GAME_CONNECT→MOVE_ZONE→ZONE_ACK(map257) 맵 진입까지 자동 도달. netwatch: GameClient 외부연결 0, 루프백 3392 only, HShield/NMService 자식 프로세스 없음. 최소 6코드(0x2104,0x1111,0x1002,0x110f,0x2105,0x2107)면 충분(0x800c/0xf010/0x110d UNHANDLED-FALSE 무해). 원본 F:\dev\EverPlanet 무수정. shim 수정은 지시 대기.

[2026-10-01] 테스트용 스탯 오버라이드 추가: tools/local_server/stat_patch.py (값-매칭 방식) + ep_server.send() 훅 + RunEverPlanetServer_boost.bat. CONFIRMED: PrChaSelect StatArchive 누적EXP = 335 (u32) 값-매칭으로 위치→오버라이드 검증(50000000 패치 후 재디코드 정상). EXP 는 --exp-set 만으로 동작(find 기본 335). MARBLE/MOVESPEED 는 위치 미상 → 화면의 현재값(find)을 받아 값-매칭으로 확정 필요. 주의: 재생 바이트만 변경(테스트용), 게임 로직 아님. 원본 F:\dev\EverPlanet 무수정.

[2026-10-01] 기능 복원 #1 몬스터 이동(일반 서버). stat-override 는 크래시 안전장치만 넣고 보류(값이 u32 초과/현재값 미상 → GUI 로 후일). 몬스터 이동: T1-1 캡처 PdIntelIdlePathMove(24B, [hash][inst][x0,y0,x1,y1 u16][ms u32][speed f32]) 를 inst 별로 추출(extract_t1_moves.py → fixtures/T1-1-moves.json, 468패킷/54inst), map257 몬스터 27중 26개가 캡처 경로 보유. profile_t1.zone_monsters 에 moves 추가, ep_server 에 _mover_loop 스레드(존 진입 후 각 몬스터 캡처 경로를 원바이트로 순환 재생, 사망 시 스킵, --monster-move-interval 기본 2.5s, --no-monster-move 로 끔). send() 에 quiet 옵션(이동 로그 폭주 방지). 구조 검증 OK(로드/패킷/서버 기동). 엔드투엔드는 클라 로그인 대화상자 상호작용 필요 → 사용자 플레이로 확인. 다음 후보: 처치 시 드랍/EXP(PdItemSpawn 39B/PdChangeLevel 26B 캡처 있음, EXP 공식 UNKNOWN), 상점/포션/장비(인벤토리 상태 필요), 리액터(약수), 포탈.

[2026-10-01] 몬스터 이동 분석(사용자 버그 보고) → analysis/reports/monster-move-analysis.md. 현재 replay 기본 OFF 로 되돌림. 회색몬스터=73B 결함 appear 인스턴스(위치필드 없음→클라 배치/타겟 불가; 257 0x7010100A, 258 0x70102015/0x7010200C). 순간이동=idle패킷(ms=0,speed=3.3,연속체인,실제간격 중앙18s)을 2.5s로 몰아친 결과(별도 텔레포트 패킷 없음). 수정안: (A)결함 appear 스폰 생략 (B)inst별 실제 dt로 재생. 겸손한야영지=map258 Modest Labour camp, 진입맵=257 Bonerium Observatory. 사용자 승인 후 코드 수정 예정.

[2026-10-01] 몬스터 이동 A·B 수정 완료. A(회색): profile_t1 MIN_MONSTER_APPEAR=90 → 73B 결함 appear 몬스터를 entry_batch/zone_monsters 에서 제외(257 -1, 258 -2). B(순간이동): extract_t1_moves.py 를 dt(캡처 실제 간격) 포함으로 재생성, ep_server _mover_loop 를 몬스터별 타임라인 스레드(_monster_walk)로 교체 — 각 세그먼트를 캡처 dt(중앙~18s, None→18s)만큼 대기 후 전송, 사망 시 대기, --monster-move-scale 로 배속. 2.5s 고정 폐기. 기본 ON 복귀(--no-monster-move 로 끔). 서버 부팅 OK. 사용자 플레이로 검증 예정(회색 사라짐/순간이동 없이 배회).

[2026-10-01] 복원 #2 처치 시 경험치(EXP on kill). 캡처 분석: 각 처치 직후 PdChangeLevel(총 EXP=raw off20 u32, +HP384 off16). 몬스터별 EXP 캡처값 3010001=160, 3010022/23=214 (fixtures/T1-monster-exp.json). 카탈로그엔 EXP 없음→미매핑 몬스터는 HP기반 추정(ESTIMATE 로깅). messages.pd_change_level_exp(total) 템플릿 패치, profile.exp_for(), Shared.player_exp(시작 335=캐릭터 누적EXP), 전투 death 시 가산+PdChangeLevel 송신. --no-kill-exp 로 끔. 생성 패킷 재디코드 EXP 일치 확인, 서버 부팅 OK. 드랍(PdItemSpawn)은 아이템 줍기=인벤토리 상태 필요라 보류(다음 단계). 사용자 플레이로 EXP 증가 확인 예정.

[2026-10-01] 복원 #3 포탈 일반화(던전 포탈). map-portal-links.json(113 inst->dest) 로드, 캡처 안된 포탈은 dest map 조회→해당 맵 스냅샷 있으면 캡처 move_zone 템플릿+실제 zoneKey/mapId 로 PdChaMoveZone 빌드(패킷 위조 아님, 실 포맷+실 맵데이터, 위치만 템플릿). profile.portal_dest/build_move_zone/has_zone, ep_server on_PuEnterPortal 폴백(--no-portal-general). 검증: 259/260/261/262/263 스냅샷 존재, 빌드패킷 73B 정상 디코드. 미해결(데이터 없어 보류, 추측금지): 레벨업(EXP→레벨 커브 테이블 없음, 캡처 level-up 패킷 없음), 리액터/약수(캡처에 상호작용 패킷 없음, ReactorTable만 있음). 다음: 인벤토리 상태(드랍줍기 PqItemGet/상점/포션/장비), 레벨커브는 클라에서 추출 필요.

[2026-10-01] 포탈 도착 좌표 통일 + 261/262 포탈 목적지 (사용자 버그 보고: 260→259 이상한 좌표, 262→261 멈춤).
원인: ① 캡처 없는 포탈은 257→258 캡처 템플릿 좌표를 그대로 써서 엉뚱한 위치로 도착 ② 261/262 은 instance 예측 규칙이 안 맞아 0x70106042 목적지 없음 → 무응답 → 클라 정지.
규칙 [CONFIRMED 9/9 캡처]: A→B 이동 시 도착 = B 맵에서 A 로 돌아가는 포탈 위치 ±2 (z 동일). 방향은 정적 데이터로 정확히 안 나옴 → 맵 중심 방향 45° 스냅 (5/9 일치, 나머지 45° 차이, 거리 2 동일).
구현 (profile_t1): 스냅샷 PdPortalAppear 위치 ↔ K 정적 MoPortal 위치 매칭으로 portal_table (12/12 해결: 0x70104035 260→259, 0x70106042 262→261, 0x7010701A 263→262 포함), arrival_pos (캡처값 우선, 없으면 규칙), build_move_zone(dest, src) 가 좌표 기록. ep_server 로그에 도착 좌표·출처 표시. selftest ALL OK.

[2026-10-01] 복원 #4 레벨업 · 드랍/줍기 · 상점 일반화 · 리액터 (사용자 요청: 던전 포탈은 캡처 후로 보류).
[CONFIRMED] 필요 EXP = LevelDb.maxMobXp(L) × mobs(L,L), mobs = T1 exe 0x569bb0 (a==b: 10a+90 / a>b: 5(a+b+18), 차≥10: 10b+140 / a<b: float표 0xe85884[min(b-a,10)]×(10a+90) 절사). 캡처 L2 1210·L3 1800·L4+L5 4870·L6 3750 일치.
[CONFIRMED 12/13] 처치 기본 EXP = mobs(몬스터 레벨, 캐릭터 레벨), 지급 = 2×기본 (T1 서버 배율). 몬스터 레벨 = PcMonsterAppear 4번째 vint.
PdChangeLevel 필드 = 마스크 비트 순서 [level u8][exp u32][u32 0, u32 SP][vitality][gain vint][u32 0][base vint]; 캡처 36B 처치 패킷 전부 바이트 동일, 레벨업 블록 = PrQuestReport 레벨업과 동일. SP: L4부터 레벨당 +1 (LIKELY).
인벤토리: 가방 24칸 (200 장비/400 소비/600 재료/800 퀘스트/1000 기타), PrChaSelect 에서 초기 슬롯 추출 (extract_t1_inventory.py → fixtures/T1-inventory.json, 진행 퀘스트 18·3574 포함). 항목 01 돈 / 03 슬롯 설정 / 05 수량 감소.
드랍: Monster Catalog b31 일반 드랍(확률/2^20) + 퀘스트 드랍(퀘스트 진행 중·미션 미완료), 돈 = round(ev(몬스터 레벨)×0.4), 확률 0.7 (LIKELY). 줍기 PqItemGet → PcZoRemove + PdStatArchive + PrItemGet. 퀘스트 킬/아이템 미션 PdQuestUpdateMission.
상점: PqShopBuy/Sell/Rebuy 일반 처리 (판매가 = b53/4). 같은 상태에서 T1-1 원본과 바이트 동일. 리액터: PqReactorTrigger → PrReactorTrigger (+사라짐·재생성 b1 ms, PiItemGive 퀘스트 필터). 버프·존 이펙트·상태 변화는 미생성(UNKNOWN).
동기화: 재생된 PrQuestReport 의 레벨/EXP/SP 를 서버가 따라감, PqChaSelect 때 세션 상태 초기화, 재생된 PrQuestAccept/PrInvenUse 슬롯 변경을 가방에 반영.
검증: selftest ALL OK (part6 신규: 캡처 108 패킷 재구성 동일, 생성 17종 원본 리더 디코드 OK), 처치·줍기·리액터 시뮬 1,000+ 패킷 디코드 오류 0. 실제 클라 확인은 사용자 플레이 대기.
미해결: 레벨업 후 HP/MP 최대치 갱신 패킷, 포션 사용 효과, 수리(내구도), 리액터 버프(약수 1111100·이속 1013067), 리액터 상태 변화(거석·울타리 문 등), vitality 감소량.

## [2026-10-01] 한국 클라 플레이 테스트 13개 문제 — 분석·수정 (1차: 몬스터 AI·드랍 위치·아이템 사용·상점 문구·NPC)
selftest: 수정 전 ALL OK → 수정 후 ALL OK (part7 몬스터 AI, part8 NPC 신규).
### 1/2/13 몬스터 이동·AI·드랍 위치
[CONFIRMED] 좌표 단위: u16 = K 맵 월드 × 4 (appear/K 스폰 중앙 4.00, n 532). 걷기 속도 = MonsterTable b21 × 4 (11 종 2,016/2,016), 달리기 = b22 × 4 (Approach 21/21).
[CONFIRMED] 캡처 이동 체인 연속 (x0 == 직전 x1, 1,506/1,506), 다음 이동 = 이동시간(거리/속도) + 대기 (중앙 7.0 s). ms 필드 항상 0.
[CONFIRMED] 드랍 위치 = 사망 순간 이동 구간 보간 위치 (캡처 7건 1~2 단위 이내). 기존 서버는 구간 끝점 사용 → 순간이동처럼 보임.
순간이동 원인 (기존 replay): ① dt 를 한 칸 밀려 적용 (패킷 k 다음에 dt_k 대기 → 도착 전 다음 구간 시작 → 스냅) ② 첫 구간 x0 ≠ 스냅샷 appear 위치 (캡처 143/489) ③ 루프 끝→처음 점프 ④ 부활 후 타임라인 중간부터 재개. PuChaPosNotify 무시와는 무관(플레이어 위치), 위치 보정 패킷은 캡처에 없음.
움직이지 않던 원인: 이동 fixture 가 T1-1 캡처(맵 257/258)만 → 260/261 등 데이터 없음.
[CONFIRMED] AI 순서: 피격 → PdIntelChangeState(5, 플레이어) + PcIntelMoveApproach(현재→플레이어 PuChaPosNotify 위치, 3.0, run) ~1.8 s 마다 재전송 → (몬스터 공격 PdSkillCast + 플레이어 PdStatArchive: 데미지 공식 UNKNOWN, 미구현) → 사망 8. PcIntelMoveStop + 상태 2 는 플레이어 이탈 시만 관측.
PuChaPosNotify: 본문 +17 u16 x,y = 월드 × 100 → /25 = 패킷 단위 (Approach 목표와 일치 8/12, 나머지는 다른 캐릭터/지연).
구현: 서버가 몬스터 위치 소유 (pos + 구간 보간), idle 배회 = 홈(K 스폰 지점 ×4, 261/262 는 가장 가까운 스폰 지점) + 캡처 측정 오프셋 분포 + 측정 대기 분포 (extract_t1_wander.py → fixtures/T1-monster-wander.json, LIKELY: 분포만 측정, 서버 난수 규칙 UNKNOWN), 피격 시 추적, 사망 위치 고정 → 드랍. 캡처 경로 replay(T1-1-moves) 제거.
검증: 맵 260 시뮬 46/46 이동, 시작점 점프 0, 드랍 = 보간 위치. part7: 캡처 AI 패킷 2,100 재구성 동일.
UNKNOWN: 몬스터 공격·데미지, 추적 포기, 그룹 어그로, idleMoveType 'path'(MoPath) — random 처럼 처리, 지형/충돌 (목적지 검증 없음).
### 3/12 아이템 사용·포션
[CONFIRMED] 사용 흐름: PuCharActivity_UseItem[item](시전, b30 ms) → PqInvenUse[slot] → PrInvenUse[1][slot][1]+inv(05 slot 1, 상자류 03 지급) + 스크립트 효과. 퀘스트 20(파란 슬라임 주스) = ItemTable b32 PiQuestAchieve[2, 20, 0] → PdQuestUpdateMission(20,0,0,1).
원인: 기존은 캡처 바이트 replay 로 PrInvenUse 만 전송 → 미션 갱신 없음. 수정: ItemTable(T1) b32 일반 처리 (PiQuestAchieve, PiRandomItemGive, PiItemGive). T1-1 원본과 PrInvenUse+PdQuestUpdateMission 바이트 동일 (selftest part3).
[CONFIRMED] 포션/음식 = PuCharUseSkill_Buff [skill = ItemTable b28][tick][slot]…[seq] → PdSkillCast(seq 반향) + 슬롯 -1 (T1-4 재구성 동일). 기존은 캡처와 같은 요청만 응답 → 다른 포션 무응답. 일반화함.
UNKNOWN/미생성: 버프 archive (serial, 01 뒤 u32), 0x40 archive, HP/MP 변화 (몬스터 공격 없음 → HP 감소 없음), PiBuffAttach, 레벨업 최대 HP/MP.
### 5 상점 "(사용 가능 횟수 만료)"
[CONFIRMED 정적] PdNpcInteractResponse +12 i32 = 서비스 사용 횟수: 0x9cc860→0x9cdec0 메뉴 '%d. %s' + 0 → 'useCountExpired', >0 → 'useCount_d', <0 → 없음. T1-2/T1-4 응답 12/12 = -1, T1-1 응답 5개 = 0 → 이 문구. 수정: -1 로 전송.
### 6/10/11 NPC 대화 한글 깨짐·접수대·우체통
[CONFIRMED] 일반 대화 문자열 = NpcTable b11 'start' 텍스트 (T1 응답 == T1 NpcTable b11, 태국어) → 한국 클라 폰트에 태국 문자 없음 → 네모. 퀘스트 대화는 클라 QuestTable(한국어). 수정: K NpcTable b11 같은 위치 문자열로 교체.
원인(10/11): 우체통·프란시스코·그레이시아스·초보자 길드 접수대 = 캡처 응답 없음 → Hello 무응답. 수정: 모든 스냅샷 NPC 에 K b11 'start' 로 응답 생성 (선택지 없음), 서비스 = NpcTable b8 목록 → PdInvokeGameService[svc][npc][16 0] (T1 26/26 형식), 14(우체통) → PdOnOpenPostBox[8 0] (3/3).
UNKNOWN: b11 선택지/Lua 스크립트 분기, 서비스 22 PdGuildInfo·16 PrGuildSearch 내용, 우체통 이후 메일 패킷.
### (2차) 4 충돌·구조물
[CONFIRMED 정적] 충돌 = 프랍 모델(.xs) 안의 'Collision' / 'CollisionOff' 노드 (클라 0xb62d20 / 0xb62d62 가 노드 이름 비교). 다리 = MoProp Prop/Evergreen/A/Bridge01.xs. 서버 관여 없음: T1 캡처에 위치 보정/이동 거부 패킷 0 (PuChaPosNotify 에 S→C 응답 없음).
→ 코드 변경 없음. "통과" 가 localhost 고유인지는 같은 다리에서 T1 실서버 비교 필요 [UNKNOWN]. 리액터 상태 변화(문 열림 등) 패킷은 캡처 없음 [UNKNOWN]. 리액터 무응답 정지는 지난 단계 PqReactorTrigger 로 해결된 별개 문제.
### 7 스킬 레벨업
[CONFIRMED] PqSchoolSkillLearn[skill] → PrSchoolSkillLearn [0][mask 0x20@10,0x01@11][0][1][skill][u8 level][u32 0][u32 사용 SP] (캡처 4/4 재구성 동일).
[정정 CONFIRMED] 레벨업 PdChangeLevel 의 SP 필드 = '사용한' 스킬 포인트 (습득 0→1→2→3, 레벨업은 값 유지). 지난 단계 "L4부터 레벨당 +1" 은 오류 → 제거.
원인: 습득이 캡처 replay (같은 요청 → 다음 캡처 응답, 마지막 반복) → 캡처된 레벨(2)에서 멈춤, 캡처 없는 스킬 무응답. 수정: SkillTable b17 [최대 레벨, 레벨별 항목] 기반 일반 처리, 비용 1 (b15=1 은 0, LIKELY). b17 v[2] = 필요 캐릭터 레벨 LIKELY → 로그만 (거부 안 함), 가용 SP 규칙 UNKNOWN (클라가 검사).
### 8 탈것
[CONFIRMED] 소환권 사용 PuInvenUseFuncItem[slot,item,serial,""] → 슬롯 -1 + PdVehicleAcquired[1][탈것][u32]. [CONFIRMED 정적] 탈것 id = item%10000 + (b23 isCashItem ? 24010000 : 24000000) (클라 0xa454e0). VehicleTable b5[0] = 탑승 스킬.
탑승/하차 = PuCharUseSkill_Buff/_BuffDetach(탑승 스킬, slot -1) → PdStatArchive [0202][player][1][탈것][SrBuff][9 0][on/off][10 0] + PdSkillCast(0xff) (캡처 12/12 재구성 동일).
원인: 소환권·탑승이 캡처 바이트 replay → 다른 소환권 무응답 → 탈것 창 미등록. 수정: 일반 처리. PdVehicleAcquired 3번째 u32 = 65535 (T2 로그인 목록 값; T1-4 237024499 의미 UNKNOWN).
### 9 망치 던지기
[CONFIRMED] PuCharUseSkill_AreaEvent[skill][tick][-1][x][y] → (쿨다운 0204, PdSkillCast, MP) + PdAreaEventCreate[area][owner][skill][0][x][y] + PdAreaEventMove[area][0][n][x][y], ~1.66 s 후 PcZoRemove. 원인: 핸들러 없음.
수정: 이펙트 (Create/Move/Remove) 만 생성 (재구성 동일). n = 3 (관측값, 의미 UNKNOWN). 서버 명중 판정·데미지·쿨다운·MP 미생성 [UNKNOWN].
### 검증
selftest ALL OK (part6 재구성 146 동일: 스킬 습득·탈것·탑승·영역 이벤트 추가). 시뮬: 포션·상자→소환권→탈것→탑승/하차·스킬 습득 4회·망치 던지기·NPC 3종+우체통 서비스 → 생성 패킷 전부 원본 리더 디코드 OK.
변경 파일: tools/local_server/{ep_server,profile_t1,messages,inventory,progression,ep_selftest}.py, 신규 extract_t1_wander.py + fixtures/T1-monster-wander.json. 사용 안 함: fixtures/T1-1-moves.json (캡처 경로 replay 제거).

## [2026-10-01] 한국 클라 2차 테스트 피드백 대응 (selftest 전 ALL OK → 후 ALL OK, part6 재구성 154 동일)
사용자 확인 OK: 몬스터 이동, 파란 슬라임 주스 퀘스트, NPC 대화, 우체통.
[CONFIRMED] 망치 던지기 방향: PdAreaEventMove n = 직전 PuChaPosNotify 방향 바이트(+10) (2/2: 7, 3). 기존 3 고정 → 항상 왼쪽. 수정.
[CONFIRMED] 전투 순서: 피격/시야 → PdIntelChangeState(4, 플레이어) + PdCombatCondition(플레이어,1) → ~1.0 s (5/5) 상태 5 + Approach → 어그로 해제: 상태 6 + PcIntelMoveTo(현재 → K 스폰 지점, 걷기 속도) (3/3) → PdCombatCondition(플레이어,0).
[LIKELY] 선공 = MonsterTable b23 존재 (T1-4: 3010009 b23 [2,2] 가 맞지 않고 899 를 거리 44/39 에서 경계 2/2; 살금 고양이 3010010 b23 없음 = 사용자 관찰 '주황 이름 비선공' 과 일치). AGGRO_RANGE 44, LEASH 80 (추적 중 최대 39, 해제 85/100/107), 전투 종료 3 s.
[UNKNOWN] 몬스터 공격: PdSkillCast(몬스터 b31 스킬) + 플레이어 PdStatArchive(HP, 데미지) 캡처 7건(데미지 1~9) — 공식 도출 불가 → 미구현. 스킬 MP 소모(T1-1 2160003/2160004 각 -1 MP, 표본 부족), 플레이어 HP/MP 모델 없음.
[CONFIRMED] 퀘스트 보상: 기본 EXP = QuestTable b34 × mobs(b7[1]) (7/7: 18,19,20,21,22,93,17), 지급 = 2×, 돈 = b35 (7/7), 아이템 = b37, 아이템 미션 물품 보고 시 회수(05). 수락 NPC = b15, 보고 NPC = b32.
→ 퀘스트 수락/보고 일반화 (캡처 replay 제거). 캡처 보고 6건 재구성 동일(시리얼 있는 1건 제외), T1-1 18 보고는 vitality 만 다름(퀘스트당 vitality 소모 UNKNOWN).
[CONFIRMED] 가방 = ItemClass b45 (가방 이름 = expandBag{Equip,Consume,Ingredient,Quest,Etc} 클래스): 2,3,8,93 → 400 (231002000 주스 → 406), 40 → 200, 61 → 600, 클래스 없음 231 → 800 / 202 → 1000. 나머지 범위는 LIKELY.
[CONFIRMED] 퀵슬롯: PrChangeQuickSlot = [1] + 요청 내용 (2/2) → 일반화 (기존 캐릭터 1509 전용 replay).
치유 물약: PuCharUseSkill_Heal [skill][tick][slot][1][target][0] (T2 1건) → 소모품으로 응답(시전 + 슬롯 -1). HP 회복 미생성 (HP 모델 없음, T2 응답 클래스 매핑 불확실).
신속 물약 III: 시전·소모는 응답되나 버프 archive 미생성 → 효과 없음. 버프 archive 의 serial / 01 뒤 u32 (T1-2 0x677a06d6, T1-4 0x6aa3fadc; 탈것은 0) 의미 UNKNOWN.
장비 입기/벗기: PqInvenMove [from][to][-1] 캡처 0건. PrInvenMove = [u32][mask][0]+archive (스키마) — 장비 슬롯 전체 기록(serial·프리셋·내구도) 재직렬화 필요 → 미구현 (정적 분석 필요).
길드 가입: PqGuildApplyMember[0x7fffffff,0] → PdGuildInfo 45,997 B (T1 실제 길드 데이터) + 길드 버프 + PdGuildApplyMsg → 길드 시스템 필요, 미구현.
맵 밖 이동: 스냅샷 appear 203/203 정지 상태·홈 정상(≤70) → 원인 = 지형/충돌 정보 없이 배회 목적지 선택 (지형 = 암호화 .trn, RegionList 는 보행 영역 아님: 검증 불일치). [UNKNOWN] 해결엔 지형 데이터 필요.

## [2026-10-01] 장비 이동 (착용/해제) — 클라이언트 정적 분석 → 구현 (몬스터 공격/데미지는 손대지 않음) — `analysis/reports/equipment-move.md`
selftest: 전 ALL OK → 후 ALL OK (part9 신규, 기존 재구성 154 동일).
[CONFIRMED 정적] PqInvenMove [from][to][n=-1 전체] (0x6f8cf0) / PrInvenMove [u32 result][archive] (0x6fca20) / 인벤토리 항목 kind 1-9 (reader 0x44f880, 적용 0x44f440): kind 6 = 이동/교환 [a][b][n][item a][item b], n=-1 → 기록 교환 → 재직렬화 불필요.
[CONFIRMED] 슬롯: 0-29 착용 (EquipSlotType 표 0xe7e738, 착용 13/13 일치), 200-1399 가방 6×24, 1400.. 창고. ItemClass→슬롯 0x521bb0 (오버레이 = b19), 반지 finger2 대체.
[CONFIRMED/LIKELY] 장착 조건 0x99ad40: b38 최소 레벨(+0x90), b41 성별(+0xa8, 서버 미검사), b40 직업 목록(+0x98, LIKELY), b39 최대 레벨(+0x94, LIKELY). tools/item_struct_offsets.py.
구현: extract_t1_inventory.py 재작성 (PrChaSelect 198 기록을 원본 리더 로그로 분리, 착용 포함 + 기록 원문 보존, 직업 31), inventory.Inventory.move / equip_check / equip_slots, ep_server.on_PqInvenMove → PrInvenMove[0][kind 6].
UNKNOWN: 거부 시 오류 코드 (응답 안 함), 장비 변경 후 서버 스탯/외형 패킷, 성별 인코딩, 신규 장비 아이템 전체 기록 생성.

## [2026-10-01] 커뮤니티 구현 기록(태국 서버 3–4일차) 대조 — COMMUNITY_REPORT / EXTERNAL_REFERENCE — `analysis/reports/community-reference-day3-4.md`
직접 증거 아님 → 코드 미적용. 기능 목록 대조표 작성 (구현/부분/미구현/증거 부족, T1/T2 캡처 수 병기).
새로 확인한 직접 증거: T2 PdStatArchive kind 7 = 착용 9·10 장비 기록 갱신 (내구도 30→29, 1건) / T2 로그인마다 PrChangeQuickSlot 11건 (초기 퀵슬롯) /
T1 다른 플레이어 PdChaAppear 27·Snapshots 325·PosNotify 809 / T2 IdlePath 3,675·MoveTo 42 (AI 표본 확장 가능) / 파티·거래·귓말 캡처 0.
우선 조사: ① 내구도/수리 (kind 7 정적 + GameConstDb durabilityLoss*) ② 버프 archive 필드 (포션 효과) ③ 지형 .trn ④ 초기 퀵슬롯 ⑤ 캐릭터 생성 ⑥ 채널 채팅.

## [2026-10-02] 내구도 감소 / 수리 — 정적 분석 + T1/T2 캡처 차분 → 구현 — `analysis/reports/durability-repair.md`
selftest: 수정 전 ALL OK → 수정 후 ALL OK (part6 재구성 154 동일, part10 신규 OK, part3 은 --durability-loss off 로 기동).
[CONFIRMED 정적] kind 7 = reader 상 kind 3 과 같음 ([u16 slot][아이템 기록 0xa24f30]), 적용 0x44f815 = 빈 슬롯이면 무시하는 기록 교체 → "차 있는 슬롯의 기록 갱신".
[CONFIRMED] 아이템 기록 = PrChaSelect·kind 3·kind 7 공통 (장비 장착/해제와 같은 records). 장비 하위객체 0x974e90: [u16 sub] 1 preset u32 · 2 u8 · 4 i16 내구도(+0xe) · 8/0x10 u8 · 0x40 소켓 · 0x80 u32(+0x3c) · 0x20/0x100/0x200/0x400 가변.
[정정 CONFIRMED] 이전의 "[u16 dur][u16 max]" 는 틀림. 첫 u16 은 sub 플래그. 최대 내구도는 패킷에 없음 = ItemTable b52 (+0xfc, 0x9933a0 이 비교, item_struct_offsets). community-reference-day3-4.md, equipment-move.md 정정.
[CONFIRMED] 캡처: 장비 기록 98건 (kind 7: 3). T2-031832 t=145156 PdStatArchive kind 7 slot 9·10 30→29 (유일), T1-4 PqRepair [4][16] → PrRepair kind 7 (slot 16 29→30, 나머지 바이트 동일) + 돈 −9 (유일). 둘 다 바이트 동일 재구성.
[CONFIRMED] PqRepair [u32 type][u32 slot]: type 4 = 단일 슬롯. [LIKELY] type 5 = 착용 전체 (IfRepairEquip, 착용 30칸 합산 후 송신; 응답 형식 캡처 없음). [UNKNOWN] type 6 (slotIdx −2).
수리 비용 = 클라 공식 0x9933a0/0x9928b0 정적 일반화: max(1, ceil(f32(value × repairCostModRate[grade] × f32(1−dur/max) × gem × mult))) × count, value = trunc(f32(ev[b44]×67−340) × 유형/부위 계수 × 0.01 + 0.5) × 100, grade = preset b3 또는 b46(기본 1).
캡처 대조는 1건만: 201526001 (Twohand, L1, common) 29/30 → value 800 → 8.0000007 → f32 8.00000095 → ceil 9 = 캡처. 다른 등급·부위·레벨은 정적으로만 맞춤. 보석 / +0x3c≠0 / sub 0x20 기록은 수리 거부 (UNKNOWN).
[LIKELY/UNKNOWN] 감소 규칙: GameConstDb durabilityLossChanceAtk 0.005 / Def 0.01 / LvlPenalty / DeathPenalty 20 은 클라가 로드만 함. T2 1건 = 피격 14·공격 약 10 이후 마지막 피격 45초 뒤 상의·하의 동시 −1. 조건·시점·대상 UNKNOWN. slot 10 이 다음 로그인에서 30 인 원인 UNKNOWN.
구현: inventory (parse_record, repair_cost, Inventory.durability/set_durability/wear/repair), messages (inv_update, pr_repair), ep_server.on_PqRepair 일반화 (캡처 재생 제거).
감소 `--durability-loss gameconst` (기본) = 응답한 공격 1회마다 ChanceAtk 로 mainHand −1 → **원본 규칙이 아닌 테스트용 추정 구현**. player_hit_taken 은 호출처 없음 (몬스터 공격 미구현). 테스트 옵션 --durability-loss-scale, --dur-set.
미확인: 실제 클라이언트에서 수리 UI·비용 표시 확인 안 함.

## [2026-10-02] 한국 클라 3차 테스트 피드백 대응 (로그 logs/ep-20261002-012229.log)
[정정] 이 테스트의 서버는 01:22 에 시작 → 내구도/수리 코드(01:42~01:43 수정) 적용 전 프로세스. 수리 창이 비고 내구도가 줄지 않은 것은 그 때문. 재시작 후 재검증 필요.
[정정] 직전 기록의 "selftest part10 OK" 는 part10 이 main 에 연결되지 않은 채 단독 실행으로만 확인한 것. 이번에 연결 → 전체 실행에서 ALL OK (part6 154 동일, part9, part10).
수정 (selftest 전 ALL OK → 후 ALL OK):
- 망치 던지기가 계속 남음: 날아가는 중(1.66 s)에 포탈 이동 → zone 이 바뀌어 PcZoRemove 생략 → 클라에 남음. 수정: 영역 인스턴스 추적, 맵 이동 시와 수명 만료 시 1회 PcZoRemove.
  [UNKNOWN 유지] 망치 판정·데미지: T1-1 캡처에서 서버가 대상 archive 를 만듦 (클라는 대상 미전송), 표본 1건 (데미지 0x67, 처치) → 공식 도출 불가, 미구현. 무쇠망치는 Dd(클라가 대상 전송)라 정상.
- 장비 장착 안 됨: [CONFIRMED 정적] 클라 0x957db6 = 착용 슬롯과 다른 슬롯 사이 이동은 항상 착용 슬롯을 from 으로 송신 → 장착 = [빈 착용][가방][-1]. 수정: n=-1 이고 from 이 비고 to 에 아이템 → 맞교환으로 처리 (inventory.move).
- 묘목 2개 후 드랍 중단: [CONFIRMED] T1-1 퀘스트 21 = 묘목 4개 드랍 (2번째 0x60009ce3 은 줍지 않음), 가방 3개가 될 때까지 계속 드랍. 기존 "가방 + 땅" 규칙이 틀렸음 → 가방 수량만 셈 (_mission_full).
- 꼬마/빨간 토토 선공: b23 [2,2] 은 3010004/5/9 공통 → 기존 b23 규칙 오류. [LIKELY] 선공 = MonsterTable b11 (캡처의 무피격 경계 = 3010009 만 8회, b11=1; 3010004/5 등장 192회·3010010 0회). 클라 'isAggressive' 속성 파서 0x77505d 의 데이터 출처 UNKNOWN.
미수정 (근거 부족):
- 오브젝트 통과: 충돌 = 클라 프랍(.xs Collision 노드), T1 캡처에 위치 보정 패킷 0. 같은 지점 T1 실서버 캡처로 "실서버에서도 통과하는지"는 판정 가능.
- 그레이시아스 마이플래닛: NpcTable b8 서비스 없음, 마이플래닛 패킷 캡처 0 → 캡처 필요.
- 탈것 탑승 중 스킬: T1-2 에서 탑승(0x203372) 후 BuffDetach 없이 Dd 10회 → 실서버도 허용으로 보임 (클라 판정).
- 포션: 시전·소모만 응답, HP/MP 모델 없음 (몬스터 공격 미구현이라 HP 가 항상 최대), 버프 archive 필드 UNKNOWN.
- 미처리 PqSwapQuickSlot (퀵슬롯 교체), PuCharActivity_UseItem (T1 도 직접 응답 없음).
변경: ep_server.py (area 제거, _mission_full), inventory.py (move 순서), profile_t1.py (선공 b11), ep_selftest.py (part9 장착 케이스, part10 area/퀘스트 드랍, part10 main 연결).

## [2026-10-02] 서버 소유 캐릭터 상태 + 저장 (캡처 재생 → 상태 직렬화) — `analysis/reports/server-character-state.md`
selftest: 수정 전 ALL OK → 수정 후 ALL OK (part6 154 동일, part11 신규, part3 재진입 기대값 257 → 258 = 캡처 T1-1 c5 와 같음).
[CONFIRMED] PrChaSelect 전 필드 분할 (원본 리더): StatArchive(레벨 bit0, HP/MP bit1/2 vint, 스킬 bit85, EXP bit87, 사용 SP bit88, 활력 bit94) + 이름 + 인벤토리(돈 = 0x450fe0 +0, T1-1 82) + 기록 198 + 완료 퀘스트 비트맵 2048 B(LIKELY: 17, 93) + 진행 퀘스트 [id][5×u32] + 퀵슬롯 18×[u8 종류][u32 id] + UNKNOWN 나머지(업적·친구 등, 템플릿 유지).
구현: char_store.py (템플릿 세그먼트 직렬화, saves/character-<id>.json 원자적 저장), extract_char_template.py (템플릿 → 캡처 바이트 동일 왕복), PrChaList 도 상태에서 생성(외형 기록 규칙 13/13).
서버: PqChaSelect 시 리셋 제거, 상태 = 저장 (자동 5 s / 캐릭터 선택 / PqChaOut / 연결 종료 / 서버 종료). 돈 추적 (모든 kind 1 → money_delta, 클라 0x44f479 와 같은 클램프). 퀘스트 완료 집합, 퀵슬롯(Change/Swap) 저장, 탈것 저장 + 로그인 후 PdVehicleAcquired (T2 5/5 형식), 새 장비 기록 [05][item][0004][내구도] (T2 형식).
[CONFIRMED 2/2] 재접속 위치 = 마지막 PuChaPosNotify x,y (T1-1 258 (56.73,61.33), T2 (74.75,116.67)). [LIKELY 1/2] z = (u16 +21 − 0x8000)/100. → 맵 + 위치 저장, 진입 PdChaMoveZone 생성.
[CONFIRMED 7/7] zoneKey = [u32 1][u16 map_id][0×10] → 캡처 없는 맵의 PdChaMoveZone 생성 가능. 단 Appear(NPC/포탈/리액터/몬스터) 생성 전이라 미적용 (빈 맵·출구 없음 방지). 다음 단계 = Appear 생성 + 7개 스냅샷 재구성 비교.
HP/MP 조사: PdStatArchive mask0 0x02 HP(피격) / 0x06 HP+MP / 0x04 MP. T2 회복 +13 HP/1.5 s, T1-2 +2 MP/30 s, 스킬 MP −1(T1-2)/−4~5(T2). 최대값·데미지 공식 UNKNOWN → 상태 필드만 저장.
버프: bit 89 원소 구조 (0x437840 / 0x671600) CONFIRMED, 버프 id = BuffTable ref, 나머지 UNKNOWN. 충돌: 서버 교정 패킷 0, PuLeaveLog_Position = 8 s 레벨/EXP/맵/좌표 기록(LIKELY). 실서버 캡처 필요 9항목 정리.
테스트 로그: SAVE load/write, CHARSTATE select, PdChaMoveZone built(saved map … at last position …). 옵션 --save-dir / --no-save / --autosave-s.
변경: char_store.py(신규), extract_char_template.py(신규), fixtures/T1-char-template.json(신규), ep_server.py, inventory.py, ep_selftest.py.
미확인: 실제 한국 클라이언트 테스트 (캐릭터 선택·입장·맵 이동·재접속·서버 재시작 후 유지).

## [2026-10-02] 맵 진입 상태 생성 1–3단계: PdChaMoveZone 일반화 + NPC Appear (캡처 재생 → World State 직렬화) — `analysis/reports/appear-generation.md`
selftest: 수정 전 ALL OK → 수정 후 ALL OK (part6 154 동일, part12 신규). 서버 출력 차이 = 로그 출처 표시뿐 (7개 맵 진입 배치 바이트 동일).
신규: world_state.py (World/MapState/NpcState + pd_cha_move_zone / pd_npc_appear, 데이터 = K 맵 파일 via map-catalog.json), appear_gen_check.py (→ analysis/appear-gen/check.json).
[CONFIRMED 22/23] PdChaMoveZone 직렬화 = T1 캡처 바이트 동일 (입력: 맵·player·위치·field2). 차이 1 = T1-2 첫 진입 꼬리 +57/+61 = 01 (UNKNOWN, 맞추지 않음). +56 flag 1 = 진입 62 B (6/6), 0 = 포탈 73 B (17/17).
[UNKNOWN] field2 (+24): 서버 실행·맵 그룹별 값 (unix 시각처럼 보임, T2=0) → 캡처 템플릿 값 유지.
변경: 진입 PdChaMoveZone 이 62 B 진입 형식으로 생성 (전: 73 B 포탈 템플릿) — T1-1 재접속 c5 와 바이트 동일.
[CONFIRMED 50/50 정적 NPC] PdNpcAppear = [inst 0x70000000|map<<12|index][npcId][round(pos×4) x,y][orient f32×4 / 0][0…][state 1][0]. 92 패킷 중 88 동일, 경로 NPC 4010022 (state 3 꼬리 UNKNOWN) 3, 맵 파일에 없는 263 0x70107045 1 → 이 둘만 캡처 바이트.
서버: --appear-gen npc (기본) / none, NPC 대화 id 조회 world 폴백, 테스트 옵션 --uncaptured-maps (캡처 없는 맵 진입 허용, NPC 만 생성) + --start-map N.
Appear 4종 구조 1차 정리 (보고서 2장): 진입 순서 NPC→Portal→Reactor→Monster→PdChangeLevel×2, 포탈/리액터/몬스터 필드는 다음 단계.
미실시: 실제 한국 클라 테스트 (권장: `RunEverPlanetServer.bat --uncaptured-maps --start-map 513`, Skylight Harbor NPC 29). 핸들러 시뮬레이션에서는 진입·NPC 29 전송·대화 응답 확인 (클라 동작 아님).
[2026-10-02 사용자 실제 한국 클라 테스트] 513 (--uncaptured-maps --start-map 513): 맵 진입·플레이어 표시·NPC 29명 표시/위치/방향·NPC 대화 모두 정상. 기존 캡처 맵 NPC 표시·대화도 기존과 동일. → NPC Appear 일반화 실제 클라 CONFIRMED.

## [2026-10-02] 맵 진입 상태 생성 4단계: Portal Appear 일반화 — `analysis/reports/appear-generation.md` 5장
selftest: 수정 전 ALL OK → 수정 후 ALL OK (part6 154 동일, part12 갱신, part13 신규).
[CONFIRMED 13/13] PdPortalAppear = [inst][u16 0][u16 0][u8 1][f32 pos ×3][f32×4 회전 (orient 없으면 1,0,0,0)][u32 목적지 코드][u32 0][u8 isInvisible][u8 1][wstr modelPath]. 27/27 캡처 패킷 바이트 동일. 목적지 코드: nG:M → 0 (11/11), iN → 0x400000|N<<10 (LIKELY 2/2).
[CONFIRMED 13/13] 포탈 목적지 = 맵 파일 targetMapId (nG:M → G×256+M).
[CONFIRMED 2/2] 다중 스폰 맵의 포탈 슬롯 = NPC 수 + 실제 스폰 몬스터 수 (261 0x29, 262 0x41) → 스냅샷 몬스터 수 사용, 캡처 없는 맵은 최댓값 (실제 롤 UNKNOWN).
[UNKNOWN] orient/targetMapObjectId/portalType/enterGeneralScriptId/checkChaLevelLimit (캡처 포탈에 없음), 상수 필드 4개.
서버: --appear-gen 기본 npc,portal. PuEnterPortal = world 포탈 → targetMapId → PdChaMoveZone 직렬화 (캡처 포탈 이동 9종 중 8 바이트 동일, 0x7010300C 는 field2 만 다름 — 맵별 field2 를 첫 캡처값으로 통일). 캡처 없는 맵 = NPC + 포탈 생성, 캡처 없는 맵끼리 이동 가능 (--uncaptured-maps).
변경: world_state.py (PortalState, pd_portal_appear, 몬스터 슬롯), profile_t1.py (entry batch 포탈, portal_dest, mz_field2), ep_server.py (on_PuEnterPortal), appear_gen_check.py (포탈·목적지), ep_selftest.py (part13).
미실시: 실제 한국 클라 포탈 테스트 (권장: `RunEverPlanetServer.bat --uncaptured-maps --start-map 513` → 포탈 5개 표시, n2:6 → 518 → 513 복귀, 캡처 맵 포탈 기존과 동일 여부).
[2026-10-02 사용자 실제 한국 클라 테스트] 포탈: 513 포탈 5개·n2:31(543) 모델 포탈 표시, 513→518 이동, 518 NPC 4 + 포탈 3 표시, 518→513 복귀, 기존 257~263 포탈 표시·이동 모두 정상, 특이사항 없음 → Portal Appear 일반화 실제 클라 CONFIRMED.

## [2026-10-02] 맵 진입 상태 생성 5단계: Reactor Appear 일반화 — `analysis/reports/appear-generation.md` 7장
selftest: 수정 전 ALL OK → 수정 후 ALL OK (part6 154 동일, part13 갱신, part14 신규).
[CONFIRMED 144/144] PdReactorAppear = [inst][reactorId][u32 순번][i32 −1][f32 pos ×3 (heightOffset 미반영)][f32×4 orient (없으면 1,0,0,0)][f32 scale (없으면 1.0)][u32 0][u32 시계][wstr ""][cnt 0][u8 0][u8 0]. 시계를 입력으로 주면 캡처 164/164 바이트 동일.
[CONFIRMED 4/4 세션] 시계 = 전송 시각의 서버 ms 시계 = PrSyncTick u64 상위 dword 와 같은 시계 (차이 ≤ 51 ms). 이전 추정 "스폰 시각" 은 틀림 (재진입 간격만큼 증가). 이 서버는 자신의 PrSyncTick 상위 dword 를 보냄 (이전: 캡처값 그대로). 클라 사용처 UNKNOWN.
[LIKELY] 순번 = ReactorTable b3=1 리액터의 맵 내 1부터 순번 (5/5 비영 값 일치, 261 거석 1/2/3). 의미 UNKNOWN.
[UNKNOWN] tag / firstTimeoutBonus (캡처 리액터에 없음), 상수 필드, 리액터 상태 표현 (Appear 에서 확인 안 됨, 추정하지 않음).
서버: --appear-gen 기본 npc,portal,reactor. 진입·리스폰 Appear 와 트리거 대상 (zone_reactors) 이 world 상태 → 캡처 없는 맵 리액터도 트리거 가능. PiGatherResource 는 여전히 미구현.
변경: world_state.py (ReactorState, pd_reactor_appear, server_clock_hi), profile_t1.py (entry batch 리액터, zone_reactors), ep_server.py (리스폰), appear_gen_check.py (리액터·시계), ep_selftest.py (part14).
미실시: 실제 한국 클라 리액터 테스트 (513 리액터 21, 518 리액터 81 표시·상호작용·리스폰, 캡처 맵 약수/고사리/거석/울타리 문).
[2026-10-02 사용자 실제 한국 클라 테스트] 리액터: 표시 정상으로 판단. 수선화/광맥 채집은 전문기술 필요 → 미검증 (PiGatherResource 는 전문기술 캐릭터/캡처 확보 후 별도 작업). 발견: 로돈 맵 NPC 겹침, 로돈 포탈 위치/매핑 불일치 의심, 이타카 '쉬어가는 해안' 몬스터 0 (확인 요청).

## [2026-10-02] 로돈 NPC 겹침/포탈 분석 + '쉬어가는 해안' 몬스터 0 + 맵 진입 상태 생성 6단계: Monster Appear — `analysis/reports/appear-generation.md` 8~10장
selftest: 수정 전 ALL OK → 수정 후 ALL OK (part6 154 동일, part12~14 유지, part15 신규).
[발견·원인] 로돈 2049 NPC 겹침 = 맵 파일에 같은 캐릭터 여러 버전 (폴로 3, 보스지므 2, 마호 2; 이름 동일·판매 목록 다름) 이 거의 같은 좌표. 452 맵 중 2049 에만 있음. 좌표 파싱·inst 순번·중복 생성 문제 아님. 실서버가 띄우는 버전 UNKNOWN → SUSPECTED 규칙: 같은 이름 1.5 이내 묶음은 첫 번째만 Appear (48→44, 캡처 맵 영향 0).
[발견·원인] 로돈 포탈 = 중앙의 숨김 hubLoad 포탈 (targetMapId n3:1) 을 밟아 769 로 이동. 각 마을 숨김 hubSave 12개 → n8:1. 마을↔hub 되돌아오는 포탈 없음 → 도착이 "첫 포탈 규칙". LIKELY 해석: hubSave 출발지 저장 → hubLoad 복귀. 구현: 캐릭터 상태 hub_origin (세이브 포함), 도착 = 반대편 hub 포탈 옆. 실서버 동작 UNKNOWN. MoBreakable 슬롯 점유 여부 UNKNOWN.
[원인] '쉬어가는 해안' = n2:3 = 515 (MoMonster 63, 레벨 10~12) — 캡처 없는 맵 몬스터를 아직 생성하지 않았던 것. 몬스터 없는 맵 (513 등) 은 0 마리 정상 상태로 처리.
[CONFIRMED] PcMonsterAppear: 레벨 = u8 (원본 리더; 기존 appear_level_pos 의 vint 읽기 수정), HP 최대 = CombatStatPresetDb DefaultPreset[레벨].maxHp × 프리셋 hpMultiplier (MonsterTable b7) × GameConstDb hpModRate (664/667, 나머지 3 = 피해 HP), 레벨 = 포인트 후보 min~max (532/532), monsterId ∈ 포인트 후보 (532/532), 위치 7회 반복 + NPC 경로 상태 꼬리.
[LIKELY] 등급 바이트 2 = veteran (1/1), 다중 스폰 맵 슬롯 = 포인트 순서·연속. [UNKNOWN] f6 (2/1), 마지막 u8, 초기 스폰 반경 (스폰 포인트에 생성), veteran/chief 롤 (안 함).
비교: 스냅샷 366 중 355 바이트 동일 (캡처 롤 입력), 11 = 설명된 차이 (피해 HP 1, 73 B 3, 끝 u8 1, f6 6).
서버: --appear-gen 기본 npc,portal,reactor,monster. MonsterState (롤 1회, 캡처 맵은 캡처 롤) → 진입 Appear / zone_monsters (최대 HP 공식, regenTime, home) / 리스폰 (스폰 위치·최대 HP). 73 B 회색 인스턴스도 정상 생성. 261/262 리스폰 가능해짐.
변경: world_state.py (MonsterState, roll_point, pd_monster_appear, combat_tables, npc_hidden, hub_portal/near), profile_t1.py, ep_server.py (hub 포탈, hub_origin 저장, 리스폰), appear_gen_check.py (몬스터), ep_selftest.py (part15).
보류: PiGatherResource 채집 보상 (전문기술 캐릭터/캡처 확보 후).
미실시: 실제 한국 클라 테스트 — 515 (몬스터 있음), 513 (몬스터 없음), 513 hubSave → 2049 → hubLoad 복귀, 캡처 맵 회귀 (보고서 10장 표).

## [2026-10-02] 구조물 충돌 분석 (Monster 후속 보류) — `analysis/reports/collision-analysis.md`
selftest: 수정 전 ALL OK → 수정 후 ALL OK (part6 154 동일, part16 신규). 서버 동작 변경 없음 (진단 로그만 추가).
[CONFIRMED] XDIC 형식 해독: [XDIC][종류 8][n][n×12 표 = epcrypt 키 0xf491a012 (클라 0xaf74d0)] + 청크 ('R' 원본 / 'Z' QuickLZ / 0x03 QuickLZ 헤더) — .xs 씬그래프, .smy 요약, .trn (ALT2 고도 177×129, BMK1, FAL2, SMP1, AMP1, CNK1, VIL1) 모두 읽힘. 도구 tools/collision/xdic.py, prop_collision.py.
[CONFIRMED 정적] 노드 이름 '$' 접두 → 충돌 메시 생성 (Thai 0xb62be0→0xb63aa0→0xb66200 / K 0xb617f0→0xb626b0→0xb64e10), '$block' 별도, 'Collision'/'CollisionOff' 상속. 건물에는 숨은 '$block' 메시 (구조물 583/1401) — 차단 데이터는 클라 리소스에 있음.
[CONFIRMED] 광물 = 리액터 엔티티 (서버 PdReactorAppear) 의 '$' 메시. Gadget/*.nav 는 아바타 애니메이션 (충돌 무관). 구조물 = 클라가 맵 파일에서 로드하는 MoProp → 차이는 데이터가 아니라 생성 경로.
[CONFIRMED 캡처] 자기 위치 보정 S→C 0 (T1 PuChaPosNotify 1200 / T2 643). S→C PdChaPosNotify 809 = 다른 플레이어. 진입 직후 실서버만 보내는 클래스에 충돌 관련 없음.
[LIKELY] 실서버는 건물 벽을 막음: T1 궤적 2,009점 중 건물 $block 진입은 가장자리 0.9 이내 / 다리·발판·문뿐.
[UNKNOWN] 원인 (한국 클라의 프랍 충돌 미적용 / 서버 요인), 이동 충돌 검사 함수, BMK1 의미 (구조물과 무관 확인), MoPath block* (맵 경계선) 사용 여부, 보정용 패킷.
조치: 위치 보정 미구현 (보정 패킷 UNKNOWN, 임의 충돌 금지). 진단 collision_diag.py — POS 1 s 로그 + 실제 $block AABB 진입/이탈 로그 (--no-collision-log).
테스트: 한국 클라 `RunEverPlanetServer.bat --start-map 259` (무기 상점 (121.9,55.8) 등 9항목), 비교 A 태국 T1 클라 + localhost, B T2 실서버 관찰, C Frida (K 0xb64e10/0xb626b0).
변경: tools/collision/xdic.py·prop_collision.py (신규), tools/local_server/collision_diag.py (신규), ep_server.py (진단 훅, 옵션), ep_selftest.py (part16), analysis/collision/{257,258,259,513}.json.
[2026-10-02 사용자 정정] 플레이어: 울타리·건물·구조물 모두 통과 / 몬스터: 건물 통과, 울타리 등 일부에서 막히는 것처럼 보임 / 멀어지면 순간이동. → collision-analysis.md 10~15장.
[CONFIRMED 로그 ep-20261002-184509 2441~2443 s] 순간이동 = leash (aggro release, respawn 아님): 플레이어가 (164,195) 에서 근접 공격한 몬스터를 서버는 (106,244) 로 계산 (거리 76) → PcIntelMoveTo 시작점 = 서버 위치 → 클라 스냅. 서버 배회 경로 스폰→(106,244) 가 Restaurant01 충돌 메시 관통. 불일치 원인 (클라가 막음 / 첫 이동 무시 등) UNKNOWN.
[CONFIRMED] MESH 청크 해독 (정점 = boundingBox 일치, 무작위 300 모델 95 %) → tools/collision/geometry.py (클라 규칙의 충돌 메시 → 2D 벽 선분).
[실서버 캡처] 몬스터 이동도 충돌 메시를 직선 관통 (257 27 %, 258 40 %…) → 서버 경로 보정 (B) 근거 없음. 울타리/건물 차이는 데이터 종류로 설명 안 됨 (UNKNOWN).
추가: AI 진단 로그 (LEASH/DIVERGENCE 항상, --ai-log 전체), 실험 옵션 --wander-avoid-walls / --ai-resync-on-hit (기본 꺼짐). 기본 동작 변경 없음. selftest ALL OK (part6 154 동일).
변경: ep_server.py (AI 로그·실험 옵션), tools/collision/xdic.py (decode_mesh), prop_collision.py (상속 플래그), geometry.py (신규), ep_selftest.py (respawn 문구).
다음 테스트: `RunEverPlanetServer.bat --uncaptured-maps --start-map 515 --ai-log` (+ 실험 옵션 비교), 플레이어 충돌은 7.1/7.2 비교 테스트.

## [2026-10-02] 몬스터 개체 수 / aggro·leash 상태 검증 (사용자 테스트 2건) — `analysis/reports/monster-spawn-ai-check.md`
selftest: 수정 전 ALL OK → 수정 후 ALL OK (part6 154 동일, part15 개체 수 검사 갱신).
[CONFIRMED 숫자] 스폰 포인트 / T1 캡처 / 현재 서버: 257 27/27/27, 258 29/29/29, 260 47/47(46 은 사망 시점)/46→47, 261 30/37/37, 262 44/61/61, 263 6/6/6. T2 캡처 261 30, 262 44 (= 포인트 수).
[CONFIRMED] T1 = 다중 스폰 포인트 spawnNumberNPb 롤 (37/61 = 기대값 36.8/62.4), T2 = 포인트당 1 (동적 인스턴스). 둘 다 프리서버 → 원본 규칙 UNKNOWN. 맵 데이터에 maxCount 없음. T1 사망 → 같은 인스턴스 regenTime+0~1.1 s 재등장 28/28.
[수정] 260 빈 슬롯 (기준 스냅샷에 죽어 있던 1마리) → 단일 스폰 맵은 스냅샷에 없는 포인트 슬롯 생성. 515 는 T1 규칙 ≈98 (구현 오류 아님), `--spawn-rule one` 으로 T2 규칙 63 비교 가능.
[CONFIRMED 로그] 테스트2 회색 = leash state 6 후 복귀 완료 시 state 패킷 없음 → 클라 state 6 유지. state 2 = 복귀 후 idle (T2 4/4, T1 1/1) → `--idle-state-on-return` (기본 꺼짐, T1 복귀 후 동작은 캡처 없음).
[CONFIRMED 로그] 테스트1 계속 추격 = 서버 거리 최대 43 < leash 80 (플레이어 평균 이동 < 몬스터 run). 실서버 leash 3건: 플레이어–몬스터 84/106/99, 플레이어–스폰 120/132/155 → 규칙 구분 UNKNOWN, leash 미변경.
추가: AI STATE 로그 (모든 PdIntelChangeState + 위치·거리·스폰 거리·HP). 충돌 변경 없음 (테스트2 의 건물 회피 = 서버 배회 목표 제한 결과).

## [2026-10-03] 충돌 시스템 복원 (몬스터 밀도 보류) — 원본 클라 역추적 → CollisionWorld 프로토타입 — `analysis/reports/collision-analysis.md` 16~22장
selftest: 수정 전 ALL OK → 수정 후 ALL OK (part 1~16 출력 동일, part17 신규).
[CONFIRMED 정적, Thai/K 19개 함수 시그니처 일치] 플레이어 충돌 = 클라: Physics (CzCharacterBase 전용, 0x8874f0) → 매 스텝 0x6cfca0 sweep = 지형 + **MoPath id="block*" 벽 (z −30..30)** + 맵 경계 + 액체 + MapEntity '$' 프랍 CmMesh (0x6d0460). 끼임 방지 0x725a50 (자기 위치가 메시 안이면 그 엔티티 충돌 끔).
[CONFIRMED 정적] footable/$block 비트는 바닥 질의 전용 → '$' 메시는 풀 포함 모두 수평 차단. 몬스터 (CzMonster→CzIntel→CzUnit→CzObject) 는 Physics 없음 → 클라 수평 충돌 없음, 바닥 높이만 (0x61b290).
[정정] '$' 플래그: 이름 있는 노드는 매번 '$' 여부로 재계산 (이전: 자식 상속) → prop_collision.collision_flag().
[CONFIRMED 캡처] 자기 위치 보정 패킷 0 (기존), PdChaMoveServer = 서버 주소. [LIKELY] 실서버 궤적은 벽을 대조군의 0.3~0.65배만 가로지름 (track_check.py).
구현: tools/collision/world.py (CollisionWorld, 2D 원 collide-and-slide, 벽 종류 mesh/block/mopath/border), tools/local_server/collision_move.py (ServerCollision), ep_server: 몬스터 배회/추격/복귀 = 충돌 경로 (기본 켜짐, --no-monster-collision), 플레이어 = 검사 로그 `COLLISION PLAYER passed through` (보정 없음, --player-collision off). --wander-avoid-walls 는 실험 옵션으로 유지.
테스트 part17: A 열린 땅 동일 / B 무기상점 4방향 정지 / C 울타리 / D 대각 slide / E 충돌 없는 장식물 통과 / F 몬스터 패킷 (열린 땅 불변, 서버 AI 스레드 515 사례 관통 0) / G 맵 전환·스폰 448~458 끼임 0 / MoPath block — 전부 OK.
[UNKNOWN] 한국 클라가 localhost 에서 통과하는 원인 → 런타임 프로브 tools/collision/collision_probe.py --build K (사용자 관리자 실행) 로 판정: sweep 미호출 / 프랍 노드 0 / 끼임 방지 / 응답 단계.
다음: 사용자 테스트 — `RunEverPlanetServer.bat --start-map 259` + 프로브, 몬스터는 `--uncaptured-maps --start-map 515 --ai-log` 로 건물 관통·순간이동 감소 확인.

## [2026-10-03] sweep hit → 최종 위치 경로 추적 (사용자 프로브 결과) — `analysis/reports/collision-analysis.md` 23~26장
[CONFIRMED 정적] chain: CzCharacter 0x872af0 → Physics 0x888d10 → 0x889070 → walkGround 0x889390 → groundStep 0x889940 (sweep 3회: step-up / 수평 / down) → 0x6cfca0 (+프랍 0x6d0460) → 위치 0x887ba0 → 0x412870 CzObject 위치. hit 이고 t×거리<0.1 → 0 반환 → slideStep 0x88a010 → 실패 시 정지. 별도 enable/레이어/플레이어 필터 없음.
[CONFIRMED] 결과 구조체 +0x58 위치, +0x70 t, +0x74 종류 (1 지형 2/3 MoPath block 4 액체 5 프랍), +0x78 노드. 태국·한국 40개 함수 전체 명령어 비교 차이 0.
[LIKELY] 프로브 hit = 정확히 1/3 → ③ 바닥 접촉뿐, 수평 sweep 은 프랍 hit 없음. MoPath block02 (상점 동쪽) 는 막힘. → "hit 가 이동에 연결 안 됨" 이 아니라 "프랍이 수평 hit 로 안 나옴".
[UNKNOWN] 프랍 단계 (수집 노드에 상점 없음 / bbox / BvTree 0 / 삼각형 미스 / t 비교) → tools/collision/collision_probe_detail.py --build K (사용자 실행). 서버 CollisionWorld·--wander-avoid-walls 무변경.

## [2026-10-03] 플레이어 건물 충돌 K vs T1 비교 준비 — `analysis/reports/collision-k-vs-t1.md`
[CONFIRMED] K·T1 충돌 체인 40개 함수 동일 + 맵 259 파일 (T1.bml/.bml.xml/.trn/.smy)·WeaponShop00/T1Fence01/EverHouse* 모델 SHA-256 동일 (T1 아카이브 pk_1950e6d5 / pk_1b7f4266 스크래치 추출). → 차이는 런타임 상태로만 가능.
[CONFIRMED 데이터] Evergreen/T1/WeaponShop00 충돌 노드 6개 ($WeaponShop00, $Object01 하위, $ch, $ch01, $block, $Box01), Object01 만 비충돌.
추가: collision_probe_detail.py 확장 (groundStep/slideStep/walkGround/MapEntity 기록, exe 경로 검사 + --list, 덮어쓰기 금지), RunT1Client.bat (EP_LAUNCH + 인자, 원본 무수정, 다른 GameClient 실행 중이면 중단), probe_compare.py (단계별 비교 + A~E 판정, 보고서 RESULTS 블록 갱신; 합성 데이터로 동작 확인).
[미실행] K 상세 프로브·T1 상세 프로브 모두 아직 없음 — 게임 조작·관리자 attach 필요 → 사용자 실행 (보고서 7장). 서버·몬스터·--wander-avoid-walls 무변경.

## [2026-10-03] K vs T1 상세 프로브 실측 — `analysis/reports/collision-k-vs-t1.md` 9~12장
[CONFIRMED 실측] K 통과 / T1 차단. K 수집 충돌 노드 월드 행렬 (PhysicsProperty+0x8c) 351/379 단위행렬 → bbox 실패 → BvTree 0 → type5 hit 없음. T1 351/351 실제 위치 → BvTree·hit·차단 정상. K 도 행렬이 실제 위치인 구간 (x≈75, 101~106) 에서는 hit·차단.
[CONFIRMED 정적] 행렬 갱신 = Animatable::rewind/animate (T1 0xb50bb0/0xb50c70, K 0xb3b210/0xb3b2d0) 가 SiNode 월드 → +0x24, 컨텍스트 소멸 0x6ce850 이 +0x24 → +0x8c. 노드 animate = RenderItem::[9]/[10] (0xb40600/0xb40730). 모두 K=T1 동일.
[UNKNOWN] K 에서 프랍 노드 animate 가 안 도는 런타임 조건 → tools/collision/collision_probe_anim.py (사용자 실행). RunT1Client.bat 괄호 버그 수정.

## [2026-10-05] K 클라 요청(C2S) 전수 감사 + 추격 순간이동 원인 + 소모품 버프 + 여행 거점 — `analysis/world/k-client-request-audit.md`, `analysis/world/aggro/README.md`
selftest: 수정 전 ALL OK (1~28) → 수정 후 ALL OK (1~30, part29 추격 모델 / part30 소모품 버프·이벤트 지역·칭호·여행 거점 신규).
[CONFIRMED] Pq/Pu 336 클래스 K = T1 (차이 0). 관측 96, 서버 핸들러 84, 관측됐지만 미처리 10 (캐릭터 생성, ForceMove 스킬, 전문기술 배우기 등), 미관측 240 (기능별 표). 도구 tools/c2s_inventory.py · c2s_response_profile.py · c2s_followers.py · t1_buffs.py · aggro_cases.py.
[CONFIRMED K 정적] CzIntel::setMoveTo K 0x6ffb90 = T1 0x5172a0 (405 명령어 동일): 새 이동 경로가 클라 표시 위치에서 거리² > 64 (패킷 8 = 월드 2) 면 경로 시작점으로 재설정 = 순간이동, 이내면 합류 (≤1.2배속). Approach 목표 = 대상 엔티티 클라 위치 (패킷 x1,y1 아님), 매 프레임 추적 (0x518cc0), range 는 패킷 단위 (3.0). 클라 몬스터 경로 = 1 월드 단위 격자 (0x8c16f0 / 0x8c0cc0, 몬스터 템플릿+0x44 별 격자; 데이터 출처 UNKNOWN, 후보 .trn BMK1).
[원인 LIKELY] localhost 순간이동 = 서버가 '보낸 순간 플레이어 위치까지 직선'으로 계산 + 1.8 s 재전송 → 클라는 그 사이 움직이는 플레이어를 추적 → 다음 시작점이 2 월드 넘게 어긋남. 수정: --chase-model homing (기본, 클라와 같은 추적 모델, 1.0 s = T1 p50). 클라 규칙 시뮬레이터: 순간이동 0 vs 이전 2.
[T1 참고] 무피격 선공 85건 거리 월드 0.45~12.3 (중앙 8~9), 레벨차 −9~+1 모두 반응, dz 8.9 무반응 1건 (T2 는 dz 8.3 에서도 반응 → 프리서버끼리 규칙 다름), 해제 17.6~26.5, T1 도 Approach 시작점 70 s 고정 결함 사례. 어그로 거리·시야·레벨 규칙은 클라 데이터에 없음 → 임의 규칙 넣지 않음.
[CONFIRMED T1 원본 바이트] SrBuff 소모품 응답 = 버프 원소 ON + 0x40 시전 기록 [0x40][player][seq][skill][lvl][ff] + PdSkillCast + 슬롯 −1 → 음식·음료에 적용, 같은 그룹(b1) 재사용 OFF→ON, b12 만료 OFF.
K 실기 (Claude 조작, 세이브 사본 scratchpad): 앉기 = '/' (oem2), PuChaPosNotify body[15] 2 앉음 / 0 섬 (CONFIRMED); 음식 → 버프 아이콘 (남은 초)·회복 이펙트 표시, 먹으면 자동 앉기 (CONFIRMED); 자연 회복 앉아도 정상 (앉기 가속 규칙 UNKNOWN); 포션 이펙트 없음 재현 — PdSkillCast 좌표(T2 형식) DISPROVEN, T2 아이템형 시전 추가도 변화 없음 → UNKNOWN; 추격 중 화면=서버 위치, 서버 충돌에 막혀 우회 없음; 선공이 플레이어 이동 때만 판정되던 문제 → 1 s 주기 검사 추가 후 정지 중 반응 확인; 여행 거점 저장 문구·워프·툴팁 '사용 가능 횟수 4' (CONFIRMED).
추가 핸들러: PuChaEsNotify 에코 (T1 72/72), PuChangeTitle, PuRoomRecordScore, PuDevLog (클라 오류 문구 로그), PqWayPoint/PuCharUseSkill_Warp (SrWarp [1,1] 저장 거점, [3,2,맵] 고정 맵 #start), 무응답 확인 11종. 실험 옵션 (기본 꺼짐): --skillcast-pos caster, --heal-t2-cast, --chase-model segment.
다음: 포션 이펙트 K 정적 추적, 직업 자기 버프 스킬 생성, 몬스터 격자 데이터, ForceMove/전문기술/캐릭터 생성.

## [2026-10-05] GameConsole GUI + 데이터 CSV + 명령 구조 정리 — `analysis/world/game-console.md`
selftest: 시작 ALL OK (1~30) → 끝 ALL OK (1~31, part31 신규: 채팅 명령 == 관리 채널 결과 동일).
구조: `!` 명령 로직을 tools/local_server/admin_service.py GameAdmin 으로 옮기고 ep_server 의 명령 함수는 파서만 남김 (문구·동작 그대로). GUI = admin_server.py (127.0.0.1:3399 JSON, 실제 서버 실행 main() 에서만 열림) → 같은 GameAdmin. 신규 테스트 기능 (기존 함수 재사용): 몬스터 생성(MonsterState+존 몬스터 레코드), 가까운 몬스터 어그로(_ai_alert), 끼임 재배치(warp), 던전 입장(_dungeon_enter), 플래닛 입장(on_PuPlanetEnter), 상태 조회.
CSV: tools/export_data_csv.py → devdata/csv 15종 (처음엔 data/csv 로 만들어 원본 Data 폴더에 들어갔던 것을 옮김) + network 3종 (요청 336 = proto-catalog Pq/Pu 계산값). 직업 숫자 ID 는 17/18/31 만 관측 (StringBag 순서와 불일치 → 나머지 UNKNOWN), 직업 변경 GUI 는 미구현 표시.
K 실기 (GUI 클릭): 맵 검색→이동 260 성공, 아이템 생성 성공, 토토 방랑자 생성→선공 성공.

## 2026-10-05 T3 캡처 분석 + 포션 회복 기록
- T3 = 커뮤니티 서버 (클라 exe·Data = K 원본 동일, 로그인 패치만). 중계 캡처 `tools/t3_relay.py` → `analysis/net/T3-20261005-190924` (69 분, 50,145 패킷, 해독 실패 2).
- 비교 문서: `analysis/world/t3-comparison.md` (항목별 T3/T1/우리/판정, 반영 순서, 따르지 않을 T3 동작).
- 반영: 포션 회복 결과 기록 (PdStatArchive 0x60, kind 0x41|상태비트, 양 = SrHeal) → `messages.pd_stat_archive_heal_record`, `on_PuCharUseSkill_Heal` (옵션 `--heal-record on|off`). K 실기 대조: on 일 때만 '+N' 숫자·반짝임. selftest part32, 전체 1~32 ALL OK.
- `tools/aggro_cases.py` 해제 상태 3 (T3) 도 집계.

## [2026-10-06] 지역 디버프 (T3 비교 반영 2번) — `analysis/world/features/region-debuff.md`
selftest: 시작 ALL OK (1~32) → 끝 ALL OK (1~33, part33 신규).
[CONFIRMED 데이터] 맵 MoRegion (원, 클라 판정) → PuChaEsNotify → RegionTable b4 → EventSpaceTable b3 진입 / b4 이탈 스크립트 → PiBuffAttach/PiBuffDetach → BuffTable (b13 간격, b21 [1,17,1,f32], b12 없음 = 지역에 있는 동안). 515 '해저 화산 부근' 6020901 → 7020905 → 1022003 '좀 뜨거운 물' −30 / 2 s.
[CONFIRMED T3 1/1] 진입 같은 ms 에 버프 원소 ON (serial 316, 바이트 재구성 동일), 피해 틱 없음, 이탈 1.7 s 뒤 OFF.
[CONFIRMED T1] 독 1040005 틱: 첫 틱 26~100 ms, 이후 2 s, kind 0x02. 공격자 사라진 뒤 틱 = 41 B 무공격자 형식 [0][39][9][vint −n][0][1][2][u16 n] (T1-20260930 318118 바이트 동일, 원본 리더 41/41).
구현: world_state.region_scripts, messages.pd_stat_archive_dot_tick, ep_server._regions_update/_region_script/_region_buff_on/_region_ticks/_buff_off, 맵 이동(PuChaMoveZoneAck) = 모든 지역 이탈, 사망 중 틱 정지, 조건(Check/Filter) 스크립트 미실행, 옵션 --region-dot-record on|off (A/B).
[UNKNOWN] 원본 지역 피해 실재 (캡처 없음, 데이터 텍스트가 근거), 첫 틱 시점, OFF 지연, 맵 이동·사망 시 해제, b21 49/57 형식, 클라 판정 규칙.
K 실기: 서버 실행 (scratchpad 세이브 사본), 사용자 조작 대기.

## [2026-10-06] 채팅 명령 삭제 + GameConsole 위치·지역 실시간 (사용자 요청) — `analysis/world/game-console.md`
게임 채팅 `!` 명령 전부 삭제 (남은 것 `!콘솔` = GUI 열기), '[서버]' PdChaSay 알림 삭제 (응답 = 서버 로그 ADMIN> + GUI). 관리 op `live` (0.5 s 폴링, 로그 없음): 좌표·보고 지역·맵 MoRegion 목록 (world_state.map_regions / region_info). GUI 메뉴 '위치 · 지역' + 왼쪽 상시 좌표. selftest part18·31 갱신, ALL OK 1~33.

## [2026-10-06] 몬스터 원거리 스킬 파싱 버그 2건 수정 — `analysis/world/features/monster-attack.md` 5장
SrDamage 64 bit [f32][f32 mult] → high 를 배수로 (이전 low ×12/×24, T1 DISPROVEN), 투사체 플래그 0x4 [f32 속도][시전 ms] → hit ms = 시전 ms (이전 속도 f32 를 ms 로 읽어 클라 반영·HP 재동기 무한 지연). selftest ALL OK 1~33 + part19 검사. 남은 UNKNOWN: K 클라 사망/HP-only 반영, 실제 피해 공식, 고레벨 pdef.

## [2026-10-06] 던전 수정 3건 (K 실기 피드백) — `analysis/world/features/dungeon.md` 끝
i5 입장 클라 종료 = 미션 패킷 형식 [n][(진행,목표)×n] (원본 리더 CONFIRMED). 던전 서버 충돌 미로드 (카탈로그 키 조회) 수정. 리액터 상태 모델 '$' 메시 = 서버 동적 벽 (tools/collision/world.py model_walls / CollisionWorld.set_dynamic, collision_move.set_entity, reactor_engine.reactor_walls) + 닫힌 리액터 벽 너머 선공 금지. 장비 능력치 = ItemTable b49/b50 (클라 계산), 실서버 장비 레코드도 대부분 프리셋 없음 → 사용자 확인 대기. selftest ALL OK 1~34.

## [2026-10-06] 생성 장비 능력치 없음 수정
원인: Inventory.add 가 장비에도 kind 3 엔트리 [03][slot][01][item] (장비 객체 없음) 을 보냄 — 서버 레코드 (05 item 0400 dur) 는 내부에만 저장. 클라 툴팁이 이름만 표시 (K 사용자 보고, 시작 장비는 정상). 수정: 장비는 [03][slot] + 레코드 (T3 PrShopBuy 053130020c04001e00 바이트 동일, 원본 리더 40/40). 이미 받은 장비는 재접속 시 PrChaSelect 레코드로 정상화. 자동달리기: 전용 요청 클래스 없음 (클라 이동 → PuChaPosNotify), K 실기 미확인. selftest ALL OK 1~34.

## [2026-10-07] K 실기 피드백 1차 — `analysis/world/localhost-status.md` 끝 "2026-10-07" 표
- 캐릭터 생성·삭제·여러 캐릭터: `tools/local_server/account_store.py` (id S-box 인코딩 T1 0x939300 CONFIRMED 7/7, PrChaCreate T1 2/2 바이트 동일, 저장 `saves/account-local.json` + `character-<id>.json`). 문서 `analysis/world/features/character-create.md`, selftest part35.
- 부활 버튼 번호 K 1~9 (Rebirth.bml, K enum 표 0xe6292c): 3·4·6·7 구현, 처리 불가 시 마을 대체.
- 리액터 자동 타이머 + 리액터 영역 피해(간헐천 등 30개 상태): `analysis/world/features/reactor-areas.md`, part36.
- 마이플래닛 위치 처리 오류 수정. ESC 원인 단계 정적 분석 + `tools/k_esc_probe.py` (`features/esc-system-menu.md`) — 이후 사용자 확인 결과 ESC 정상.
- 어그로 거리 재검증: 서버 상수는 패킷 단위(×4). `analysis/world/aggro/distance-report.md`, `tools/aggro_distance_report.py`, 옵션 `--aggro-range` / `--leash-range` (world), `AGGRO DETECT` 로그.

## [2026-10-07] K 실기 피드백 2차 — `localhost-status.md` 끝 "2026-10-07 (2)" 표
- 원본 전투 공식: T1 0xa030f0을 Unicorn으로 실행(`tools/combat_emu.py`). 감소 = 0.25×방어도/(27×공격자L+150) + 흡수 + 0.05×(방어L−공격L), [−0.1, 0.7/1.0]. 몬스터→플레이어에 적용(`--damage-model original` 기본). 문서 `features/damage-formula.md`, part37.
- 제자리 부활: K '가까운 곳 부활' 남은 횟수(stat bit 97, player +0xe74) 전송. [3] = 맵의 여행 거점 지역.
- 아론/타니 = roseAron 45 / blastBomby 51, 30레벨 시작. 새 캐릭터 시작 257 (65.11, 285.91).
- 어그로 기본 5 world(사용자 선택) + 검사당 1마리 + 감지 추격 최대 2(`--aggro-max`).
- 몬스터 순간이동: 추격 서버 충돌 기본 off(`--chase-collision`), 확인 프로브 `tools/k_teleport_probe.py` (K 0x6ffeb7). 문서 `features/monster-teleport.md`.
- selftest 1~37 ALL OK.

## [2026-10-07] 몬스터 피격 판정을 원본 함수 실행으로 — `analysis/world/features/damage-formula.md` 끝
이전 실기 서버는 패치 전 프로세스(07:31 시작)라 옛 모델 피해(65~86)와 고정 회피 16.7%가 나왔습니다. 이제 회피·막기·치명·피해를 매 타격 원본 0xa030f0 실행 결과로 냅니다. selftest 1~37 ALL OK.

## [2026-10-07] 피드백 3차 — `analysis/world/localhost-status.md` 끝 "2026-10-07 (3)"
전직(퀘스트 b39 → PrChangeJobClass), 망치 던지기 쿨다운+PdSkillCast, 인벤토리 정렬(PrInvenSort 형식 원본 리더로 확정), 가방 48칸(`--bag-size`), 버프/탈것 우클릭 해제(PuCharDetachBuff), 별의 축복 샘물 시점(`--planet-buff`). selftest 1~38 ALL OK.

## [2026-10-10] K 원본 클라 전 파일 재점검 — `analysis/reports/k-client-full-inventory.md`
- 질문 "K 원본 전 파일이 분석됐나?" → 복호·추출은 100% (334 chi / 57,621, 실패 0) 였으나 내용 분석은 일부. 원본 464 파일 (루트 16, HShield 113, Data 335) + 추출본 63,817 전부 재판독.
- 도구 `tools/k_client_inventory.py`, `tools/k_gamedb_schema.py` → `analysis/k-inventory/` (source-files.json 개별 SHA256·형식, extracted-official.json, gamedb-schema.md).
- 새로 확인: wt.game_seed_info = eastwt P2P 배포 매니페스트 (로컬 구성과 일치, CT·DP 는 배포물 아님) / Poll.exe = PIN 지정 설문 프로그램 / Gsxs.dat 해독 = 출석 달력 (AttendanceCalendarTable 과 동일, PrGsxsData 캐시, LIKELY) / HShield bzip2 패치 35/38 설치본과 동일 / NameCharSet.uset = 영숫자 62 + 한글 2,350 / CcMerger.bml = 개발사 DB 접속 문자열 잔재.
- GameDb bml 25개 표 첫 기록 (StringBag_GameMsg 663, TextFilter, Dun*, Rd*, Pet, LatentAbility, FunEvent, MonsterInvasion, OxQuiz …).
- Stuff/Etc/battleSystem.lua 발견: 전투 공식 초안이나 실서비스 값과 불일치 (HP·흡수 공식) + 클라에 Lua 엔진 없음 → 사용 금지, 가설용.
- .ava 헤더·QuickLZ 파츠 표 해독, .nav = 동작 상태 표 (LIKELY). 렌더링 세부 형식은 UNKNOWN (서버 무관).

## [2026-10-10] T3 패치노트 검토 — `analysis/world/t3-patch-notes.md`
- 전투 3건 공통 원인 = BuffTable `b21[0]=8` 주기 스킬 버프 (940행/150그룹: 단도 돌리기·영혼의 비도·절대 보호·화상·출혈 …) — 우리 서버 미구현 (buff_tick 은 HP/MP 타입 17 만).
- 데이터 규칙 확인: b18 nextBuffId 는 모든 레벨이 다음 그룹 1레벨 행을 가리킴 → 같은 b8 레벨 행을 골라야 함 (절대 보호 1060280 → 1060308 그룹, 28레벨). b18/b19 미구현.
- 퀘스트 아이템 3건 (돌고약 2200340 / 딱딱한 비누 2200250 / 거품 꼬냑 2200260) = SkillCondition + SrSimpleHandler [PiQuestAchieve, PiChangeToMonster/Reactor/None] — 미구현.
- 미끼용 생선 231022600 b32 PiReactorCall 5020030 — 아이템 사용 경로에서 미연결.
- 반영 우선순위 6항목, T3 캡처 후보 T3-P1~P4 (next-captures.md).

## [2026-10-11] 루트 정리 + T3 패치노트 엑셀 (전체판) 검토 — `analysis/world/t3-patch-notes.md` 2026-10-11 절
- 사용자 확인으로 삭제: `EverPlanet-전체-아이템코드-20261008.txt` (T3 패치노트 일부, 같은 내용이 xlsx 아이템 시트에 있음), `GameClient.CT` (커뮤니티 접속 참고 파일, 원문은 `analysis/reports/ct-analysis.md` 부록), `tools/local_server/saves/backup/`.
- 유지: `GameClient_DP.exe` (커뮤니티 언패킹 참고 파일이지만 K 주소 정적 분석·충돌 프로브 15개 이상이 사용). 기록: `docs/cleanup-classification.md` 끝.
- `T3_패치노트.xlsx` 23 시트 → 서술형 10개 TSV `analysis/t3-patchnotes/` (`tools/xlsx_to_tsv.py`). T3 = C# 서버, Claude+Codex 개발, 수정 420건. T3 가 적은 클라 주소는 K 1842 DP 주소와 일치 (5/5 함수 시작 확인) → 재검증 가능한 단서.
- 반영 우선순위 갱신: (1) 정적 재검증 묶음 (0x7005F0 체력바 상태 5 · 0x582360 float32 절삭 · 0x70A240/0x70A260 · 0x72AE30 음식 후속 버프 · 감지 범위 식) (2) 도적 버블 FP (3) 버프 규칙 일괄 (b18/b19 · broken* · rid/gid · DeathPersist) (4) 10-10 목록.

## [2026-10-11] T3 주장 K 정적 검증 (실행 없음) — `analysis/reports/t3-static-verification.md`
- 어그로 `7 + 0.6×clamp(레벨차, −8, 8)` (0x70A2B0) = **은신 몬스터를 클라가 보여 줄 거리** (등장 r, 사라짐 1.2r, 수평 2D) → 어그로 근거로는 DISPROVEN. MonsterTable `detectabilityScale`(b20)·`isDetectWithNoLevelDelta`(b18, 664종)·`isNoAltitudeCheck`(b17, 159종) 는 클라가 읽기만 함 → 원 서버 데이터 (LIKELY), 공식 UNKNOWN → **AI 변경 안 함**. 이름 색 규칙·combatRadius clamp [0.5, 4]·movingTerrain 격자 선택 CONFIRMED.
- 0x582360 능력치 % 보정 = float32 저장 후 0 방향 절삭 CONFIRMED (원소류는 직접 절삭). 서버 HP 는 클라 보고값 우선이라 직접 원인 아님.
- 0x7005F0 체력바 = 상태 5 표시 / 8 유지 / 그 외 숨김 CONFIRMED. 우리 4→(1 s)→5 순서 이미 일치, 변경 불필요.
- 0x72AE30 = 버프 이펙트 재부착 루프 (음식과 무관, T3 주소 DISPROVEN). 음식 15초 규칙 = BuffTable b18 nextBuffId + b19 nextBuffAttachAfter (1112072 → 1114072, 15,000 ms) CONFIRMED (데이터).
- 도적 버블: StatArchive 비트 3 (u16) → 유닛 +0x38 → HUD 버블 = FP/100 CONFIRMED (0x5741F0, 0x91845D). 획득 = SrDamage 필드 14 (u64 lo 주무기 / hi 보조) LIKELY, 소모 = Skill 비용 종류 16 양 100 LIKELY, 상한 800 = UI 버블 8칸 LIKELY.
- 새 도구: `tools/k_field_scan.py`, `tools/k_template_use.py`. `k_login.py` = 미사용 보관 (사용자 결정, cleanup-classification.md).

## [2026-10-11] T3 검증 후 구현 — 보고서 8장 (`analysis/reports/t3-static-verification.md`)
- 도적 버블 (`--fp on` 기본): 획득 = SrDamage 필드 14 (주무기 + 슬롯 17 무기면 보조값), Dd 적중 1회당 / 장판 첫 틱 1회, 상한 800; 소모 = 비용 종류 16 (코브라의 일격 100); StatArchive 비트 3 u16 전송, 존 ACK 뒤 재전송. **캡처 없음 → 원본 리더 통과만 확인, K 실기 확인 필요 (호환성 영향 있는 새 비트).**
- 후속 버프 (`--next-buff on` 기본): b19 > 0 → 그 시간 뒤 선행 버프가 살아 있으면 부착 (음식 1112072 → 15 s → 1114072), b19 = 0 → 자연 만료 때 부착, 중간 해제 시 안 붙음, 같은 레벨 행. 기존 버프 ON 패킷 재사용 (형식 변화 없음).
- `progression.apply_stat_mod_int` (0x582360 재현, 호출부 없음 — 서버 값 변화 없음). 체력바·어그로는 코드 변경 없음.
- 변경 파일: world_state.py, messages.py, ep_server.py, progression.py, ep_selftest.py (part40). 새 도구 tools/k_field_scan.py, tools/k_template_use.py.
- 테스트: `python tools/local_server/ep_selftest.py` (저장소 루트, Python313) **1~40 ALL OK** (변경 전 1~39 ALL OK).
- 미해결: 버블 획득 단위 (1회당/대상당)·재접속 유지·서버 상한값 / 음식 중 일어남 시 선행 버프 종료 여부 (b16 의미) / 복원 버프의 후속 예약 없음 / 원 서버 어그로 공식 (부호·detectabilityScale·고도).
