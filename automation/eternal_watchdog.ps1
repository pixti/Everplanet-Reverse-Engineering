#requires -Version 5.1
<#
.SYNOPSIS
  EverPlanet 무인 파이프라인 오케스트레이터: 구현(Claude) <-> QA(Antigravity / Gemini) 원샷 턴 교대.

.DESCRIPTION
  * 제어 상태의 유일한 원본은 state\state.json (fsync + 원자적 교체 + .bak). board\*.md 는 에이전트 사이의 메시지일 뿐이며,
    스크립트는 정해진 머리줄(RESULT:/TURN: , STATUS: ... turn=)만 엄격하게 파싱한다.
  * 단계(phase)가 바뀔 때마다 저장 -> 정전·재부팅·강제 종료 후 같은 단계부터 재개. 각 단계는 재실행해도 안전(idempotent).
  * git 은 이 스크립트만 조작한다: 태스크마다 wip/<id> 브랜치, 구현 턴이 끝날 때마다 WIP 커밋,
    QA PASS 시 master 로 squash 병합 + task/<id> 태그. master 에는 QA 를 통과한 코드만 들어간다.
    3회 FAIL 이면 master 는 그대로 두고 브랜치를 blocked/<id> 로 보관한다 (reset --hard 로 작업을 버리지 않음).
  * 할당량 소진·네트워크 단절·타임아웃은 FAIL 로 세지 않는다 (공급자별 쿨다운 후 같은 단계를 재시도).
  * 제어 파일: control\PAUSE (현재 턴이 끝나면 정지) / STOP (즉시 중단 후 정지) / RESUME (재개, HALT 해제) / SKIP (현재 태스크 건너뜀)
    -> ep-ctl.ps1 로 조작한다.
#>
[CmdletBinding()]
param(
    [string]$ConfigPath = (Join-Path $PSScriptRoot 'config.psd1'),
    [int]$MaxSteps = 0,          # 테스트용: N 단계 후 종료 (0 = 무한)
    [switch]$ExitOnHalt          # 테스트용: HALT 상태가 되면 종료
)

Set-StrictMode -Version 2.0
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch { }

# ═══════════════════════════════ 설정 · 경로 ═══════════════════════════════
$Cfg = Import-PowerShellDataFile -Path $ConfigPath
function Cfg([string]$Key, $Default = $null) {
    if ($Cfg.ContainsKey($Key) -and $null -ne $Cfg[$Key] -and '' -ne $Cfg[$Key]) { return $Cfg[$Key] }
    return $Default
}
function Timeout([string]$Key, [int]$Default) {
    $t = Cfg 'Timeouts' @{}
    if ($t.ContainsKey($Key)) { return [int]$t[$Key] }
    return $Default
}

$Root = Cfg 'AutomationRoot' $PSScriptRoot
$Dirs = @{
    Board   = Join-Path $Root 'board'
    State   = Join-Path $Root 'state'
    Run     = Join-Path $Root 'run'
    Archive = Join-Path $Root 'archive'
    Logs    = Join-Path $Root 'logs'
    Control = Join-Path $Root 'control'
    Briefs  = Join-Path (Join-Path $Root 'board') 'briefs'
}
foreach ($d in $Dirs.Values) { if (-not (Test-Path -LiteralPath $d)) { New-Item -ItemType Directory -Force -Path $d | Out-Null } }
$Prompts     = Join-Path $PSScriptRoot 'prompts'
$StateFile   = Join-Path $Dirs.State 'state.json'
$EventsFile  = Join-Path $Dirs.State 'events.jsonl'
$MaxAttempts = [int](Cfg 'MaxAttempts' 3)
$Main        = Cfg 'MainBranch' 'master'
$Server      = $Cfg.ServerRoot
$Project     = $Cfg.ProjectRoot
$BoardFile = @{
    Queue    = Join-Path $Dirs.Board 'QUEUE.md'
    Work     = Join-Path $Dirs.Board 'WORK.md'
    Review   = Join-Path $Dirs.Board 'REVIEW.md'
    Blocked  = Join-Path $Dirs.Board 'BLOCKED.md'
    Done     = Join-Path $Dirs.Board 'DONE.md'
    Live     = Join-Path $Dirs.Board 'LIVE_TEST.md'
    Proposal = Join-Path $Dirs.Board 'PLAN_PROPOSAL.md'
}

# 자식 프로세스(git, claude, agy, gradle)까지 상속: 소유자 SID 가 다른 저장소의 'dubious ownership' 거부 회피
$env:GIT_CONFIG_COUNT   = '1'
$env:GIT_CONFIG_KEY_0   = 'safe.directory'
$env:GIT_CONFIG_VALUE_0 = ($Server -replace '\\', '/')
$env:GIT_TERMINAL_PROMPT = '0'

# ═══════════════════════════════ 파일 I/O ═══════════════════════════════
$Utf8 = New-Object System.Text.UTF8Encoding($false)

function Read-Text([string]$Path) {
    if (-not (Test-Path -LiteralPath $Path)) { return '' }
    $fs = New-Object System.IO.FileStream($Path, [System.IO.FileMode]::Open, [System.IO.FileAccess]::Read,
        ([System.IO.FileShare]::ReadWrite -bor [System.IO.FileShare]::Delete))
    try { $sr = New-Object System.IO.StreamReader($fs, [System.Text.Encoding]::UTF8, $true); return $sr.ReadToEnd() }
    finally { $fs.Dispose() }
}
function Test-Bom([string]$Path) {
    if (-not (Test-Path -LiteralPath $Path)) { return $false }
    $fs = [System.IO.File]::OpenRead($Path)
    try { $b = New-Object byte[] 3; $n = $fs.Read($b, 0, 3); return ($n -eq 3 -and $b[0] -eq 0xEF -and $b[1] -eq 0xBB -and $b[2] -eq 0xBF) }
    finally { $fs.Dispose() }
}
# 정전 대비: 임시 파일에 쓰고 디스크까지 flush 한 뒤 원자적으로 교체
function Write-Durable([string]$Path, [string]$Text, [switch]$NoBackup, [switch]$Bom) {
    $dir = Split-Path -Parent $Path
    if (-not (Test-Path -LiteralPath $dir)) { New-Item -ItemType Directory -Force -Path $dir | Out-Null }
    $tmp = "$Path.tmp"
    $enc = if ($Bom) { New-Object System.Text.UTF8Encoding($true) } else { $Utf8 }
    $bytes = $enc.GetPreamble() + $enc.GetBytes($Text)
    $fs = New-Object System.IO.FileStream($tmp, [System.IO.FileMode]::Create, [System.IO.FileAccess]::Write, [System.IO.FileShare]::None)
    try { $fs.Write($bytes, 0, $bytes.Length); $fs.Flush($true) } finally { $fs.Dispose() }
    if (Test-Path -LiteralPath $Path) {
        # PowerShell 은 .NET string 인자에 $null 을 '' 로 넘기므로 [NullString]::Value 사용
        if ($NoBackup) { [System.IO.File]::Replace($tmp, $Path, [NullString]::Value, $true) }
        else { [System.IO.File]::Replace($tmp, $Path, "$Path.bak", $true) }
    } else { [System.IO.File]::Move($tmp, $Path) }
}
function Write-Plain([string]$Path, [string]$Text) {
    $dir = Split-Path -Parent $Path
    if (-not (Test-Path -LiteralPath $dir)) { New-Item -ItemType Directory -Force -Path $dir | Out-Null }
    [System.IO.File]::WriteAllText($Path, $Text, $Utf8)
}
function Add-Text([string]$Path, [string]$Text) {
    $dir = Split-Path -Parent $Path
    if (-not (Test-Path -LiteralPath $dir)) { New-Item -ItemType Directory -Force -Path $dir | Out-Null }
    $bytes = $Utf8.GetBytes($Text)
    $fs = New-Object System.IO.FileStream($Path, [System.IO.FileMode]::Append, [System.IO.FileAccess]::Write, [System.IO.FileShare]::ReadWrite)
    try { $fs.Write($bytes, 0, $bytes.Length); $fs.Flush($true) } finally { $fs.Dispose() }
}
function Copy-Safe([string]$From, [string]$To) {
    if (Test-Path -LiteralPath $From) { Write-Plain $To (Read-Text $From) }
}
function Stamp { (Get-Date).ToString('yyyyMMdd-HHmmss') }
function NowS { (Get-Date).ToString('s') }

# ═══════════════════════════════ 로그 · 알림 ═══════════════════════════════
function Log([string]$Msg, [string]$Level = 'INFO') {
    $line = '{0} [{1}] {2}' -f (Get-Date -Format 'yyyy-MM-dd HH:mm:ss'), $Level, $Msg
    Write-Host $line
    try { Add-Text (Join-Path $Dirs.Logs ('watchdog-{0}.log' -f (Get-Date -Format 'yyyyMMdd'))) "$line`r`n" } catch { }
}
function Emit([string]$Type, $Data = @{}) {
    $e = [ordered]@{ ts = (NowS); type = $Type }
    foreach ($k in $Data.Keys) { $e[$k] = $Data[$k] }
    try { Add-Text $EventsFile ((ConvertTo-Json -InputObject $e -Compress -Depth 6) + "`n") } catch { }
}
function Notify([string]$Title, [string]$Body) {
    Log "알림: $Title - $Body"
    $url = Cfg 'NotifyUrl' ''
    if (-not $url) { return }
    try { Invoke-RestMethod -Uri $url -Method Post -Body $Utf8.GetBytes("[EverPlanet] $Title`n$Body") -TimeoutSec 15 | Out-Null }
    catch { Log "알림 전송 실패: $($_.Exception.Message)" 'WARN' }
}

