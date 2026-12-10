@echo off
setlocal
set "CORPGUIDE_WIFI_SCRIPT=%~dp0start-wifi.ps1"
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File "%CORPGUIDE_WIFI_SCRIPT%" %*
set "CORPGUIDE_STATUS=%ERRORLEVEL%"
if "%CORPGUIDE_STATUS%"=="0" exit /b 0
powershell.exe -NoProfile -Command ^
    "$path = $env:CORPGUIDE_WIFI_SCRIPT; " ^
    "$zone = Get-Content -LiteralPath $path -Stream Zone.Identifier -ErrorAction SilentlyContinue; " ^
    "if ($zone -match '^ZoneId\s*=\s*[34]\s*$') { " ^
    "Write-Host 'For the copy you downloaded from the CorpGuide GitHub repository, run this in PowerShell:'; " ^
    "Write-Host ('  Unblock-File -LiteralPath ''{0}''' -f $path.Replace('''','''''')); " ^
    "Write-Host 'Then start Start-CorpGuide-WiFi.cmd again.' }"
pause
exit /b %CORPGUIDE_STATUS%
