# ESC → 시스템 창 (접속 종료 / 게임 종료) — 미해결 (2026-10-07)

K 사용자 보고: ESC를 누르면 항상 아무 반응이 없습니다(창 닫기도 안 됨). ESC를 눌러도 서버로 오는 요청은 없습니다 → 클라 내부 문제입니다.

K 정적 (GameClient_DP.exe): keyActionMap `escape → cancel` (동작 50). 처리 함수 0x798227이 아래를 순서대로 실행하고, 처음 '처리함'에서 멈춥니다.
1. 0x74b350([0xe89a20]) 전역 상태 (+0xcc 1/3)
2. 0x7c5bf0(stage+0x4b0) 열린 창 목록의 맨 위 닫기
3. 0x6dd4b0(player, 1) 플레이어 쪽 취소
4. player+0x2fc 대상 해제
5. 0x79d010 'system' 인터페이스 토글 (IfSystem)

창 닫기도 안 된다면 1번, 또는 보이지 않는 창이 목록 맨 위에 있는 경우(2번)가 유력합니다 (SUSPECTED).
확인 도구: `python tools/k_esc_probe.py --attach GameClient.exe` (Python313, frida, 읽기 전용). 실행 후 게임에서 ESC를 몇 번 누르면 단계별 결과와 창 목록(RTTI 클래스·상태)이 `analysis/world/esc-probe-*.jsonl`에 남습니다.