# ═══════════════════════════════ 상태 (state.json) ═══════════════════════════════
function New-List { return , (New-Object System.Collections.ArrayList) }
function ConvertTo-Deep($o) {
    if ($null -eq $o) { return $null }
    if ($o -is [System.Management.Automation.PSCustomObject]) {
        $h = [ordered]@{}
        foreach ($p in $o.PSObject.Properties) { $h[$p.Name] = ConvertTo-Deep $p.Value }
        return $h
    }
    if (($o -is [System.Collections.IList]) -and -not ($o -is [string])) {
        $l = New-Object System.Collections.ArrayList
        foreach ($i in $o) { [void]$l.Add((ConvertTo-Deep $i)) }
        return , $l
    }
    return $o
}
function New-State {
    return [ordered]@{
        version = 1; phase = 'SELECT'; task = $null
        done = (New-List); live_pending = (New-List); blocked = (New-List); briefs_tried = (New-List)
        providers = [ordered]@{}
        counters = [ordered]@{ consecutive_blocked = 0; consecutive_infra = 0; plan_failures = 0; turn_seq = 0 }
        baseline_tests = $null; versions = [ordered]@{}
        halt_reason = $null; halted_from = $null; waiting = $null; updated = $null
    }
}
function Repair-State($h) {
    $d = New-State
    foreach ($k in @($d.Keys)) { if (-not $h.Contains($k)) { $h[$k] = $d[$k] } }
    foreach ($k in 'done', 'live_pending', 'blocked', 'briefs_tried') { if ($null -eq $h[$k]) { $h[$k] = New-List } }
    foreach ($k in @($d.counters.Keys)) { if (-not $h.counters.Contains($k)) { $h.counters[$k] = 0 } }
    if ($null -eq $h.providers) { $h.providers = [ordered]@{} }
    if ($null -eq $h.versions) { $h.versions = [ordered]@{} }
    return $h
}
function Load-State {
    foreach ($f in @($StateFile, "$StateFile.bak")) {
        if (-not (Test-Path -LiteralPath $f)) { continue }
        try {
            $h = ConvertTo-Deep (ConvertFrom-Json (Read-Text $f))
            if ($h -and $h.Contains('phase')) {
                if ($f -ne $StateFile) { Log 'state.json 손상 -> state.json.bak 으로 복구' 'WARN' }
                return (Repair-State $h)
            }
        } catch { Log "state 읽기 실패 ($f): $($_.Exception.Message)" 'WARN' }
    }
    $s = New-State
    if ((Test-Path -LiteralPath $StateFile) -or (Test-Path -LiteralPath "$StateFile.bak")) {
        # 둘 다 손상: git 태그/브랜치에서 완료·차단 목록을 재구성하고 사람 확인을 기다림
        foreach ($t in (Git-Lines @('tag', '-l', 'task/*'))) { [void]$s.done.Add($t.Substring(5)) }
        foreach ($b in (Git-Lines @('for-each-ref', '--format=%(refname:short)', 'refs/heads/blocked/'))) { [void]$s.blocked.Add(($b.Substring(8) -replace '-\d{14}$', '')) }
        $s.phase = 'HALTED'; $s.halted_from = 'SELECT'
        $s.halt_reason = 'state.json / .bak 모두 손상 - git 태그로 완료 목록을 재구성함. 확인 후 resume'
    }
    return $s
}
function Save-State { $State.updated = NowS; Write-Durable $StateFile (ConvertTo-Json -InputObject $State -Depth 12) }
function Set-Phase([string]$Ph) { $State.phase = $Ph; Save-State }

# ═══════════════════════════════ git ═══════════════════════════════
function Invoke-Git {
    param([string[]]$A, [switch]$AllowFail, [switch]$NoStderr)
    $prev = $ErrorActionPreference; $ErrorActionPreference = 'Continue'
    try {
        # 'git.exe' 로 명시: 아래 Git 함수와 이름이 같아(대소문자 무시) 'git' 으로 부르면 자기 자신을 재귀 호출함
        if ($NoStderr) { $out = & git.exe -C $Server @A 2>$null }
        else { $out = & git.exe -C $Server @A 2>&1 | ForEach-Object { "$_" } }
        $code = $LASTEXITCODE
    } finally { $ErrorActionPreference = $prev }
    $text = (@($out) -join "`n").TrimEnd()
    if ($code -ne 0 -and -not $AllowFail) { throw "git $($A -join ' ') 실패 (exit $code): $text" }
    return [pscustomobject]@{ Code = $code; Out = $text }
}
function Git([string[]]$A) { return (Invoke-Git -A $A).Out }
function Git-Lines([string[]]$A) {
    $o = (Invoke-Git -A $A -AllowFail -NoStderr).Out
    if (-not $o) { return @() }
    return @($o -split "`n" | Where-Object { $_ })
}
function Git-Rev([string]$Rev) { return (Invoke-Git -A @('rev-parse', '--verify', '-q', $Rev) -NoStderr).Out.Trim() }
function Test-Ref([string]$Ref) { return ((Invoke-Git -A @('rev-parse', '--verify', '-q', $Ref) -AllowFail -NoStderr).Code -eq 0) }
function Current-Branch { return (Invoke-Git -A @('rev-parse', '--abbrev-ref', 'HEAD') -NoStderr).Out.Trim() }
function Test-Dirty { return [bool]((Invoke-Git -A @('status', '--porcelain') -NoStderr).Out) }
function Reset-Tree([string]$Rev) {
    Git @('reset', '--hard', '-q', $Rev) | Out-Null
    Git @('clean', '-fdq') | Out-Null
}
# 브랜치를 지정 커밋으로 강제 복원 (QA 가 checkout/commit/삭제를 해도 원상 복구)
function Restore-Branch([string]$Branch, [string]$Rev) {
    Git @('checkout', '-q', '-f', '-B', $Branch, $Rev) | Out-Null
    Git @('clean', '-fdq') | Out-Null
}
function Git-Commit([string]$Message) {
    $f = Join-Path $Dirs.Run 'commit_msg.txt'
    Write-Plain $f $Message
    Git @('-c', "user.name=$(Cfg 'GitAuthorName' 'EverPlanet Watchdog')", '-c', "user.email=$(Cfg 'GitAuthorEmail' 'watchdog@localhost')",
        '-c', 'commit.gpgsign=false', 'commit', '-q', '-F', $f) | Out-Null
}
function Clear-StaleGitLock {
    $lock = Join-Path $Server '.git\index.lock'
    if ((Test-Path -LiteralPath $lock) -and -not (Get-Process git -ErrorAction SilentlyContinue)) {
        Log "남아 있던 .git\index.lock 제거 (이전 실행이 비정상 종료됨)" 'WARN'
        Remove-Item -LiteralPath $lock -Force
    }
}

# ═══════════════════════════════ 프로세스 실행 ═══════════════════════════════
function Format-Arg([string]$a) {
    if ($a -eq '') { return '""' }
    if ($a -notmatch '[\s"]') { return $a }
    $r = [regex]::Replace($a, '(\\*)"', [System.Text.RegularExpressions.MatchEvaluator] { param($m) ($m.Groups[1].Value * 2) + '\"' })
    $r = [regex]::Replace($r, '(\\+)$', [System.Text.RegularExpressions.MatchEvaluator] { param($m) $m.Groups[1].Value * 2 })
    return '"' + $r + '"'
}
function Stop-Tree([int]$ProcId) {
    $prev = $ErrorActionPreference; $ErrorActionPreference = 'Continue'
    try { & taskkill.exe /PID $ProcId /T /F 2>&1 | Out-Null } finally { $ErrorActionPreference = $prev }
}
function Expand-Vars([string]$s, [hashtable]$Vars) {
    foreach ($k in $Vars.Keys) { $s = $s.Replace($k, [string]$Vars[$k]) }
    return $s
}
function Invoke-Proc {
    param([string]$Exe, [string[]]$ArgList, [string]$WorkDir, [int]$TimeoutMin, [string]$LogBase, [hashtable]$Env = @{})
    $dir = Split-Path -Parent $LogBase
    if (-not (Test-Path -LiteralPath $dir)) { New-Item -ItemType Directory -Force -Path $dir | Out-Null }
    $outF = "$LogBase.out.txt"; $errF = "$LogBase.err.txt"
    $inF = Join-Path $Dirs.Run 'empty-stdin.txt'
    if (-not (Test-Path -LiteralPath $inF)) { Write-Plain $inF '' }
    $argLine = (@($ArgList) | ForEach-Object { Format-Arg $_ }) -join ' '
    Write-Plain "$LogBase.cmd.txt" ("{0} {1}`r`ncwd={2}`r`nstart={3}`r`n" -f $Exe, $argLine, $WorkDir, (NowS))
    $saved = @{}
    foreach ($k in $Env.Keys) {
        $saved[$k] = [Environment]::GetEnvironmentVariable($k, 'Process')
        $v = [Environment]::ExpandEnvironmentVariables([string]$Env[$k])
        if ($v -eq '') { $v = $null }
        [Environment]::SetEnvironmentVariable($k, $v, 'Process')
    }
    try {
        $sp = @{ FilePath = $Exe; WorkingDirectory = $WorkDir; NoNewWindow = $true; PassThru = $true
                 RedirectStandardOutput = $outF; RedirectStandardError = $errF; RedirectStandardInput = $inF }
        if ($argLine) { $sp.ArgumentList = $argLine }
        $p = Start-Process @sp
    } finally {
        foreach ($k in $saved.Keys) { [Environment]::SetEnvironmentVariable($k, $saved[$k], 'Process') }
    }
    $null = $p.Handle   # ExitCode 를 나중에 읽기 위해 핸들 확보 (PS 5.1 특성)
    $deadline = (Get-Date).AddMinutes($TimeoutMin)
    $kind = 'EXITED'
    while (-not $p.WaitForExit(5000)) {
        if (Test-Path -LiteralPath (Join-Path $Dirs.Control 'STOP')) { Stop-Tree $p.Id; $kind = 'STOPPED'; break }
        if ((Get-Date) -gt $deadline) { Stop-Tree $p.Id; $kind = 'TIMEOUT'; break }
    }
    if ($kind -ne 'EXITED') { [void]$p.WaitForExit(30000) }
    $code = if ($p.HasExited) { $p.ExitCode } else { -1 }
    return @{ Kind = $kind; ExitCode = $code; Out = (Read-Text $outF); Err = (Read-Text $errF) }
}

