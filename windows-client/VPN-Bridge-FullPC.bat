@echo off
rem VPN Bridge - whole-PC mode (transparent tunnel). Asks for administrator rights.
powershell.exe -NoProfile -ExecutionPolicy Bypass -STA -File "%~dp0Elevate-FullPC.ps1"
