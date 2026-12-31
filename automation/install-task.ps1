#requires -Version 5.1
<#
.SYNOPSIS
  작업 스케줄러에 watchdog 등록:  .\install-task.ps1   /  해제:  .\install-task.ps1 -Uninstall
  - 로그온 시 시작 + 5분마다 "살아 있는지" 재시작 시도 (이미 실행 중이면 watchdog 이 mutex 로 즉시 종료하므로 중복 실행 없음)
  - 사용자 로그온 상태에서만 실행 (claude / agy / gemini 로그인 정보가 사용자 프로필에 있으므로).
    재부팅 후 자동 재개하려면 Windows 자동 로그인(netplwiz)을 켜 둘 것.
#>
param([string]$TaskName = 'EverPlanetWatchdog', [switch]$Uninstall)
$ErrorActionPreference = 'Stop'
if ($Uninstall) {
    Unregister-ScheduledTask -TaskName $TaskName -Confirm:$false
    "작업 '$TaskName' 해제됨"; return
}
$script = Join-Path $PSScriptRoot 'eternal_watchdog.ps1'
$user = "$env:USERDOMAIN\$env:USERNAME"
$action = New-ScheduledTaskAction -Execute 'powershell.exe' -Argument "-NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File `"$script`"" -WorkingDirectory $PSScriptRoot
$atLogon = New-ScheduledTaskTrigger -AtLogOn -User $user
$every5 = New-ScheduledTaskTrigger -Once -At (Get-Date).AddMinutes(2) -RepetitionInterval (New-TimeSpan -Minutes 5)   # 기간 생략 = 무기한 반복
$settings = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -StartWhenAvailable `
    -MultipleInstances IgnoreNew -ExecutionTimeLimit ([TimeSpan]::Zero) -RestartCount 999 -RestartInterval (New-TimeSpan -Minutes 1)
$principal = New-ScheduledTaskPrincipal -UserId $user -LogonType Interactive -RunLevel Limited
Register-ScheduledTask -TaskName $TaskName -Action $action -Trigger @($atLogon, $every5) -Settings $settings -Principal $principal `
    -Description 'EverPlanet 무인 구현/QA 파이프라인 (automation\eternal_watchdog.ps1)' -Force | Out-Null
"작업 '$TaskName' 등록됨. 확인: taskschd.msc -> 작업 스케줄러 라이브러리 -> $TaskName (트리거의 반복 기간이 '무기한'인지 확인)"
