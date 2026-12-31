# fw_status.ps1 - show the EverPlanet KShim rules with their program / address filters (no admin needed to read)
Get-NetFirewallRule -Group 'EverPlanet-KShim' -ErrorAction SilentlyContinue | ForEach-Object {
    $app  = $_ | Get-NetFirewallApplicationFilter
    $addr = $_ | Get-NetFirewallAddressFilter
    [pscustomobject]@{
        Name    = $_.DisplayName
        Enabled = $_.Enabled
        Dir     = $_.Direction
        Action  = $_.Action
        Program = $app.Program
        Remote  = ($addr.RemoteAddress -join ',')
    }
} | Format-List
