# fw_remove.ps1 - remove ONLY the EverPlanet KShim experiment rules (run in an ADMIN PowerShell)
$names = 'GameClient','HSUpdate','ahnrpt','hslogmgr','autoup' | ForEach-Object { "EverPlanet-KShim-Block-$_" }
foreach ($n in $names) {
    $r = Get-NetFirewallRule -DisplayName $n -ErrorAction SilentlyContinue
    if ($r) { $r | Remove-NetFirewallRule; Write-Host "removed: $n" } else { Write-Host "not present: $n" }
}
