@echo off
setlocal
cd /d "%~dp0"
title VPN Bridge - Build EXE
where powershell.exe >nul 2>&1
if errorlevel 1 (
  echo Windows PowerShell was not found.
  pause
  exit /b 1
)
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -STA -File "%~dp0Build-Exe.ps1"
if errorlevel 1 (
  echo.
  echo Build failed. Check build-error.log for details.
  pause
  exit /b 1
)
echo.
echo Build succeeded: VpnBridge.exe
pause
