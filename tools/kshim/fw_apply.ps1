# fw_apply.ps1 - EverPlanet KShim experiment: outbound block rules (run in an ADMIN PowerShell)
#
# - Adds NEW named rules only (DisplayName prefix "EverPlanet-KShim-Block-", Group "EverPlanet-KShim").
# - Existing Windows Firewall rules are not touched.
# - Applies ONLY to executables under F:\dev\EverPlanet_KShim (never F:\dev\EverPlanet).
# - Blocks every remote IPv4 except 127.0.0.0/8 and every remote IPv6 except ::1.
#   Block rules take precedence over allow rules, so this holds even if an allow rule exists.
# - Remove with fw_remove.ps1 (deletes exactly these rule names).
$ErrorActionPreference = 'Stop'
$root  = 'F:\dev\EverPlanet_KShim'
$group = 'EverPlanet-KShim'
$programs = [ordered]@{
    'GameClient' = "$root\GameClient.exe"
    'HSUpdate'   = "$root\HShield\HSUpdate.exe"
    'ahnrpt'     = "$root\HShield\ahnrpt.exe"
    'hslogmgr'   = "$root\HShield\hslogmgr.exe"
    'autoup'     = "$root\HShield\Update\autoup.exe"
}
$remote = @(
    '0.0.0.0-126.255.255.255',
    '128.0.0.0-255.255.255.255',
    '::',
    '::2-ffff:ffff:ffff:ffff:ffff:ffff:ffff:ffff'
)
foreach ($k in $programs.Keys) {
    $path = $programs[$k]
    if (-not $path.StartsWith("$root\", 'OrdinalIgnoreCase')) { throw "refusing path outside $root : $path" }
    if (-not (Test-Path $path)) { Write-Warning "missing (rule still created): $path" }
    $name = "EverPlanet-KShim-Block-$k"
    if (Get-NetFirewallRule -DisplayName $name -ErrorAction SilentlyContinue) {
        Write-Host "exists, skipped: $name"; continue
    }
    New-NetFirewallRule -DisplayName $name -Group $group -Direction Outbound -Action Block `
        -Program $path -Protocol Any -RemoteAddress $remote -Profile Any -Enabled True `
        -Description "EverPlanet KShim experiment: block non-loopback outbound for $path" | Out-Null
    Write-Host "created: $name -> $path"
}
Get-NetFirewallRule -Group $group | Select-Object DisplayName, Enabled, Direction, Action |
    Format-Table -AutoSize
