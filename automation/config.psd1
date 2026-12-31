@{
    # ── 경로 ───────────────────────────────────────────────────────────
    ProjectRoot    = 'F:\dev\EverPlanet'            # analysis/, devdata/csv/, docs/ (git 아님)
    ServerRoot     = 'F:\dev\EverPlanet_Server'     # 구현 대상 git 저장소
    MainBranch     = 'master'
    AutomationRoot = ''                             # 비우면 이 스크립트 폴더 (board/, state/, archive/ ...)

    # PASS 시 Claude 보고서를 사람이 보는 작업 기록에 삽입 ('' = 끔)
    HistoryFile         = 'F:\dev\EverPlanet\docs\java-server\WORK.md'
    HistoryInsertBefore = '^## 5\. '                # 이 줄 앞(§4 끝)에 삽입, 못 찾으면 파일 끝

    # ── 루프 규칙 ──────────────────────────────────────────────────────
    MaxAttempts               = 3     # 같은 태스크 FAIL 횟수 → BLOCKED
    MaxConsecutiveBlocked     = 3     # 연속 BLOCKED → HALT (계통적 고장 의심)
    MaxConsecutiveInfraErrors = 6     # 연속 인프라 오류(알 수 없는 실패/예외) → HALT
    PlanBatchSize             = 10
    PauseAfterPlanning        = $false  # $true 면 백로그 자동 생성 후 사람 검토를 위해 일시정지
    UseBriefs                 = $true   # QA 쪽 할당량으로 구현 전 사전 조사 브리프 작성
    BriefLookahead            = 2       # Claude 쿨다운 중 미리 브리프를 만들 대기 태스크 수
    RetentionDays             = 45      # archive 의 대용량 출력(*.out.txt) 보관 일수

    Timeouts = @{ ImplementMin = 100; QaMin = 50; PlanMin = 40; BriefMin = 25; GateMin = 40; VersionMin = 2 }

    # ── 결정적 게이트 (LLM 이 아니라 이 스크립트가 직접 판정) ─────────
    GateCommand           = '.\gradlew.bat test --console=plain --no-daemon'
    ProtectedPaths        = @('src/test/resources/golden/')
    ForbiddenTestPatterns = @('@Disabled', '@Ignore\b', 'assumeTrue\(\s*false', 'Assumptions\.abort', 'assumeFalse\(\s*true')
    GitAuthorName         = 'EverPlanet Watchdog'
    GitAuthorEmail        = 'watchdog@localhost'

    # 선택: 휴대폰 알림 (예: https://ntfy.sh/<추측하기 어려운 토픽명>) — HALT / BLOCKED / CLI 버전 변경 시
    NotifyUrl    = ''
    NotifyOnPass = $false

    # ── 에이전트 ───────────────────────────────────────────────────────
    # 치환자: {PROMPT}=짧은 지시문(프롬프트 파일을 읽으라는 한 줄)  {PROMPTFILE} {ROLE} {SERVER} {PROJECT} {ROOT}
    Implementer = @{
        Name = 'claude'
        Exe  = 'C:\Users\User\AppData\Roaming\npm\claude.cmd'
        Args = @('-p', '{PROMPT}', '--output-format', 'stream-json', '--verbose',
                 '--dangerously-skip-permissions', '--add-dir', '{PROJECT}', '--no-session-persistence',
                 '--disallowedTools', 'Bash(git push *),Bash(git checkout *),Bash(git switch *),Bash(git reset *),Bash(git rebase *),Bash(git branch *),Bash(git tag *),Bash(git stash *)')
        Env  = @{ DISABLE_AUTOUPDATER = '1' }   # 장기 무인 운전 중 CLI 가 저절로 바뀌지 않게
        VersionArgs = @('--version')
    }

    # QA·계획·브리프 담당: 위에서부터 할당량이 남은 첫 번째를 사용 (서로 독립된 쿼터 그룹)
    QaChain = @(
        @{
            Name = 'agy'
            Exe  = 'C:\Users\User\AppData\Local\agy\bin\agy.exe'
            Args = @('-p', '{PROMPT}', '--output-format', 'json', '--dangerously-skip-permissions', '--add-dir', '{SERVER}')
            VersionArgs = @('--version')
        }
        @{
            Name = 'gemini-cli'
            Exe  = 'C:\Users\User\AppData\Roaming\npm\gemini.cmd'
            Args = @('-p', '{PROMPT}', '-o', 'json', '--approval-mode', 'yolo', '--skip-trust', '--include-directories', '{SERVER}')
            Env  = @{ GEMINI_API_KEY = '' }   # 로그인(OAuth, Google One AI Pro) 쿼터 사용
            VersionArgs = @('--version')
        }
        @{
            # AI Studio API 키 쿼터. gemini CLI 는 인증 방식을 ~/.gemini/settings.json 에 저장하므로
            # 별도 홈 폴더(USERPROFILE)에 "gemini-api-key" 인증 설정을 만들어 두고 켜야 한다 (직접 확인 후 Enabled=$true)
            Name = 'gemini-aistudio'
            Enabled = $false
            Exe  = 'C:\Users\User\AppData\Roaming\npm\gemini.cmd'
            Args = @('-p', '{PROMPT}', '-o', 'json', '--approval-mode', 'yolo', '--skip-trust', '--include-directories', '{SERVER}')
            Env  = @{ GEMINI_API_KEY = '%EVERPLANET_AISTUDIO_KEY%'; USERPROFILE = '{ROOT}\profiles\aistudio' }
            VersionArgs = @('--version')
        }
    )
}
