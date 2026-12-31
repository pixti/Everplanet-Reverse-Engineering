# netwatch.ps1 - observation only. Logs, every -IntervalMs:
#   - every TCP connection (any process) whose remote is not 0.0.0.0/::  (loopback included, marked)
#   - every process start / exit (name, pid, parent, path, command line) system-wide
#   - UDP endpoints owned by tracked processes (experiment tree + Nexon/HShield names)
# Tracked = descendants of a process whose path is under -Root, plus names matching -Watch.
# Output: tab-separated lines to -Out (and a summary at the end). Does not change anything.
param(
    [int]$Seconds = 120,
    [int]$IntervalMs = 250,
    [string]$Root = 'F:\dev\EverPlanet_KShim',
    [string]$Watch = 'GameClient|nmco|NMService|Nexon|NGM|HSUpdate|ahnrpt|hslogmgr|autoup|EhSvc|AhnLab|V3',
    [string]$Out = ("F:\dev\EverPlanet\analysis\kshim\netwatch-{0:yyyyMMdd-HHmmss}.log" -f (Get-Date))
)
New-Item -ItemType Directory -Force (Split-Path $Out) | Out-Null
function Log($s) { $line = "{0:HH:mm:ss.fff}`t{1}" -f (Get-Date), $s; Add-Content -Path $Out -Value $line -Encoding UTF8; Write-Host $line }
function Snap { $h = @{}; Get-CimInstance Win32_Process | ForEach-Object { $h[[int]$_.ProcessId] = $_ }; $h }
function Desc($p) { if ($p) { "{0}({1}) parent={2} path={3}" -f $p.Name, $p.ProcessId, $p.ParentProcessId, $p.ExecutablePath } else { '?' } }

Log "netwatch start seconds=$Seconds root=$Root watch=$Watch"
$procs = Snap
$tracked = @{}
function Update-Tracked {
    foreach ($p in $procs.Values) {
        $pid_ = [int]$p.ProcessId
        if ($tracked.ContainsKey($pid_)) { continue }
        $inRoot = $p.ExecutablePath -and $p.ExecutablePath.StartsWith("$Root\", 'OrdinalIgnoreCase')
        $child  = $tracked.ContainsKey([int]$p.ParentProcessId)
        $named  = $p.Name -match $Watch
        if ($inRoot -or $child -or $named) {
            $why = @(); if ($inRoot) { $why += 'root' }; if ($child) { $why += 'child' }; if ($named) { $why += 'name' }
            $tracked[$pid_] = ($why -join '+')
            Log ("TRACK`t{0}`t{1}" -f ($why -join '+'), (Desc $p))
        }
    }
}
foreach ($p in $procs.Values) { if ($p.Name -match $Watch) { Log ("EXISTING`t" + (Desc $p)) } }
Update-Tracked
$seenConn = @{}; $seenUdp = @{}
$end = (Get-Date).AddSeconds($Seconds)
while ((Get-Date) -lt $end) {
    $now = Snap
    foreach ($k in $now.Keys) { if (-not $procs.ContainsKey($k)) { Log ("PSTART`t" + (Desc $now[$k]) + "`tcmd=" + $now[$k].CommandLine) } }
    foreach ($k in $procs.Keys) { if (-not $now.ContainsKey($k)) { Log ("PEXIT`t" + (Desc $procs[$k])) } }
    $procs = $now
    Update-Tracked
    foreach ($c in Get-NetTCPConnection -ErrorAction SilentlyContinue) {
        if ($c.State -eq 'Listen' -or $c.RemoteAddress -in '0.0.0.0', '::') { continue }
        $pid_ = [int]$c.OwningProcess
        $key = "$pid_|$($c.LocalPort)|$($c.RemoteAddress)|$($c.RemotePort)|$($c.State)"
        if ($seenConn.ContainsKey($key)) { continue }
        $seenConn[$key] = 1
        $loop = $c.RemoteAddress -like '127.*' -or $c.RemoteAddress -eq '::1'
        $isTracked = $tracked.ContainsKey($pid_)
        if (-not $isTracked) { continue }   # only experiment tree / children / Nexon-HShield names (new processes are still logged via PSTART)
        $tag = if ($loop) { 'LOOPBACK' } else { 'EXTERNAL' }
        Log ("TCP`t{0}`t{1}`t{2}:{3} -> {4}:{5}`t{6}`t{7}" -f $tag, ('tracked:' + $tracked[$pid_]),
             $c.LocalAddress, $c.LocalPort, $c.RemoteAddress, $c.RemotePort, $c.State, (Desc $procs[$pid_]))
    }
    foreach ($u in Get-NetUDPEndpoint -ErrorAction SilentlyContinue) {
        $pid_ = [int]$u.OwningProcess
        if (-not $tracked.ContainsKey($pid_)) { continue }
        $key = "$pid_|$($u.LocalAddress)|$($u.LocalPort)"
        if ($seenUdp.ContainsKey($key)) { continue }
        $seenUdp[$key] = 1
        Log ("UDP`tlocal {0}:{1}`t{2}" -f $u.LocalAddress, $u.LocalPort, (Desc $procs[$pid_]))
    }
    Start-Sleep -Milliseconds $IntervalMs
}
Log "netwatch end"
$ext = Select-String -Path $Out -Pattern "`tEXTERNAL`t" | ForEach-Object { $_.Line }
Log ("SUMMARY external TCP lines = {0}" -f @($ext).Count)
