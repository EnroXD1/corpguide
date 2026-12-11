@echo off
setlocal
powershell.exe -NoProfile -Command ^
    "$ErrorActionPreference = 'Stop';" ^
    "try {" ^
    "    Import-Module (Join-Path $PSHOME 'Modules\Microsoft.PowerShell.Security\Microsoft.PowerShell.Security.psd1');" ^
    "    $password = Read-Host 'New CorpGuide password' -AsSecureString;" ^
    "    $value = [System.Net.NetworkCredential]::new('', $password).Password;" ^
    "    if ([string]::IsNullOrWhiteSpace($value)) { throw 'Enter a non-blank password.' }" ^
    "    $confirmation = Read-Host 'Repeat the new password' -AsSecureString;" ^
    "    if ($value -cne [System.Net.NetworkCredential]::new('', $confirmation).Password) { throw 'Passwords do not match. Run this launcher again.' }" ^
    "    $encrypted = ConvertFrom-SecureString -SecureString $password;" ^
    "    [Microsoft.Win32.Registry]::SetValue('HKEY_CURRENT_USER\Software\CorpGuide', 'DemoPassword', $encrypted);" ^
    "    Write-Host 'Password saved. Restart the server with Start-CorpGuide-WiFi.cmd.';" ^
    "} catch { Write-Host $_.Exception.Message -ForegroundColor Red; exit 1 }"
set "CORPGUIDE_STATUS=%ERRORLEVEL%"
echo.
pause
exit /b %CORPGUIDE_STATUS%