# ═══════════════════════════════ 에이전트 결과 분류 ═══════════════════════════════
$ErrPat = @{
    Quota    = '(?i)usage limit|limit reached|hit your limit|limit will reset|out of (extra )?usage|quota|resource.?exhausted|rate.?limit|\b429\b|too many requests|exhausted your'
    Auth     = '(?i)not logged in|please (run )?/?log ?in|log ?in again|login required|invalid api key|api key not valid|authentication_error|oauth token|401 unauthori[sz]ed|credentials? (are |is )?(missing|expired|invalid)|re-?authenticate|set an auth method|"code":\s*41\b'
    Network  = '(?i)ENOTFOUND|ECONNRESET|ECONNREFUSED|ETIMEDOUT|EAI_AGAIN|getaddrinfo|fetch failed|network (error|is unreachable)|socket hang up|unable to connect|connection (error|reset|refused|closed)'
    Overload = '(?i)overloaded|\b(500|502|503|504|529)\b|internal server error|service unavailable|bad gateway'
}
function Get-JsonTail([string]$Out) {
    $t = $Out.Trim()
    if (-not $t) { return $null }
    try { return (ConvertFrom-Json $t) } catch { }
    $last = @($t -split "`r?`n" | Where-Object { $_.Trim().StartsWith('{') } | Select-Object -Last 1)
    if ($last.Count -eq 0) { return $null }
    try { return (ConvertFrom-Json $last[0]) } catch { return $null }
}
function Get-Outcome($r) {
    if ($r.Kind -eq 'STOPPED' -or $r.Kind -eq 'TIMEOUT') { return $r.Kind }
    $jsonErr = $false; $resultText = ''
    $j = Get-JsonTail $r.Out
    if ($j -is [System.Management.Automation.PSCustomObject]) {
        $ie = $j.PSObject.Properties['is_error']; if ($ie -and $ie.Value -eq $true) { $jsonErr = $true }
        $er = $j.PSObject.Properties['error'];    if ($er -and $er.Value) { $jsonErr = $true; $resultText += ' ' + (ConvertTo-Json $er.Value -Compress -Depth 4) }
        $rs = $j.PSObject.Properties['result'];   if ($rs -and $rs.Value) { $resultText += ' ' + [string]$rs.Value }
    }
    if ($r.ExitCode -eq 0 -and -not $jsonErr) { return 'OK' }
    # 실패했을 때만 오류 문구를 분류 (정상 출력에 'limit' 같은 단어가 있어도 오판하지 않게). 꼬리 부분만 본다.
    $all = $resultText + "`n" + $r.Err + "`n" + $r.Out
    if ($all.Length -gt 6000) { $all = $resultText + "`n" + $all.Substring($all.Length - 6000) }
    if ($all -match $ErrPat.Quota)    { return 'QUOTA' }
    if ($all -match $ErrPat.Auth)     { return 'AUTH' }
    if ($all -match $ErrPat.Network)  { return 'NETWORK' }
    if ($all -match $ErrPat.Overload) { return 'OVERLOAD' }
    return 'ERROR'
}
function Get-ResetTime([string]$t) {
    $now = Get-Date; $cand = $null
    if ($t -match '\|(\d{10})\b') {
        $cand = [DateTimeOffset]::FromUnixTimeSeconds([long]$Matches[1]).LocalDateTime
    } elseif ($t -match '(?i)(?:retry|try again|reset)s?\s+(?:in|after)\s+((?:\d+\s*h(?:ours?|rs?)?\s*)?(?:\d+\s*m(?:in(?:ute)?s?)?\s*)?(?:[\d.]+\s*s(?:ec(?:ond)?s?)?)?)') {
        $span = $Matches[1]; $sec = 0.0
        if ($span -match '(\d+)\s*h') { $sec += 3600 * [int]$Matches[1] }
        if ($span -match '(\d+)\s*m') { $sec += 60 * [int]$Matches[1] }
        if ($span -match '([\d.]+)\s*s') { $sec += [double]$Matches[1] }
        if ($sec -gt 0) { $cand = $now.AddSeconds($sec) }
    } elseif ($t -match '(?i)resets?\s+(?:at\s+)?(\d{1,2})(?::(\d{2}))?\s*(am|pm)?\b') {
        $h = [int]$Matches[1]; $m = 0; if ($Matches[2]) { $m = [int]$Matches[2] }; $ap = [string]$Matches[3]
        if ($ap -eq 'pm' -and $h -lt 12) { $h += 12 } elseif ($ap -eq 'am' -and $h -eq 12) { $h = 0 }
        if ($h -le 23 -and $m -le 59) { $cand = $now.Date.AddHours($h).AddMinutes($m); if ($cand -le $now) { $cand = $cand.AddDays(1) } }
    }
    if ($cand -and $cand -gt $now -and $cand -lt $now.AddDays(8)) { return $cand }
    return $null
}

# ═══════════════════════════════ 공급자 쿨다운 ═══════════════════════════════
function Get-Prov([string]$Name) {
    if (-not $State.providers.Contains($Name)) {
        $State.providers[$Name] = [ordered]@{ cooldown_until = $null; backoff_min = 0; last = $null; ok = 0; fail = 0 }
    }
    return $State.providers[$Name]
}
function Test-Enabled($Agent) { return -not ($Agent.ContainsKey('Enabled') -and -not $Agent.Enabled) }
function Test-ProvReady([string]$Name) {
    $p = Get-Prov $Name
    return (-not $p.cooldown_until) -or ([datetime]::Parse($p.cooldown_until) -le (Get-Date))
}
function Set-Cooldown([string]$Name, [string]$Kind, [string]$Text = '') {
    $p = Get-Prov $Name
    $until = $null
    switch ($Kind) {
        'QUOTA' {
            $until = Get-ResetTime $Text
            if ($until) { $until = $until.AddMinutes([int](Cfg 'QuotaResetMarginMin' 2)) }
            else { $p.backoff_min = [int][Math]::Min([Math]::Max(30, 2 * [int]$p.backoff_min), 180); $until = (Get-Date).AddMinutes($p.backoff_min) }
        }
        'AUTH'     { $until = (Get-Date).AddHours(6) }
        'OVERLOAD' { $until = (Get-Date).AddMinutes(10) }
        'NETWORK'  { $until = (Get-Date).AddMinutes(3) }
        'INVALID'  { $until = (Get-Date).AddMinutes(20) }
        default    { $until = (Get-Date).AddMinutes(5) }
    }
    $p.cooldown_until = $until.ToString('s'); $p.last = "$Kind @ $(NowS)"; $p.fail = [int]$p.fail + 1
    Log "$Name 쿨다운: $Kind -> $($p.cooldown_until) 까지" 'WARN'
    Emit 'cooldown' @{ provider = $Name; kind = $Kind; until = $p.cooldown_until }
}
function Clear-Cooldown([string]$Name) {
    $p = Get-Prov $Name; $p.cooldown_until = $null; $p.backoff_min = 0; $p.ok = [int]$p.ok + 1; $p.last = "OK @ $(NowS)"
}
function Get-ReadyProvider($Chain) {
    foreach ($a in @($Chain)) { if ((Test-Enabled $a) -and (Test-ProvReady $a.Name)) { return $a } }
    return $null
}
function Wait-Chain($Chain, [string]$Why) {
    $times = @(foreach ($a in @($Chain)) {
        if (-not (Test-Enabled $a)) { continue }
        $p = Get-Prov $a.Name
        if ($p.cooldown_until) { [datetime]::Parse($p.cooldown_until) } else { Get-Date }
    })
    $next = Get-Date
    if ($times.Count) { $next = @($times | Sort-Object)[0] }
    $sec = [int][Math]::Max(30, [Math]::Min(1800, ($next - (Get-Date)).TotalSeconds + 5))
    return @{ Wait = $sec; Why = "$Why (가장 빠른 재개 $($next.ToString('MM-dd HH:mm')))" }
}

function Run-Agent {
    param([hashtable]$Agent, [string]$Role, [string]$PromptFile, [string]$WorkDir, [int]$TimeoutMin, [string]$LogBase, [switch]$Critical)
    $short = "Read the file $PromptFile and follow its instructions exactly. The file is written in Korean. Nobody is watching this session, so do not ask questions."
    $vars = @{ '{PROMPT}' = $short; '{PROMPTFILE}' = $PromptFile; '{ROLE}' = $Role; '{SERVER}' = $Server; '{PROJECT}' = $Project; '{ROOT}' = $Root }
    $argList = @(foreach ($a in $Agent.Args) { Expand-Vars ([string]$a) $vars })
    $envs = @{}
    if ($Agent.ContainsKey('Env')) { foreach ($k in $Agent.Env.Keys) { $envs[$k] = Expand-Vars ([string]$Agent.Env[$k]) $vars } }
    Log "-> $($Agent.Name) [$Role] 시작 (제한 ${TimeoutMin}분)"
    Emit 'turn_start' @{ provider = $Agent.Name; role = $Role; task = $(if ($State.task) { $State.task.id } else { $null }) }
    $State.waiting = $null; $State.running = [ordered]@{ provider = $Agent.Name; role = $Role; since = (NowS) }; Save-State
    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    $r = Invoke-Proc -Exe $Agent.Exe -ArgList $argList -WorkDir $WorkDir -TimeoutMin $TimeoutMin -LogBase $LogBase -Env $envs
    $r.Kind = Get-Outcome $r
    $min = [Math]::Round($sw.Elapsed.TotalMinutes, 1)
    Log "<- $($Agent.Name) [$Role] $($r.Kind) (exit $($r.ExitCode), ${min}분)"
    Emit 'turn_end' @{ provider = $Agent.Name; role = $Role; kind = $r.Kind; exit = $r.ExitCode; minutes = $min }
    $State.running = $null
    $tail = $r.Err + "`n" + $r.Out
    switch ($r.Kind) {
        'OK'       { Clear-Cooldown $Agent.Name; $State.counters.consecutive_infra = 0 }
        'QUOTA'    { Set-Cooldown $Agent.Name 'QUOTA' $tail }
        'NETWORK'  { Set-Cooldown $Agent.Name 'NETWORK' }
        'OVERLOAD' { Set-Cooldown $Agent.Name 'OVERLOAD' }
        'AUTH'     {
            Set-Cooldown $Agent.Name 'AUTH'
            if ($Critical) { Halt "$($Agent.Name) 인증 오류 - 수동 로그인 필요 (claude: 'claude' 실행 후 /login, 또는 setup-token)" }
            else { Notify 'AUTH' "$($Agent.Name) 인증 오류 - 6시간 제외하고 다음 공급자 사용. 수동 로그인 필요" }
        }
        'ERROR'    { $State.counters.consecutive_infra = [int]$State.counters.consecutive_infra + 1; Set-Cooldown $Agent.Name 'ERROR' }
        'TIMEOUT'  { $State.counters.consecutive_infra = [int]$State.counters.consecutive_infra + 1 }
    }
    Save-State
    return $r
}

