@echo off
setlocal
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File "%~dp0start-wifi.ps1" %*
set "CORPGUIDE_STATUS=%ERRORLEVEL%"
if not "%CORPGUIDE_STATUS%"=="0" pause
exit /b %CORPGUIDE_STATUS%
