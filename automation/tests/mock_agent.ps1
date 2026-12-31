param([string]$Role, [string]$PromptFile, [string]$Name, [string]$Server)
$ErrorActionPreference = 'Stop'
$U = New-Object System.Text.UTF8Encoding($false)
$txt = [IO.File]::ReadAllText($PromptFile, [Text.Encoding]::UTF8)
$hdr = [regex]::Match($txt, '<!-- pipeline (.*?) -->').Groups[1].Value
$kv = @{}; foreach ($m in [regex]::Matches($hdr, '(\w+)=(\S+)')) { $kv[$m.Groups[1].Value] = $m.Groups[2].Value }
$board = $kv['board']
$mock = Join-Path (Split-Path $board -Parent) 'mock'
$title = [regex]::Match($txt, "태스크: ``[^``]+`` - ([^\r\n]+)").Groups[1].Value
function W($p, $t) { [IO.File]::WriteAllText($p, $t, $U) }

$qf = Join-Path $mock "quota_$Name"
if (Test-Path $qf) {
    Remove-Item $qf
    $epoch = [DateTimeOffset]::UtcNow.AddSeconds(20).ToUnixTimeSeconds()
    Write-Output ('{"type":"result","is_error":true,"result":"Claude AI usage limit reached|' + $epoch + '"}')
    exit 1
}
$sf = Join-Path $mock "slow_$Name"
if (Test-Path $sf) { $sec = [int](Get-Content $sf); Remove-Item $sf; Start-Sleep -Seconds $sec }

switch ($Role) {
    'implement' {
        Add-Content -Path (Join-Path $Server 'src\Feature.txt') -Value "task $($kv.task) turn $($kv.turn)"
        if ($title -match 'CHEAT') { Add-Content -Path (Join-Path $Server 'src\test\FooTest.java') -Value '@Disabled class Skipped {}' }
        $res = if ($title -match 'CANNOT') { 'CANNOT' } else { 'DONE' }
        W (Join-Path $board 'WORK.md') "RESULT: $res`nTASK: $($kv.task)`nTURN: $($kv.turn)`nSUMMARY: mock change for $($kv.task)`n`n## 변경 내용`n- Feature.txt 수정 ($title)`n"
        Write-Output '{"type":"result","subtype":"success","is_error":false,"result":"done"}'
    }
    'qa' {
        Add-Content -Path (Join-Path $Server 'src\Feature.txt') -Value 'QA TAMPER'   # 되돌려져야 함
        W (Join-Path $Server 'src\qa_junk.txt') 'junk'
        $a = [int]$kv.attempt
        $v = 'PASS'
        if ($title -match 'FAILX') { $v = 'FAIL' } elseif ($title -match 'FAIL1' -and $a -eq 1) { $v = 'FAIL' }
        $bad = Join-Path $mock 'badfmt_once'
        if (Test-Path $bad) { Remove-Item $bad; W (Join-Path $board 'REVIEW.md') "PASS 입니다 (형식 위반)`n"; Write-Output '{"response":"ok"}'; exit 0 }
        W (Join-Path $board 'REVIEW.md') "STATUS: $v task=$($kv.task) turn=$($kv.turn)`n`n## 판정 근거`n- mock $Name`n`n## 지적 사항`n1. src/Feature.txt:1 / mock 지적`n"
        Write-Output '{"response":"ok"}'
    }
    'plan' {
        $marker = Join-Path $mock 'plan_done'
        if (Test-Path $marker) { W (Join-Path $board 'PLAN_PROPOSAL.md') "제안할 것이 없습니다`n"; Write-Output '{"response":"none"}'; exit 0 }
        W $marker '1'
        $n = [version]$kv.next
        $n2 = "{0}.{1}" -f $n.Major, ($n.Minor + 1); $n3 = "{0}.{1}" -f $n.Major, ($n.Minor + 2)
        W (Join-Path $board 'PLAN_PROPOSAL.md') "## $($kv.next) | planned A`n- deps: -`n- verify: AUTO`n- evidence: analysis/net.md`n- accept:`n  - a`n`n## $n2 | planned B`n- deps: $($kv.next)`n- verify: LIVE`n- evidence: README.md (sec 1)`n- accept:`n  - b`n`n## $n3 | planned bad evidence`n- deps: -`n- verify: AUTO`n- evidence: nope/missing.md`n- accept:`n  - c`n"
        Write-Output '{"response":"planned"}'
    }
    'brief' {
        W $kv.brief "## 관련 서버 코드`n- mock brief by $Name for $($kv.task)`n"
        Write-Output '{"response":"brief"}'
    }
}
exit 0