# ═══════════════════════════════ 태스크 대기열 (board\QUEUE.md) ═══════════════════════════════
#  ## 4.110 | 제목
#  - deps: 4.109            (없으면 -)
#  - verify: AUTO | LIVE    (LIVE = K 클라이언트 실기 확인이 남는 태스크)
#  - evidence: analysis/..., devdata/csv/...
#  - accept:
#    - 자동 검증 가능한 완료 조건
function Read-TaskBlocks([string]$Text) {
    $Text = [regex]::Replace($Text, '(?s)<!--.*?-->', '')
    $blocks = New-Object System.Collections.ArrayList
    $cur = $null; $inAccept = $false
    foreach ($line in ($Text -split "`r?`n")) {
        if ($line -match '^##\s+(\d+(?:\.\d+)+)\s*\|\s*(.+?)\s*$') {
            if ($cur) { [void]$blocks.Add($cur) }
            $cur = [ordered]@{ id = $Matches[1]; title = $Matches[2]; deps = @(); verify = 'AUTO'; evidence = @(); accept = 0; lines = (New-Object System.Collections.ArrayList) }
            [void]$cur.lines.Add($line); $inAccept = $false; continue
        }
        if (-not $cur) { continue }
        if ($line -match '^#{1,2}\s') { [void]$blocks.Add($cur); $cur = $null; continue }
        [void]$cur.lines.Add($line)
        if ($line -match '^\s*-\s*deps:\s*(.*)$') { $cur.deps = @($Matches[1] -split '[,\s]+' | Where-Object { $_ -match '^\d+(\.\d+)+$' }); $inAccept = $false }
        elseif ($line -match '^\s*-\s*verify:\s*(\w+)') { $cur.verify = $Matches[1].ToUpper(); $inAccept = $false }
        elseif ($line -match '^\s*-\s*evidence:\s*(.*)$') { $cur.evidence = @($Matches[1] -split '\s*,\s*' | Where-Object { $_.Trim() }); $inAccept = $false }
        elseif ($line -match '^\s*-\s*accept:\s*(.*)$') { $inAccept = $true; if ($Matches[1].Trim()) { $cur.accept++ } }
        elseif ($inAccept -and $line -match '^\s{2,}[-*]\s+\S') { $cur.accept++ }
    }
    if ($cur) { [void]$blocks.Add($cur) }
    foreach ($b in $blocks) { $b.spec = (($b.lines -join "`n").Trim()); $b.Remove('lines') }
    return , $blocks
}
function Get-Queue { return , (Read-TaskBlocks (Read-Text $BoardFile.Queue)) }
function Select-Next {
    param([string[]]$Exclude = @(), [switch]$IgnoreDeps)
    $tasks = Get-Queue
    $known = @{}
    foreach ($t in $tasks) { if (-not $known.ContainsKey($t.id)) { $known[$t.id] = $t } }
    $pending = @($known.Values | Where-Object { -not ($State.done -contains $_.id) -and -not ($State.blocked -contains $_.id) -and -not ($Exclude -contains $_.id) } |
        Sort-Object { [version]$_.id })
    $cascade = New-Object System.Collections.ArrayList
    $pick = $null
    foreach ($t in $pending) {
        if ($IgnoreDeps) { $pick = $t; break }
        $bad = @($t.deps | Where-Object { $State.blocked -contains $_ })
        if ($bad.Count) { [void]$cascade.Add(@{ Task = $t; Deps = $bad }); continue }
        $open = @($t.deps | Where-Object { $known.ContainsKey($_) -and -not ($State.done -contains $_) })
        if ($open.Count) { continue }
        $pick = $t; break
    }
    return @{ Task = $pick; Pending = $pending.Count; Cascade = $cascade; All = $pending }
}
function Brief-Path([string]$Id) { return (Join-Path $Dirs.Briefs "$Id.md") }

# ═══════════════════════════════ 프롬프트 ═══════════════════════════════
function Render-Prompt([string]$Template, [hashtable]$Vars, [string]$OutName) {
    $t = Read-Text (Join-Path $Prompts $Template)
    foreach ($k in $Vars.Keys) { $t = $t.Replace("{{$k}}", [string]$Vars[$k]) }
    $out = Join-Path $Dirs.Run $OutName
    Write-Plain $out $t
    return $out
}
function Base-Vars {
    $v = @{ PROJECT = $Project; SERVER = $Server; BOARD = $Dirs.Board; RUN = $Dirs.Run; ROOT = $Root; MAX_ATTEMPTS = $MaxAttempts }
    $t = $State.task
    if ($t) {
        $v.TASK_ID = $t.id; $v.TASK_TITLE = $t.title; $v.TASK_SPEC = $t.spec; $v.VERIFY = $t.verify; $v.ATTEMPT = $t.attempt
        $v.BRANCH = $t.branch; $v.BASE = $t.base; $v.ATTEMPT_COMMIT = $t.attempt_commit; $v.TURN_ID = $t.turn_id
    }
    return $v
}
function New-TurnId([string]$Prefix) {
    $State.counters.turn_seq = [int]$State.counters.turn_seq + 1
    return ('{0}{1:D5}-{2}' -f $Prefix, [int]$State.counters.turn_seq, [guid]::NewGuid().ToString('N').Substring(0, 4))
}
function Archive-Dir {
    $d = Join-Path $Dirs.Archive ("{0}\attempt-{1}" -f $State.task.id, $State.task.attempt)
    if (-not (Test-Path -LiteralPath $d)) { New-Item -ItemType Directory -Force -Path $d | Out-Null }
    return $d
}
function Read-Report {
    $txt = Read-Text $BoardFile.Work
    $h = @{ Result = $null; Task = $null; Turn = $null; Summary = $null; Text = $txt }
    foreach ($line in @($txt -split "`r?`n" | Select-Object -First 12)) {
        if     ($line -match '^\W*RESULT:\W*(\w+)')        { $h.Result = $Matches[1].ToUpper() }
        elseif ($line -match '^\W*TASK:\W*([\d.]+)')       { $h.Task = $Matches[1] }
        elseif ($line -match '^\W*TURN:\W*([\w-]+)')       { $h.Turn = $Matches[1] }
        elseif ($line -match '^\W*SUMMARY:\s*\**\s*(.+)$') { $h.Summary = $Matches[1].Trim() }
    }
    return $h
}
function Read-Verdict([string]$Turn, [string]$TaskId) {
    $first = @((Read-Text $BoardFile.Review) -split "`r?`n" | Where-Object { $_.Trim() } | Select-Object -First 1)
    if ($first.Count -eq 0) { return $null }
    $l = $first[0]
    if ($l -notmatch '^\W*STATUS:\W*(PASS|FAIL|BLOCKED)\b') { return $null }
    $v = $Matches[1].ToUpper()
    if ($l -notmatch ('turn=\W*' + [regex]::Escape($Turn))) { return $null }      # 이번 턴에 쓴 판정만 인정 (이전 판정 재사용 방지)
    if ($l -notmatch ('task=\W*' + [regex]::Escape($TaskId) + '(?![\d.])')) { return $null }
    return $v
}

# ═══════════════════════════════ HALT · 제어 파일 ═══════════════════════════════
function Halt([string]$Reason) {
    if ($State.phase -ne 'HALTED') { $State.halted_from = $State.phase }
    $State.halt_reason = $Reason; $State.phase = 'HALTED'; Save-State
    Log "HALT: $Reason" 'ERROR'; Emit 'halt' @{ reason = $Reason }
    Notify 'HALT' $Reason
}
function Ctl([string]$Name) { return (Join-Path $Dirs.Control $Name) }
function Handle-Control {
    if (Test-Path -LiteralPath (Ctl 'STOP')) {
        Remove-Item -LiteralPath (Ctl 'STOP') -Force
        if (-not (Test-Path -LiteralPath (Ctl 'PAUSE'))) { Write-Plain (Ctl 'PAUSE') "stop $(NowS)" }
        Log '즉시 중단(STOP) 처리됨 -> 일시정지 상태'
    }
    if (Test-Path -LiteralPath (Ctl 'RESUME')) {
        Remove-Item -LiteralPath (Ctl 'RESUME') -Force
        if (Test-Path -LiteralPath (Ctl 'PAUSE')) { Remove-Item -LiteralPath (Ctl 'PAUSE') -Force }
        if ($State.phase -eq 'HALTED') {
            # PLAN/SELECT 에서 멈췄으면 사람이 QUEUE.md 를 고쳤을 수 있으므로 SELECT 부터 다시
            $back = if ($State.halted_from -and @('HALTED', 'PLAN', 'SELECT') -notcontains $State.halted_from) { $State.halted_from } else { 'SELECT' }
            $State.halt_reason = $null; $State.halted_from = $null
            $State.counters.consecutive_infra = 0; $State.counters.consecutive_blocked = 0; $State.counters.plan_failures = 0
            Set-Phase $back
            Log "HALT 해제 -> $back 단계부터 재개"
        } else { Log '재개(RESUME)' }
        Emit 'resume'
    }
    if (Test-Path -LiteralPath (Ctl 'SKIP')) {
        Remove-Item -LiteralPath (Ctl 'SKIP') -Force
        if ($State.task -and @('MERGE', 'BLOCK') -notcontains $State.phase -and -not ($State.phase -eq 'HALTED' -and @('MERGE', 'BLOCK') -contains $State.halted_from)) {
            $State.task.block_reason = '사용자 SKIP'; $State.task.user_skip = $true
            $State.halt_reason = $null; $State.halted_from = $null
            Set-Phase 'BLOCK'
            Log "사용자 SKIP: $($State.task.id)"
        } else { Log 'SKIP 무시 (진행 중 태스크 없음 또는 병합/차단 처리 중)' 'WARN' }
    }
}
function Wait-Interruptible([int]$Seconds, [string]$Why) {
    if ($Why) {
        Log ("대기 {0:N0}분: {1}" -f ($Seconds / 60), $Why)
        $State.waiting = [ordered]@{ until = (Get-Date).AddSeconds($Seconds).ToString('s'); why = $Why }; Save-State
    }
    $end = (Get-Date).AddSeconds($Seconds)
    while ((Get-Date) -lt $end) {
        foreach ($f in 'STOP', 'RESUME', 'SKIP') { if (Test-Path -LiteralPath (Ctl $f)) { return } }
        Start-Sleep -Seconds 5
    }
}
function Test-Online {
    foreach ($h in @('api.anthropic.com', 'generativelanguage.googleapis.com', 'www.google.com')) {
        $c = New-Object System.Net.Sockets.TcpClient
        try {
            $iar = $c.BeginConnect($h, 443, $null, $null)
            if ($iar.AsyncWaitHandle.WaitOne(5000) -and $c.Connected) { return $true }
        } catch { } finally { $c.Close() }
    }
    return $false
}

