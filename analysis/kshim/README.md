# KShim 실험 환경 (2026-09-30)

실험 디렉터리: `F:\dev\EverPlanet_KShim\` (원본 F:\dev\EverPlanet 무수정)
- 복사: GameClient.exe (SHA256 82BBCF10… = 원본 동일), GameClient.pin, GameClient.bmp, Gsxs.dat,
  bdvid32/d3dx9_31/dbghelp/fmodex/fmod_event.dll, nmcogame.dll (847517A2… = 원본 한국 DLL, shim 전 검증용),
  HShield\ (113 파일 31,646,348 B), Data\ (335 파일 2,026,238,699 B) — 원본과 개수·바이트 일치.
- 실험 트리의 exe: GameClient.exe, HShield\HSUpdate.exe, HShield\ahnrpt.exe, HShield\hslogmgr.exe, HShield\Update\autoup.exe

방화벽 (tools/kshim/):
- fw_apply.ps1  (관리자) 새 규칙 5 개 `EverPlanet-KShim-Block-{GameClient,HSUpdate,ahnrpt,hslogmgr,autoup}`, Group `EverPlanet-KShim`,
  Outbound Block, Program = 실험 트리 경로만, RemoteAddress = 127.0.0.0/8 제외 IPv4 전체 + ::1 제외 IPv6 전체. 기존 규칙 무변경.
- fw_remove.ps1 (관리자) 위 5 개 이름만 삭제.  fw_status.ps1 규칙/필터 확인.
- netwatch.ps1  관찰 전용: 실험 트리·자식·Nexon/HShield 이름 프로세스의 TCP/UDP + 전체 프로세스 시작/종료 기록 → analysis/kshim/netwatch-*.log

알려진 범위 밖 통신 주체 (규칙 미적용):
- NexonPlug.exe (C:\Nexon\NexonPlug, 이미 상주, 실험 전부터 43.201.213.30 / 3.34.73.107 / 43.202.78.169 :443 연결) — baseline.
- NexonLauncher64.exe (서비스 "Nexon Launcher").
- DNS 조회는 GameClient 가 아니라 Dnscache(svchost) 가 수행 → 이름 조회 자체는 방화벽 규칙으로 막히지 않음 (IP 연결은 차단).
