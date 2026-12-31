#requires -Version 5.1
<#
.SYNOPSIS
  eternal_watchdog 상태머신 자가 시험 (실제 AI·실제 저장소를 쓰지 않음):  .\tests\selftest.ps1
  %TEMP%\everplanet-selftest 에 가짜 서버 저장소와 가짜 에이전트(mock_agent.ps1)를 만들어 다음을 확인한다:
   할당량 소진 -> 쿨다운 + 미리 브리프 / QA 판정 형식 오류 -> 다음 공급자 / FAIL 후 재시도 PASS / 3진 아웃 -> blocked 브랜치 보관 /
   선행 차단 연쇄 / @Disabled 추가 -> 게이트 FAIL / CANNOT / 연속 BLOCKED -> HALT / resume / 백로그 자동 생성 + 증거 경로 검증 /
   구현 턴 도중 강제 종료 -> 재시작 후 재개 / QA 의 저장소 변조가 master 에 들어가지 않음 / 작업 기록 삽입 / 계획 고갈 -> HALT
  watchdog 를 고친 뒤에는 이걸 다시 돌려 볼 것 (약 2분).
#>
$ErrorActionPreference = 'Stop'
$Here = $PSScriptRoot
$WD   = Join-Path (Split-Path $Here -Parent) 'eternal_watchdog.ps1'
$CTL  = Join-Path (Split-Path $Here -Parent) 'ep-ctl.ps1'
$Mock = Join-Path $Here 'mock_agent.ps1'
$T    = Join-Path $env:TEMP 'everplanet-selftest'
$U    = New-Object System.Text.UTF8Encoding($false)
$fails = New-Object System.Collections.ArrayList
function Say($m) { Write-Output "=== $m" }
function Check([bool]$ok, [string]$what) { if ($ok) { Write-Output "  ok   $what" } else { Write-Output "  FAIL $what"; [void]$fails.Add($what) } }
function W($p, $t) { [void][IO.Directory]::CreateDirectory((Split-Path $p -Parent)); [IO.File]::WriteAllText($p, $t, $U) }
function G { $ErrorActionPreference = 'Continue'; $o = & git.exe -C "$T\server" @args 2>$null; return $o }

if (Test-Path $T) { & cmd.exe /c rmdir /s /q "$T" }
W "$T\project\README.md" "# README`n"
W "$T\project\analysis\net.md" "x`n"
W "$T\project\docs\java-server\WORK.md" "# WORK`n`n## 4. 기록`n`n### 9.0 old entry`n`n## 5. 테스트 구성`n`nend`n"
W "$T\server\src\Feature.txt" "base`n"
W "$T\server\src\test\FooTest.java" "class FooTest {}`n"
[void][IO.Directory]::CreateDirectory("$T\auto\mock")
$null = G init -q -b master; $null = G add -A; $null = G -c user.name=t -c user.email=t@t commit -qm init

$task = { param($id, $title, $deps, $verify) "## $id | $title`n- deps: $deps`n- verify: $verify`n- evidence: README.md`n- accept:`n  - x`n`n" }
W "$T\auto\board\QUEUE.md" ("# test queue`n<!--`n## 1.1 | commented out`n-->`n`n" + (& $task '9.1' 'normal task' '-' 'AUTO') + (& $task '9.2' 'FAIL1 retry once' '9.1' 'LIVE') +
    (& $task '9.3' 'FAILX always fails' '-' 'AUTO') + (& $task '9.4' 'depends on blocked' '9.3' 'AUTO') + (& $task '9.5' 'CHEAT adds disabled' '-' 'AUTO') + (& $task '9.6' 'CANNOT task' '-' 'AUTO'))

$ps = "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe"
function AgentCfg($name) { "@{ Name = '$name'; Exe = '$ps'; Args = @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', '$Mock', '-Role', '{ROLE}', '-PromptFile', '{PROMPTFILE}', '-Name', '$name', '-Server', '{SERVER}') }" }
$cf = "$T\config.psd1"
$cfg = "@{`n ProjectRoot = '$T\project'; ServerRoot = '$T\server'; AutomationRoot = '$T\auto'; MainBranch = 'master'`n" +
       " HistoryFile = '$T\project\docs\java-server\WORK.md'; HistoryInsertBefore = '^## 5\. '`n" +
       " MaxAttempts = 3; MaxConsecutiveBlocked = 3; MaxConsecutiveInfraErrors = 6; PlanBatchSize = 10; PauseAfterPlanning = `$false`n" +
       " UseBriefs = `$true; BriefLookahead = 2; RetentionDays = 45; QuotaResetMarginMin = 0`n" +
       " Timeouts = @{ ImplementMin = 2; QaMin = 2; PlanMin = 2; BriefMin = 2; GateMin = 2 }`n" +
       " GateCommand = 'exit 0'; ProtectedPaths = @('src/test/resources/golden/'); ForbiddenTestPatterns = @('@Disabled', '@Ignore\b')`n" +
       " Implementer = $(AgentCfg 'claude')`n QaChain = @( $(AgentCfg 'agy'), $(AgentCfg 'gemini-cli') )`n}`n"