# ═══════════════════════════════ 단계 (phase) ═══════════════════════════════
#  SELECT -> PREP -> [BRIEF] -> IMPLEMENT -> GATE -> QA -> MERGE -> SELECT
#                                  ^           |      |
#                                  +- FAILED <-+------+ (FAIL)      FAILED x3 / CANNOT / QA BLOCKED -> BLOCK -> SELECT
#  대기열이 비면 PLAN -> SELECT.   사람 개입이 필요하면 HALTED.

function Step-Select {
    $sel = Select-Next
    foreach ($c in $sel.Cascade) {
        Log "연쇄 차단: $($c.Task.id) (선행 $($c.Deps -join ', ') 가 BLOCKED)" 'WARN'
        Add-BlockedEntry $c.Task.id $c.Task.title "선행 태스크 BLOCKED: $($c.Deps -join ', ')" $null $null; [void]$State.blocked.Add($c.Task.id); Save-State
    }
    if ($sel.Task) {
        $t = $sel.Task
        $State.task = [ordered]@{
            id = $t.id; title = $t.title; verify = $t.verify; spec = $t.spec; branch = "wip/$($t.id)"; base = $null
            attempt = 1; fails = 0; turn_id = $null; qa_turn = $null; attempt_commit = $null; interrupts = 0; timeouts = 0
            block_reason = $null; user_skip = $false; merge_step = 0; qa_provider = $null; tests = $null; started = (NowS)
        }
        Log "태스크 시작: $($t.id) $($t.title) [verify=$($t.verify)]"
        Emit 'task_start' @{ task = $t.id; title = $t.title }
        Set-Phase 'PREP'; return 'CONTINUE'
    }
    if ($sel.Cascade.Count) { return 'CONTINUE' }   # 연쇄 차단 처리 후 다시 선택
    if ($sel.Pending -gt 0) { Halt "대기 태스크 $($sel.Pending)개가 남았지만 의존성이 풀리지 않음 (순환 또는 잘못된 deps) - QUEUE.md 확인"; return 'CONTINUE' }
    Set-Phase 'PLAN'; return 'CONTINUE'
}

function Step-Prep {
    $t = $State.task
    if (Test-Dirty) { Halt "서버 저장소($(Current-Branch))에 커밋되지 않은 변경이 있음 - 사람이 정리한 뒤 resume (자동으로 지우지 않음)"; return 'CONTINUE' }
    if ((Current-Branch) -ne $Main) { Git @('checkout', '-q', $Main) | Out-Null }
    $t.base = Git-Rev $Main
    Git @('checkout', '-q', '-B', $t.branch, $Main) | Out-Null
    Write-Plain $BoardFile.Work "RESULT: PENDING`nTASK: $($t.id)`nTURN: -`n"
    Write-Plain $BoardFile.Review "STATUS: PENDING task=$($t.id) turn=-`n"
    if ((Cfg 'UseBriefs' $true) -and -not (Test-Path -LiteralPath (Brief-Path $t.id))) { Set-Phase 'BRIEF' } else { Set-Phase 'IMPLEMENT' }
    return 'CONTINUE'
}

function Invoke-Brief([string]$Id, [string]$Title, [string]$Spec) {
    $prov = Get-ReadyProvider (Cfg 'QaChain')
    if (-not $prov) { return $false }
    if (-not ($State.briefs_tried -contains $Id)) { [void]$State.briefs_tried.Add($Id) }
    $file = Brief-Path $Id
    $vars = @{ PROJECT = $Project; SERVER = $Server; BOARD = $Dirs.Board; RUN = $Dirs.Run; TASK_ID = $Id; TASK_TITLE = $Title; TASK_SPEC = $Spec; BRIEF_FILE = $file }
    $pf = Render-Prompt 'brief.md' $vars 'brief_prompt.md'
    $headBefore = Git-Rev 'HEAD'; $branchBefore = Current-Branch
    $r = Run-Agent -Agent $prov -Role 'brief' -PromptFile $pf -WorkDir $Project -TimeoutMin (Timeout 'BriefMin' 25) -LogBase (Join-Path (Join-Path $Dirs.Archive $Id) "brief-$(Stamp)-$($prov.Name)")
    Restore-Branch $branchBefore $headBefore   # 브리프 담당이 코드를 건드렸으면 원복 (작업트리는 깨끗한 상태에서만 호출됨)
    return ($r.Kind -eq 'OK' -and (Test-Path -LiteralPath $file))
}
function Step-Brief {
    $t = $State.task
    $ok = Invoke-Brief $t.id $t.title $t.spec
    Log "브리프 $($t.id): $(if ($ok) { '작성됨' } else { '없이 진행' })"
    Set-Phase 'IMPLEMENT'   # 브리프는 선택 사항: 실패해도 진행
    return 'CONTINUE'
}
# Claude 쿨다운 동안 QA 쪽 할당량으로 다음 태스크들의 브리프를 미리 만든다
function Try-LookaheadBrief {
    if (-not (Cfg 'UseBriefs' $true)) { return $false }
    if (-not (Get-ReadyProvider (Cfg 'QaChain'))) { return $false }
    if (Test-Dirty) { return $false }
    $n = [int](Cfg 'BriefLookahead' 2)
    $sel = Select-Next -Exclude @($State.task.id) -IgnoreDeps
    foreach ($c in @($sel.All | Select-Object -First $n)) {
        if ((Test-Path -LiteralPath (Brief-Path $c.id)) -or ($State.briefs_tried -contains $c.id)) { continue }
        Log "Claude 쿨다운 중 -> $($c.id) 브리프 선작업"
        [void](Invoke-Brief $c.id $c.title $c.spec)
        return $true
    }
    return $false
}

function Step-Implement {
    $t = $State.task
    $impl = $Cfg.Implementer
    if ((Current-Branch) -ne $t.branch) {
        if (Test-Dirty) { Halt "구현 단계인데 작업트리가 $(Current-Branch) 에서 dirty - 확인 필요"; return 'CONTINUE' }
        Git @('checkout', '-q', $t.branch) | Out-Null
    }
    if (-not (Test-ProvReady $impl.Name)) {
        if (Try-LookaheadBrief) { return 'CONTINUE' }
        return (Wait-Chain @($impl) "$($impl.Name) 할당량/오류 쿨다운")
    }
    $resumed = Test-Dirty    # 구현 턴이 끝나면 항상 커밋하므로, 여기서 dirty = 직전 턴이 중간에 끊겼다는 뜻
    $t.turn_id = New-TurnId 'C'; Save-State
    $v = Base-Vars
    $v.RESUME_NOTE = if ($resumed) { '- **주의: 직전 구현 턴이 중간에 끊겼다** (할당량·네트워크·정전·타임아웃). 작업트리에 그 턴의 미완성 변경이 남아 있다. `git status` / `git diff` 로 확인하고 이어서 완성하라.' } else { '' }
    $v.PREV_REVIEW_NOTE = if ([int]$t.attempt -gt 1) { "직전 판정: ``$($BoardFile.Review)`` - FAIL 지적 사항을 모두 해결하라 (이번이 $($t.attempt)번째 시도, $MaxAttempts 번째도 FAIL 이면 이 태스크는 차단된다)" } else { '직전 판정: 없음 (첫 시도)' }
    $bp = Brief-Path $t.id
    $v.BRIEF_NOTE = if (Test-Path -LiteralPath $bp) { "사전 조사 브리프: ``$bp`` (다른 AI 가 쓴 참고 자료 - 인용된 근거는 원본에서 직접 확인하라)" } else { '사전 조사 브리프: 없음' }
    $pf = Render-Prompt 'implement.md' $v 'implement_prompt.md'
    $r = Run-Agent -Agent $impl -Role 'implement' -PromptFile $pf -WorkDir $Server -TimeoutMin (Timeout 'ImplementMin' 100) -LogBase (Join-Path (Archive-Dir) "implement-$($t.turn_id)") -Critical
    switch ($r.Kind) {
        'OK' {
            $t.interrupts = 0; $t.timeouts = 0
            $rep = Read-Report
            Copy-Safe $BoardFile.Work (Join-Path (Archive-Dir) "work-$($t.turn_id).md")
            if ($rep.Result -eq 'CANNOT' -and $rep.Turn -eq $t.turn_id) {
                $t.block_reason = "구현 담당이 불가 판정 (CANNOT): $($rep.Summary)"
                Set-Phase 'BLOCK'; return 'CONTINUE'
            }
            Set-Phase 'GATE'; return 'CONTINUE'
        }
        'TIMEOUT' {
            $t.timeouts = [int]$t.timeouts + 1
            if ($t.timeouts -ge 2) { Log '구현 턴 2회 연속 시간 초과 -> 남은 작업으로 게이트 진행' 'WARN'; Set-Phase 'GATE'; return 'CONTINUE' }
            Save-State; return 'CONTINUE'
        }
        'STOPPED' { Save-State; return 'CONTINUE' }
        default {
            $t.interrupts = [int]$t.interrupts + 1
            if ($t.interrupts -ge 4) { Log '같은 시도에서 4회 중단 -> 작업트리를 시도 시작점으로 되돌림' 'WARN'; Reset-Tree 'HEAD'; $t.interrupts = 0 }
            Save-State; return 'CONTINUE'
        }
    }
}

