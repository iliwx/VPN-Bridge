@echo off
rem VPN Bridge - normal mode (system proxy). No admin needed.
start "" powershell.exe -NoProfile -ExecutionPolicy Bypass -STA -WindowStyle Hidden -File "%~dp0VpnBridge.ps1"
