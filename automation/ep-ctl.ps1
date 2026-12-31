#requires -Version 5.1
<#
.SYNOPSIS
  eternal_watchdog 제어:  .\ep-ctl.ps1 status | pause | resume | stop | skip | log [-Lines 60] | events [-Lines 30]
    pause  : 지금 돌고 있는 턴이 끝나면 멈춤 (작업 손실 없음)
    stop   : 실행 중인 에이전트를 즉시 종료하고 멈춤 (그 턴의 미완성 변경은 남아 있고, 재개 시 이어서 함)
    resume : 일시정지 해제 / HALT 해제 (멈췄던 단계부터 재개)
    skip   : 현재 태스크를 BLOCKED 로 넘기고 다음 태스크로 (작업은 blocked/<id> 브랜치에 보관)
#>
param(
    [Parameter(Position = 0)][ValidateSet('status', 'pause', 'resume', 'stop', 'skip', 'log', 'events')][string]$Cmd = 'status',
    [string]$ConfigPath = (Join-Path $PSScriptRoot 'config.psd1'),
    [int]$Lines = 40
)
$ErrorActionPreference = 'Stop'
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch { }
$Cfg = Import-PowerShellDataFile -Path $ConfigPath
$Root = if ($Cfg.AutomationRoot) { $Cfg.AutomationRoot } else { $PSScriptRoot }
$Control = Join-Path $Root 'control'
if (-not (Test-Path $Control)) { New-Item -ItemType Directory -Force $Control | Out-Null }
function Touch([string]$n) { [System.IO.File]::WriteAllText((Join-Path $Control $n), (Get-Date).ToString('s')) }

switch ($Cmd) {
    'pause'  { Touch 'PAUSE'; '일시정지 요청됨: 현재 턴이 끝나면 멈춥니다.' }
    'stop'   { Touch 'PAUSE'; Touch 'STOP'; '즉시 중단 요청됨: 실행 중인 에이전트를 종료하고 멈춥니다 (5초 이내).' }
    'resume' { Touch 'RESUME'; '재개 요청됨.' }
    'skip'   { Touch 'SKIP'; '현재 태스크 건너뛰기 요청됨 (일시정지 상태라면 resume 도 필요).' }
    'log' {
        $f = Get-ChildItem (Join-Path $Root 'logs') -Filter 'watchdog-*.log' -ErrorAction SilentlyContinue | Sort-Object Name | Select-Object -Last 1
        if ($f) { Get-Content $f.FullName -Tail $Lines -Encoding UTF8 } else { '로그 없음' }
    }
    'events' {
        $f = Join-Path $Root 'state\events.jsonl'
        if (Test-Path $f) { Get-Content $f -Tail $Lines -Encoding UTF8 } else { '이벤트 없음' }
    }
    'status' {
        $sf = Join-Path $Root 'state\state.json'
        if (-not (Test-Path $sf)) { '상태 파일 없음 (아직 실행된 적 없음)'; return }
        $s = Get-Content $sf -Raw -Encoding UTF8 | ConvertFrom-Json
        $pidFile = Join-Path $Root 'state\watchdog.pid'
        $alive = $false
        if (Test-Path $pidFile) {
            $wpid = [int](Get-Content $pidFile -Raw).Trim()
            $pr = Get-Process -Id $wpid -ErrorAction SilentlyContinue
            $alive = [bool]($pr -and $pr.ProcessName -match 'powershell|pwsh')
        }
        $flags = @('PAUSE', 'STOP', 'RESUME', 'SKIP' | Where-Object { Test-Path (Join-Path $Control $_) })
        "watchdog : $(if ($alive) { "실행 중 (pid $wpid)" } else { '실행 중 아님' })$(if ($flags) { '   제어파일: ' + ($flags -join ',') })"
        "phase    : $($s.phase)    (갱신 $($s.updated))"
        if ($s.halt_reason) { "HALT     : $($s.halt_reason)   (멈춘 단계: $($s.halted_from))" }
        if ($s.task) { "task     : $($s.task.id) $($s.task.title)  [시도 $($s.task.attempt)/$($Cfg.MaxAttempts), FAIL $($s.task.fails), verify=$($s.task.verify)]" }
        if ($s.PSObject.Properties['running'] -and $s.running) { "running  : $($s.running.provider) [$($s.running.role)] since $($s.running.since)" }
        if ($s.waiting) { "waiting  : $($s.waiting.until) 까지 - $($s.waiting.why)" }
        "done     : $(@($s.done).Count)개 (실기 대기 $(@($s.live_pending).Count)) / blocked: $(@($s.blocked).Count)개$(if (@($s.blocked).Count) { ' - 최근 ' + ((@($s.blocked) | Select-Object -Last 5) -join ', ') })"
        "counters : 연속BLOCKED=$($s.counters.consecutive_blocked) 연속인프라오류=$($s.counters.consecutive_infra) 계획실패=$($s.counters.plan_failures)"
        if ($s.baseline_tests) { "tests    : 기준 $($s.baseline_tests.total)개 (skipped $($s.baseline_tests.skipped))" }
        'providers:'
        foreach ($p in $s.providers.PSObject.Properties) {
            $v = $p.Value
            $cd = if ($v.cooldown_until -and ([datetime]$v.cooldown_until) -gt (Get-Date)) { "쿨다운 ~ $($v.cooldown_until)" } else { '사용 가능' }
            "  {0,-16} {1,-28} ok={2} fail={3}  last={4}" -f $p.Name, $cd, $v.ok, $v.fail, $v.last
        }
    }
}