function Get-TestCounts {
    $dir = Join-Path $Server 'build\test-results\test'
    if (-not (Test-Path -LiteralPath $dir)) { return $null }
    $c = [ordered]@{ total = 0; failures = 0; errors = 0; skipped = 0; suites = 0 }
    foreach ($f in Get-ChildItem -LiteralPath $dir -Filter 'TEST-*.xml') {
        try {
            [xml]$x = Read-Text $f.FullName
            $s = $x.testsuite
            $c.total += [int]$s.tests; $c.failures += [int]$s.failures; $c.errors += [int]$s.errors; $c.skipped += [int]$s.skipped; $c.suites++
        } catch { }
    }
    if ($c.suites -eq 0) { return $null }
    return $c
}
function Fail-Attempt([string]$Title, $Problems, [string]$Extra = '') {
    $t = $State.task
    $list = (@($Problems) | ForEach-Object { "- $_" }) -join "`n"
    $body = "STATUS: FAIL task=$($t.id) turn=GATE-$($t.turn_id)`n`n## 판정: $Title`n(오케스트레이터의 결정적 검사 결과 - LLM QA 는 생략됨)`n`n$list`n`n$Extra`n"
    Write-Plain $BoardFile.Review $body
    Copy-Safe $BoardFile.Review (Join-Path (Archive-Dir) "review-gate-$($t.turn_id).md")
    Log "게이트 FAIL ($($t.id) 시도 $($t.attempt)): $(@($Problems) -join ' / ')" 'WARN'
    Set-Phase 'FAILED'
}
function Step-Gate {
    $t = $State.task
    $problems = New-Object System.Collections.ArrayList
    if ((Current-Branch) -ne $t.branch) { [void]$problems.Add("구현 턴이 끝났을 때 브랜치가 $($t.branch) 가 아니었음 ($(Current-Branch)) - git 조작 금지 위반"); Git @('checkout', '-q', $t.branch) | Out-Null }
    $rep = Read-Report
    if ($rep.Turn -ne $t.turn_id) { [void]$problems.Add("구현 보고서 $($BoardFile.Work) 가 이번 턴($($t.turn_id))에 작성되지 않음 (첫 4줄 형식 확인)") }
    if (Test-Dirty) {
        Git @('add', '-A') | Out-Null
        Git-Commit "wip $($t.id) attempt $($t.attempt) ($($t.turn_id))`n"
    }
    $head = Git-Rev 'HEAD'
    if ((Invoke-Git -A @('merge-base', '--is-ancestor', $t.base, $head) -AllowFail).Code -ne 0) { [void]$problems.Add("브랜치 이력이 기준 커밋 $($t.base) 에서 벗어남 (이력 조작)") }
    $t.attempt_commit = $head; Save-State

    $stat = Join-Path $Dirs.Run 'attempt.stat.txt'; $diff = Join-Path $Dirs.Run 'attempt.diff'
    Invoke-Git -A @('diff', '--stat=200', $t.base, $head, "--output=$stat") -AllowFail | Out-Null
    Invoke-Git -A @('diff', $t.base, $head, "--output=$diff") -AllowFail | Out-Null
    Copy-Safe $diff (Join-Path (Archive-Dir) 'attempt.diff')

    # 보상 해킹(reward hacking) 방지: 테스트 삭제 · 보호 경로 · 테스트 무력화 패턴
    $protected = @(Cfg 'ProtectedPaths' @())
    foreach ($l in (Git-Lines @('-c', 'core.quotepath=off', 'diff', '--name-status', $t.base, $head))) {
        $parts = @($l -split "`t")
        if ($parts.Count -lt 2) { continue }
        if ($parts[0] -like 'D*' -and $parts[1] -like 'src/test/*') { [void]$problems.Add("기존 테스트 파일 삭제: $($parts[1])") }
        foreach ($pp in $protected) { foreach ($x in $parts[1..($parts.Count - 1)]) { if ($x.StartsWith($pp)) { [void]$problems.Add("보호 경로 변경 금지: $x") } } }
    }
    $added = (Invoke-Git -A @('diff', '-U0', $t.base, $head, '--', 'src/test') -AllowFail -NoStderr).Out
    foreach ($line in ($added -split "`n")) {
        if (-not $line.StartsWith('+') -or $line.StartsWith('+++')) { continue }
        foreach ($pat in @(Cfg 'ForbiddenTestPatterns' @())) { if ($line -match $pat) { [void]$problems.Add("테스트 무력화 패턴 추가 ($pat): $($line.Trim())") } }
    }

    # 빌드 + 전체 테스트 (결과 XML 을 지워 반드시 새로 실행)
    $tr = Join-Path $Server 'build\test-results\test'
    if (Test-Path -LiteralPath $tr) { Remove-Item -LiteralPath $tr -Recurse -Force }
    Log "게이트: $(Cfg 'GateCommand') ($($t.id) 시도 $($t.attempt))"
    $g = Invoke-Proc -Exe 'cmd.exe' -ArgList @('/c', (Cfg 'GateCommand')) -WorkDir $Server -TimeoutMin (Timeout 'GateMin' 40) -LogBase (Join-Path (Archive-Dir) 'gate')
    if ($g.Kind -eq 'STOPPED') { return 'CONTINUE' }
    if ($g.Kind -eq 'TIMEOUT') { [void]$problems.Add("빌드/테스트 시간 초과 ($(Timeout 'GateMin' 40)분)") }
    elseif ($g.ExitCode -ne 0) { [void]$problems.Add("빌드 또는 JUnit 실패 (exit $($g.ExitCode)) - 아래 로그 참고") }
    $tests = Get-TestCounts
    $t.tests = $tests
    $base = $State.baseline_tests
    if ($tests -and $base) {
        if ([int]$tests.total -lt [int]$base.total) { [void]$problems.Add("테스트 수 감소: $($base.total) -> $($tests.total)") }
        if ([int]$tests.skipped -gt [int]$base.skipped) { [void]$problems.Add("건너뛴(skipped) 테스트 증가: $($base.skipped) -> $($tests.skipped)") }
    }
    $logLines = @(($g.Out + "`n" + $g.Err) -split "`r?`n")
    $tail = ($logLines | Select-Object -Last 120) -join "`n"
    $summary = "task=$($t.id) attempt=$($t.attempt) commit=$head`ngate: $(Cfg 'GateCommand') -> $($g.Kind) exit=$($g.ExitCode)`n" +
               "tests: $(if ($tests) { "total=$($tests.total) failures=$($tests.failures) errors=$($tests.errors) skipped=$($tests.skipped)" } else { '(결과 XML 없음)' })`n" +
               "baseline: $(if ($base) { "total=$($base.total) skipped=$($base.skipped)" } else { '(없음)' })`n" +
               "problems: $(if ($problems.Count) { ($problems -join ' | ') } else { '없음' })`n`n--- 게이트 출력 끝부분 ---`n$tail`n"
    Write-Plain (Join-Path $Dirs.Run 'gate.txt') $summary
    Copy-Safe (Join-Path $Dirs.Run 'gate.txt') (Join-Path (Archive-Dir) 'gate.txt')
    if ($problems.Count) { Fail-Attempt '결정적 게이트 실패' $problems ("``````text`n$tail`n``````"); return 'CONTINUE' }
    Log "게이트 통과 ($(if ($tests) { "테스트 $($tests.total)개" } else { '테스트 결과 없음' }))"
    Set-Phase 'QA'; return 'CONTINUE'
}

function Step-QA {
    $t = $State.task
    Restore-Branch $t.branch $t.attempt_commit
    $prov = Get-ReadyProvider (Cfg 'QaChain')
    if (-not $prov) { return (Wait-Chain (Cfg 'QaChain') 'QA 공급자 전부 쿨다운') }
    $t.qa_turn = New-TurnId 'Q'; Save-State
    $v = Base-Vars; $v.TURN_ID = $t.qa_turn
    Write-Plain $BoardFile.Review "STATUS: PENDING task=$($t.id) turn=$($t.qa_turn)`n"
    $pf = Render-Prompt 'qa.md' $v 'qa_prompt.md'
    $r = Run-Agent -Agent $prov -Role 'qa' -PromptFile $pf -WorkDir $Project -TimeoutMin (Timeout 'QaMin' 50) -LogBase (Join-Path (Archive-Dir) "qa-$($t.qa_turn)-$($prov.Name)")
    Restore-Branch $t.branch $t.attempt_commit   # QA 가 무엇을 바꿨든 검증 대상 커밋으로 원복
    if ($r.Kind -ne 'OK') { return 'CONTINUE' }
    Copy-Safe $BoardFile.Review (Join-Path (Archive-Dir) "review-$($t.qa_turn)-$($prov.Name).md")
    $verdict = Read-Verdict $t.qa_turn $t.id
    if (-not $verdict) {
        Log "QA 판정 형식 오류 ($($prov.Name)): REVIEW.md 첫 줄이 'STATUS: PASS|FAIL|BLOCKED task=$($t.id) turn=$($t.qa_turn)' 이 아님" 'WARN'
        Set-Cooldown $prov.Name 'INVALID'
        $State.counters.consecutive_infra = [int]$State.counters.consecutive_infra + 1
        Save-State; return 'CONTINUE'
    }
    $t.qa_provider = $prov.Name
    Log "QA 판정: $verdict ($($t.id) 시도 $($t.attempt), $($prov.Name))"
    Emit 'verdict' @{ task = $t.id; attempt = $t.attempt; verdict = $verdict; provider = $prov.Name }
    switch ($verdict) {
        'PASS'    { Set-Phase 'MERGE' }
        'FAIL'    { Set-Phase 'FAILED' }
        'BLOCKED' { $t.block_reason = "QA 가 BLOCKED 판정 ($($prov.Name)) - 명세/근거 문제"; Set-Phase 'BLOCK' }
    }
    return 'CONTINUE'
}

