# GitHub 백업

`https://github.com/pixti/Everplanet-Reverse-Engineering` — **공개 저장소**다. 한 번 올린 것은 지워도 남을 수 있다.

```powershell
& "C:\Program Files\Git\bin\bash.exe" tools/backup.sh           # 검사만 (아무것도 올리지 않음)
& "C:\Program Files\Git\bin\bash.exe" tools/backup.sh --push    # 검사 후 올리기
```

| 로컬 | GitHub 브랜치 |
|---|---|
| `F:\dev\EverPlanet` 의 `main` | `main` |
| `F:\dev\EverPlanet_Server` 의 `master` | `server` |
| 〃 의 다른 브랜치 `a/b` | `server-a-b` |

- 커밋된 것만 올라간다. 워크트리의 커밋 안 된 변경은 백업되지 않는다.
- 서버 커밋 메시지의 `Co-Authored-By: Claude` 줄은 임시 사본에서 걸러 낸 뒤 올린다. 로컬 저장소는 바뀌지 않는다. 그래서 **GitHub 의 서버 커밋 해시는 로컬과 다르다** (문서에 적힌 해시는 로컬 기준). 같은 입력이면 같은 해시가 나오므로 다음 백업도 이어서 올라간다.
- 스크립트는 강제 push 를 하지 않는다. 거절되면 원인을 먼저 확인한다.

## 올라가지 않는 것
원본 클라이언트, `extracted/`, `analysis/` 의 데이터(카탈로그 · DTTB · 격자), 패킷 캡처와 fixture, 맵 도감, 세이브, 로그, 커뮤니티 대화, 패치노트 엑셀, `chi_keytab.bin`, `local/`.
**이것들은 GitHub 백업으로 보호되지 않는다.** 특히 `analysis/net/` 캡처는 다시 구할 수 없으므로 다른 물리 디스크에 따로 복사해 둬야 한다.