[IO.File]::WriteAllText($cf, $cfg, (New-Object System.Text.UTF8Encoding($true)))

function StartWd { Start-Process $ps -ArgumentList "-NoProfile -ExecutionPolicy Bypass -File `"$WD`" -ConfigPath `"$cf`" -ExitOnHalt" -PassThru -WindowStyle Hidden }
function St { Get-Content "$T\auto\state\state.json" -Raw -Encoding UTF8 | ConvertFrom-Json }
function ClearCooldowns { $s = St; $s.providers.PSObject.Properties | ForEach-Object { $_.Value.cooldown_until = $null }; W "$T\auto\state\state.json" ($s | ConvertTo-Json -Depth 12) }

Say '1단계: 9.1 ~ 9.6'
W "$T\auto\mock\quota_claude" '1'; W "$T\auto\mock\badfmt_once" '1'
$p = StartWd; [void]$p.WaitForExit(300000)
$s = St
Check ($s.phase -eq 'HALTED') "연속 BLOCKED 3회 -> HALT ($($s.phase))"
Check ((@($s.done) -join ',') -eq '9.1,9.2') "완료 = 9.1,9.2 ($(@($s.done) -join ','))"
Check ((@($s.blocked) -join ',') -eq '9.3,9.4,9.5,9.6') "차단 = 9.3,9.4,9.5,9.6 ($(@($s.blocked) -join ','))"
Check ([bool]($s.providers.agy.last -like 'INVALID*')) 'QA 판정 형식 오류 -> 해당 공급자 쿨다운'
Check (Test-Path "$T\auto\board\briefs\9.2.md") 'Claude 쿨다운 중 다음 태스크 브리프 선작업'

Say '2단계: resume -> 백로그 자동 생성 -> 구현 턴 도중 강제 종료'
ClearCooldowns
& $CTL resume -ConfigPath $cf | Out-Null
W "$T\auto\mock\slow_claude" '30'
$p = StartWd
$deadline = (Get-Date).AddSeconds(120)
do { Start-Sleep 2; $s = St } until (($s.PSObject.Properties['running'] -and $s.running -and $s.running.role -eq 'implement') -or (Get-Date) -gt $deadline)
Start-Sleep 6
& taskkill.exe /PID $p.Id /T /F | Out-Null
Start-Sleep 2
Check ($s.task.id -eq '9.7') "자동 생성된 9.7 구현 중 종료 ($($s.task.id))"

Say '3단계: 재시작 -> 이어서 진행 -> 계획 고갈 HALT'
$p = StartWd; [void]$p.WaitForExit(300000)
$s = St
Check ((@($s.done) -join ',') -eq '9.1,9.2,9.7,9.8') "재시작 후 완료 = 9.1,9.2,9.7,9.8 ($(@($s.done) -join ','))"
Check ([bool]($s.halt_reason -like '백로그*')) "계획 고갈 -> HALT ($($s.halt_reason))"
$feature = (G show master:src/Feature.txt) -join "`n"
Check (-not ($feature -match 'QA TAMPER')) 'QA 의 저장소 변조가 master 에 없음'
Check (-not ((G ls-tree -r master --name-only) -contains 'src/qa_junk.txt')) 'QA 가 만든 파일이 master 에 없음'
Check (((G tag) -join ',') -eq 'task/9.1,task/9.2,task/9.7,task/9.8') "태그 = $((G tag) -join ',')"
Check (((G branch --list 'blocked/*') | ForEach-Object { $_.Trim() }) -join ',' -eq 'blocked/9.3,blocked/9.5,blocked/9.6') '실패 작업은 blocked/* 브랜치에 보관'
$hist = [IO.File]::ReadAllText("$T\project\docs\java-server\WORK.md", [Text.Encoding]::UTF8)
Check ($hist.IndexOf('### 9.7') -gt 0 -and $hist.IndexOf('### 9.7') -lt $hist.IndexOf('## 5.')) '작업 기록이 §5 앞에 삽입됨'
Check ([bool]((Get-Content "$T\auto\board\QUEUE.md" -Raw -Encoding UTF8) -match '기각: 9\.9')) '증거 경로가 없는 제안(9.9) 기각'
$log = (Get-ChildItem "$T\auto\logs\*.log" | Select-Object -Last 1).FullName
Check ([bool](Select-String -Path $log -Pattern '도중 끊김' -Quiet)) '강제 종료 후 재시작 시 중단 감지'
Check (-not (Select-String -Path $log -Pattern '예외' -Quiet)) '단계 예외 없음'

Write-Output ''
if ($fails.Count) { Write-Output "SELFTEST FAIL ($($fails.Count)): $($fails -join ' / ')"; Write-Output "로그: $log"; exit 1 }
Write-Output 'SELFTEST PASS'