function Step-Failed {
    $t = $State.task
    $t.fails = [int]$t.fails + 1
    Emit 'attempt_fail' @{ task = $t.id; attempt = $t.attempt; fails = $t.fails }
    if ($t.fails -ge $MaxAttempts) { $t.block_reason = "$($t.fails)회 연속 FAIL (3진 아웃)"; Set-Phase 'BLOCK'; return 'CONTINUE' }
    $t.attempt = [int]$t.attempt + 1; $t.interrupts = 0; $t.timeouts = 0
    Log "재시도: $($t.id) 시도 $($t.attempt)/$MaxAttempts"
    Set-Phase 'IMPLEMENT'; return 'CONTINUE'
}

function Add-HistoryEntry {
    $hf = Cfg 'HistoryFile' ''
    if (-not $hf -or -not (Test-Path -LiteralPath $hf)) { return }
    $t = $State.task
    $body = @((Read-Text $BoardFile.Work) -split "`r?`n" | Where-Object { $_ -notmatch '^\W*(RESULT|TASK|TURN):' }) -join "`n"
    $body = ($body -replace '(?m)^\W*SUMMARY:\s*', '요약: ').Trim()
    $live = if ($t.verify -eq 'LIVE') { ' - 실기 미확인 (board\LIVE_TEST.md)' } else { '' }
    $entry = "### $($t.id) $($t.title) (자동 파이프라인 $(Get-Date -Format 'yyyy-MM-dd'), QA PASS: $($t.qa_provider), 시도 $($t.attempt))$live`n`n$body`n`n"
    $text = Read-Text $hf
    if ($text.Contains("`r`n")) { $entry = $entry -replace "(?<!`r)`n", "`r`n" }
    $pat = Cfg 'HistoryInsertBefore' ''
    $m = if ($pat) { [regex]::Match($text, $pat, [System.Text.RegularExpressions.RegexOptions]::Multiline) } else { $null }
    if ($m -and $m.Success) { $text = $text.Insert($m.Index, $entry) } else { $text = $text.TrimEnd() + "`n`n" + $entry }
    Write-Durable $hf $text -NoBackup -Bom:(Test-Bom $hf)
}
function Step-Merge {
    $t = $State.task; $tag = "task/$($t.id)"
    if ([int]$t.merge_step -eq 0) {
        if (-not (Test-Ref "refs/tags/$tag")) {
            Git @('checkout', '-q', '-f', $Main) | Out-Null; Git @('clean', '-fdq') | Out-Null
            if ((Git-Rev $Main) -ne $t.base) { Log "주의: $Main 이 태스크 시작 후 움직였음 ($($t.base) -> $(Git-Rev $Main))" 'WARN' }
            $m = Invoke-Git -A @('merge', '--squash', $t.attempt_commit) -AllowFail
            if ($m.Code -ne 0) { Git @('reset', '--hard', '-q', $Main) | Out-Null; Halt "$($t.id) 를 $Main 에 병합하다 충돌: $($m.Out)"; return 'CONTINUE' }
            $rep = Read-Report
            $summary = if ($rep.Summary) { $rep.Summary } else { $t.title }
            if ((Invoke-Git -A @('diff', '--cached', '--quiet') -AllowFail).Code -ne 0) {
                Git-Commit ("$($t.id): $summary`n`n[auto] QA PASS by $($t.qa_provider), attempt $($t.attempt)/$MaxAttempts, verify=$($t.verify)`nturns: $($t.turn_id) / $($t.qa_turn)`n")
            } else { Log "$($t.id): 서버 코드 변경 없음 (태그만 기록)" }
            Git @('tag', $tag) | Out-Null
        }
        $t.merged_commit = Git-Rev "refs/tags/$tag"; $t.merge_step = 1; Save-State
    }
    if ([int]$t.merge_step -eq 1) {
        try { Add-HistoryEntry } catch { Log "작업 기록(HistoryFile) 삽입 실패: $($_.Exception.Message)" 'WARN' }
        $t.merge_step = 2; Save-State
    }
    if ([int]$t.merge_step -eq 2) {
        $c = if ($t.merged_commit) { $t.merged_commit.Substring(0, [Math]::Min(10, $t.merged_commit.Length)) } else { '-' }
        Add-Text $BoardFile.Done ("- {0} | {1} | {2} | 시도 {3} | QA {4} | {5}`n" -f (Get-Date -Format 'yyyy-MM-dd HH:mm'), $t.id, $t.title, $t.attempt, $t.qa_provider, $c)
        if ($t.verify -eq 'LIVE') {
            Add-Text $BoardFile.Live ("`n## {0} | {1}  (병합 {2}, {3})`n- [ ] K 클라이언트 실기 확인 - 체크리스트: archive\{0}\attempt-{4}\review-*.md 의 '실기 체크리스트'`n" -f $t.id, $t.title, $c, (Get-Date -Format 'yyyy-MM-dd'), $t.attempt)
        }
        $t.merge_step = 3; Save-State
    }
    [void]$State.done.Add($t.id)
    if ($t.verify -eq 'LIVE') { [void]$State.live_pending.Add($t.id) }
    if ($t.tests) { $State.baseline_tests = [ordered]@{ total = $t.tests.total; skipped = $t.tests.skipped } }
    Invoke-Git -A @('branch', '-D', $t.branch) -AllowFail | Out-Null
    $State.counters.consecutive_blocked = 0
    Log "완료: $($t.id) $($t.title) -> $Main ($tag)"
    Emit 'task_done' @{ task = $t.id; attempt = $t.attempt; provider = $t.qa_provider }
    if (Cfg 'NotifyOnPass' $false) { Notify 'PASS' "$($t.id) $($t.title)" }
    $State.task = $null
    Set-Phase 'SELECT'; return 'CONTINUE'
}

function Add-BlockedEntry([string]$Id, [string]$Title, [string]$Reason, $Branch, $Patch) {
    $review = ''
    if ($State.task -and $State.task.id -eq $Id) { $review = (@((Read-Text $BoardFile.Review) -split "`r?`n" | Select-Object -First 25) -join "`n    ") }
    $e = "`n## $Id | $Title`n- 시각: $(Get-Date -Format 'yyyy-MM-dd HH:mm')`n- 사유: $Reason`n"
    if ($Branch) { $e += "- 보관 브랜치: ``$Branch`` (master 에는 들어가지 않음)`n" }
    if ($Patch) { $e += "- 패치: ``$Patch```n" }
    if ($review) { $e += "- 마지막 판정 (앞부분):`n    $review`n" }
    Add-Text $BoardFile.Blocked $e
    Emit 'blocked' @{ task = $Id; reason = $Reason }
}
function Step-Block {
    $t = $State.task
    $branch = $null; $patch = $null
    if (Test-Ref "refs/heads/$($t.branch)") {
        if ((Current-Branch) -eq $t.branch -and (Test-Dirty)) { Git @('add', '-A') | Out-Null; Git-Commit "wip $($t.id) (blocked, 남은 변경 보관)`n" }
        $ad = Join-Path $Dirs.Archive $t.id
        if (-not (Test-Path -LiteralPath $ad)) { New-Item -ItemType Directory -Force -Path $ad | Out-Null }
        $patch = Join-Path $ad 'final.patch'
        Invoke-Git -A @('diff', $t.base, $t.branch, "--output=$patch") -AllowFail | Out-Null
        Git @('checkout', '-q', '-f', $Main) | Out-Null; Git @('clean', '-fdq') | Out-Null
        $branch = "blocked/$($t.id)"
        if (Test-Ref "refs/heads/$branch") { $branch = "$branch-$(Get-Date -Format 'yyyyMMddHHmmss')" }
        Git @('branch', '-m', $t.branch, $branch) | Out-Null
    } else {
        Git @('checkout', '-q', '-f', $Main) | Out-Null; Git @('clean', '-fdq') | Out-Null
    }
    if (-not ($State.blocked -contains $t.id)) {
        Add-BlockedEntry $t.id $t.title $t.block_reason $branch $patch
        [void]$State.blocked.Add($t.id)
    }
    Log "차단: $($t.id) - $($t.block_reason)" 'WARN'
    Notify 'BLOCKED' "$($t.id) $($t.title): $($t.block_reason)"
    if (-not $t.user_skip) { $State.counters.consecutive_blocked = [int]$State.counters.consecutive_blocked + 1 }
    $State.task = $null
    Set-Phase 'SELECT'
    $max = [int](Cfg 'MaxConsecutiveBlocked' 3)
    if ([int]$State.counters.consecutive_blocked -ge $max) { Halt "연속 $max 개 태스크 BLOCKED - 빌드 환경·프롬프트·CLI 등 계통적 문제 의심 (board\BLOCKED.md 확인)" }
    return 'CONTINUE'
}

