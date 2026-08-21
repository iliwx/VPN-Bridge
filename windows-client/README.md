# VPN Bridge - Windows client

Portable WPF app. Nothing to install: Windows already ships the runtime it needs.
Copy this folder anywhere (a USB stick is fine) and start it.

| file | mode | admin |
|---|---|---|
| `VPN-Bridge.bat` | System proxy - browsers and apps that follow the Windows proxy | no |
| `VPN-Bridge-FullPC.bat` | Transparent tunnel - every process on the PC | yes |
| `Build-Exe.bat` | Builds a real `VpnBridge.exe` with its own icon | no |

## What the window does
* detects the phone automatically (it is the hotspot gateway)
* big power button: tap to connect / disconnect, animated connect ring
* refresh button restarts the app, GitHub button opens the project page
* shows exactly what it changed (proxy address, DNS path)
* live download / upload chart, one sample per second
* **closing the window always restores your normal connection** - nothing is left behind

## Manual overrides
```powershell
powershell -ExecutionPolicy Bypass -File VpnBridge.ps1 -PhoneIp 192.168.43.1
powershell -ExecutionPolicy Bypass -File VpnBridge.ps1 -Mode tun -SocksPort 1080
```

Whole-PC mode downloads `tun2socks.exe` once from the official
[tun2socks releases](https://github.com/xjasonlyu/tun2socks/releases) and keeps it in this folder.

## Building a real .exe

Running `.bat`/`.ps1` files works everywhere but shows a PowerShell icon while the window loads.
For a single portable `VpnBridge.exe` with its own icon, run `Build-Exe.bat` once on Windows.
It installs the free [PS2EXE](https://github.com/MScholtes/PS2EXE) compiler automatically and
produces `VpnBridge.exe` next to it. This step must run on Windows - it cannot be done on Linux.
