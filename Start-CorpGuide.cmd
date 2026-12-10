@echo off
setlocal
cd /d "%~dp0"
where py >nul 2>nul
if errorlevel 1 (set "PYTHON=python") else (set "PYTHON=py -3")
set "STAND_HOST=%~1"
if not defined STAND_HOST set "STAND_HOST=127.0.0.1"
%PYTHON% -m server.tls "%STAND_HOST%"
if errorlevel 1 goto failed
echo.
echo HTTPS address: https://%STAND_HOST%:8443
echo Install .demo\tls\CorpGuide-CA.crt as a CA certificate on the test device.
%PYTHON% -m server --host "%STAND_HOST%"
exit /b %errorlevel%
:failed
echo Could not prepare HTTPS. Make sure Python 3 and Git for Windows are installed.
pause
exit /b 1