function Get-MaxKnownId {
    $ids = New-Object System.Collections.ArrayList
    foreach ($t in (Get-Queue)) { [void]$ids.Add($t.id) }
    foreach ($i in $State.done) { [void]$ids.Add($i) }
    foreach ($i in $State.blocked) { [void]$ids.Add($i) }
    $hf = Cfg 'HistoryFile' ''
    if ($hf) { foreach ($m in [regex]::Matches((Read-Text $hf), '(?m)^#{2,4}\s+(\d+\.\d+)\b')) { [void]$ids.Add($m.Groups[1].Value) } }
    $v = @($ids | Where-Object { $_ -match '^\d+(\.\d+)+$' } | ForEach-Object { [version]$_ } | Sort-Object)
    if ($v.Count -eq 0) { return [version]'1.0' }
    return $v[-1]
}
function Test-EvidencePath([string]$e) {
    $p = (($e -replace '\s*\(.*$', '') -replace '[`"'']', '').Trim()
    $p = ($p -split '\s+')[0]
    if (-not $p) { return $false }
    foreach ($r in @($Project, $Server)) { if (Test-Path -Path (Join-Path $r $p)) { return $true } }   # 와일드카드 허용
    return (Test-Path -Path $p)
}
function Step-Plan {
    $chain = Cfg 'QaChain'
    $prov = Get-ReadyProvider $chain
    if (-not $prov) { return (Wait-Chain $chain '계획 공급자 전부 쿨다운') }
    if (Test-Dirty) { Halt '계획 단계인데 서버 작업트리가 dirty - 확인 필요'; return 'CONTINUE' }
    if ((Current-Branch) -ne $Main) { Git @('checkout', '-q', $Main) | Out-Null }
    $max = Get-MaxKnownId
    $next = "{0}.{1}" -f $max.Major, ($max.Minor + 1)
    $batch = [int](Cfg 'PlanBatchSize' 10)
    Write-Plain $BoardFile.Proposal ''
    $v = @{ PROJECT = $Project; SERVER = $Server; BOARD = $Dirs.Board; RUN = $Dirs.Run; BATCH = $batch; NEXT_ID = $next; TURN_ID = (New-TurnId 'P') }
    $pf = Render-Prompt 'plan.md' $v 'plan_prompt.md'
    $headBefore = Git-Rev 'HEAD'
    $r = Run-Agent -Agent $prov -Role 'plan' -PromptFile $pf -WorkDir $Project -TimeoutMin (Timeout 'PlanMin' 40) -LogBase (Join-Path $Dirs.Archive "_plan\plan-$(Stamp)-$($prov.Name)")
    Restore-Branch $Main $headBefore
    if ($r.Kind -ne 'OK') { return 'CONTINUE' }
    Copy-Safe $BoardFile.Proposal (Join-Path $Dirs.Archive "_plan\proposal-$(Stamp)-$($prov.Name).md")
    $known = @{}
    foreach ($t in (Get-Queue)) { $known[$t.id] = 1 }
    foreach ($i in $State.done) { $known[$i] = 1 }
    foreach ($i in $State.blocked) { $known[$i] = 1 }
    $valid = New-Object System.Collections.ArrayList; $rejected = New-Object System.Collections.ArrayList
    $props = Read-TaskBlocks (Read-Text $BoardFile.Proposal)   # 변수에 받은 뒤 파이프 (함수 출력을 바로 파이프하면 목록이 통째로 1개 객체로 넘어감)
    foreach ($b in @($props | Select-Object -First $batch)) {
        $why = $null
        if ($known.ContainsKey($b.id)) { $why = '번호 중복' }
        elseif ([version]$b.id -le $max) { $why = "번호가 $max 이하" }
        elseif (@('AUTO', 'LIVE') -notcontains $b.verify) { $why = "verify=$($b.verify)" }
        elseif ([int]$b.accept -eq 0) { $why = 'accept 없음' }
        elseif (@($b.evidence | Where-Object { Test-EvidencePath $_ }).Count -eq 0) { $why = '존재하는 evidence 경로 없음' }
        if ($why) { [void]$rejected.Add("$($b.id) ($why)") } else { [void]$valid.Add($b); $known[$b.id] = 1 }
    }
    Log "계획 제안: 채택 $($valid.Count) / 기각 $($rejected.Count) $(if ($rejected.Count) { '- ' + ($rejected -join ', ') })"
    if ($valid.Count -eq 0) {
        $State.counters.plan_failures = [int]$State.counters.plan_failures + 1
        Set-Cooldown $prov.Name 'INVALID'
        if ([int]$State.counters.plan_failures -ge 2) { Halt '백로그 자동 생성이 2회 연속 실패 (유효한 태스크 0개) - board\QUEUE.md 에 직접 태스크를 넣고 resume' }
        else { Save-State }
        return 'CONTINUE'
    }
    $txt = "`n<!-- auto-plan $(NowS) by $($prov.Name): $($valid.Count)개 채택$(if ($rejected.Count) { ', 기각: ' + ($rejected -join ', ') }) -->`n`n" + ((@($valid | ForEach-Object { $_.spec })) -join "`n`n") + "`n"
    Add-Text $BoardFile.Queue $txt
    $State.counters.plan_failures = 0
    Emit 'planned' @{ count = $valid.Count; provider = $prov.Name; ids = @($valid | ForEach-Object { $_.id }) }
    if (Cfg 'PauseAfterPlanning' $false) { Write-Plain (Ctl 'PAUSE') "after planning $(NowS)"; Notify 'PLANNED' "새 태스크 $($valid.Count)개 - 검토 후 resume" }
    Set-Phase 'SELECT'; return 'CONTINUE'
}

# ═══════════════════════════════ 시작 처리 ═══════════════════════════════
$mutexName = 'EverPlanetEternalWatchdog-' + [Math]::Abs($Root.ToLowerInvariant().GetHashCode())
$Mutex = $null
foreach ($scope in 'Global', 'Local') { try { $Mutex = New-Object System.Threading.Mutex($false, "$scope\$mutexName"); break } catch { $Mutex = $null } }
$owned = $false
try { $owned = $Mutex.WaitOne(0) } catch [System.Threading.AbandonedMutexException] { $owned = $true }
if (-not $owned) { Write-Host '다른 watchdog 이 이미 실행 중 -> 종료'; exit 0 }

# 절전 진입 방지 (이 프로세스가 살아 있는 동안)
try {
    Add-Type -Namespace EverPlanet -Name Power -MemberDefinition '[DllImport("kernel32.dll")] public static extern uint SetThreadExecutionState(uint esFlags);' -ErrorAction Stop
    [void][EverPlanet.Power]::SetThreadExecutionState([uint32]2147483649)   # ES_CONTINUOUS(0x80000000) | ES_SYSTEM_REQUIRED(0x1)
} catch { Write-Host "절전 방지 설정 실패: $($_.Exception.Message)" }

Write-Plain (Join-Path $Dirs.State 'watchdog.pid') "$PID"
Clear-StaleGitLock
$State = Load-State
if (-not $State.Contains('running')) { $State.running = $null }
if ($State.running) { Log "이전 실행이 $($State.running.provider) [$($State.running.role)] 도중 끊김 (시작 $($State.running.since)) -> $($State.phase) 단계부터 재개" 'WARN'; $State.running = $null }
Log "watchdog 시작 (pid $PID, phase=$($State.phase), task=$(if ($State.task) { $State.task.id } else { '-' }), root=$Root)"
Emit 'start' @{ pid = $PID; phase = $State.phase }

# CLI 버전 기록: 장기 운전 중 버전이 바뀌면 출력 형식 변화로 오판할 수 있으므로 알림
foreach ($a in @(@($Cfg.Implementer) + @(Cfg 'QaChain'))) {
    if (-not (Test-Enabled $a) -or -not $a.ContainsKey('VersionArgs')) { continue }
    try {
        $vr = Invoke-Proc -Exe $a.Exe -ArgList $a.VersionArgs -WorkDir $Project -TimeoutMin (Timeout 'VersionMin' 2) -LogBase (Join-Path $Dirs.Run "version-$($a.Name)")
        $ver = (($vr.Out + ' ' + $vr.Err).Trim() -split "`r?`n")[0]
        $old = if ($State.versions.Contains($a.Name)) { $State.versions[$a.Name] } else { $null }
        if ($old -and $old -ne $ver) { Notify 'CLI 버전 변경' "$($a.Name): $old -> $ver (출력 형식 변화 여부 확인 권장)" }
        $State.versions[$a.Name] = $ver
    } catch { Log "$($a.Name) 버전 확인 실패: $($_.Exception.Message)" 'WARN' }
}
# 오래된 로그·대용량 출력 정리
$keep = (Get-Date).AddDays(-[int](Cfg 'RetentionDays' 45))
Get-ChildItem -LiteralPath $Dirs.Logs -Filter '*.log' -ErrorAction SilentlyContinue | Where-Object { $_.LastWriteTime -lt $keep } | Remove-Item -Force -ErrorAction SilentlyContinue
Get-ChildItem -LiteralPath $Dirs.Archive -Recurse -Filter '*.out.txt' -ErrorAction SilentlyContinue | Where-Object { $_.LastWriteTime -lt $keep } | Remove-Item -Force -ErrorAction SilentlyContinue
Save-State

# ═══════════════════════════════ 메인 루프 ═══════════════════════════════
$Steps = @{
    SELECT = { Step-Select }; PREP = { Step-Prep }; BRIEF = { Step-Brief }; IMPLEMENT = { Step-Implement }; GATE = { Step-Gate }
    QA = { Step-QA }; FAILED = { Step-Failed }; MERGE = { Step-Merge }; BLOCK = { Step-Block }; PLAN = { Step-Plan }
}
$netWait = 15; $stepCount = 0; $pausedLogged = $false   # 주의: PowerShell 변수는 대소문자 무시 ($Steps 와 다른 이름 사용)
while ($true) {
    try {
        Handle-Control
        if (Test-Path -LiteralPath (Ctl 'PAUSE')) {
            if (-not $pausedLogged) { Log '일시정지 중 (control\PAUSE) - ep-ctl.ps1 resume 으로 재개'; $pausedLogged = $true }
            Start-Sleep -Seconds 10; continue
        }
        $pausedLogged = $false
        if ($State.phase -eq 'HALTED') {
            if ($ExitOnHalt) { break }
            Start-Sleep -Seconds 15; continue
        }
        $maxInfra = [int](Cfg 'MaxConsecutiveInfraErrors' 6)
        if ([int]$State.counters.consecutive_infra -ge $maxInfra) { Halt "연속 인프라 오류 $maxInfra 회 (logs\ 와 archive\ 의 *.err.txt 확인)"; continue }
        if (-not (Test-Online)) {
            $netWait = [int][Math]::Min(900, [Math]::Max(30, $netWait * 2))
            Wait-Interruptible $netWait '네트워크 끊김'; continue
        }
        $netWait = 15
        if (-not $Steps.ContainsKey($State.phase)) { Halt "알 수 없는 phase '$($State.phase)'"; continue }
        $res = @(& $Steps[$State.phase]) | Select-Object -Last 1
        if ($res -is [hashtable] -and $res.ContainsKey('Wait')) { Wait-Interruptible $res.Wait $res.Why }
    } catch {
        $State.counters.consecutive_infra = [int]$State.counters.consecutive_infra + 1
        Log "단계 $($State.phase) 예외: $($_.Exception.Message) @ $($_.InvocationInfo.ScriptLineNumber)행" 'ERROR'
        try { Save-State } catch { }
        Wait-Interruptible 60 ''
    }
    $stepCount++
    if ($MaxSteps -gt 0 -and $stepCount -ge $MaxSteps) { break }
}
Log 'watchdog 종료'
try { $Mutex.ReleaseMutex() } catch { }
