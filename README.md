<p align="center">
  <img src="assets/icon-512.png" width="120" alt="VPN Bridge">
</p>

<h1 align="center">VPN Bridge</h1>

<p align="center">
  Share the VPN running on your Android phone with your PC, another phone, or any device
  connected to your hotspot.
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-8.0%2B-FF7A18" alt="Android 8+">
  <img src="https://img.shields.io/badge/Windows-10%2F11-FF7A18" alt="Windows 10/11">
  <img src="https://img.shields.io/badge/root-not%20required-8B93A7" alt="root not required">
  <img src="https://img.shields.io/badge/license-MIT-8B93A7" alt="MIT">
</p>

---

## The problem

Android never routes hotspot traffic through a VPN. Turn on a VPN on your phone, turn on the
hotspot, and every device connected to that hotspot still browses without the VPN - the phone's
own apps are protected, nobody else's are.

## How VPN Bridge fixes it

VPN Bridge runs a small SOCKS5 / HTTP / DNS proxy on the phone. Because the proxy's network
sockets belong to the VPN Bridge app itself, Android routes them through whatever VPN tunnel is
currently active - Proton, Nord, WireGuard, a company VPN, anything. Any device that points its
proxy settings at the phone then rides that same tunnel.

This works with:
- **Any VPN app** already installed on the phone - no configuration, no root
- **Windows PCs** - a portable client is included
- **Other Android phones** - just set a manual proxy in Wi-Fi settings
- **Any OS that supports a SOCKS5/HTTP proxy** - Linux, macOS, iOS, game consoles, etc.

## Interface

| Android | Windows |
|---|---|
| <img src="assets/preview-android.png" width="300"> | <img src="assets/preview-windows.png" width="300"> |

Dark panel, orange accent, one power button, a live per-second traffic chart, and nothing else.

## Install

### Android
Download `VpnBridge.apk` from [Releases](../../releases) and install it (Android 8.0+).

### Windows - portable, nothing installed
Download `VpnBridge-Windows-Portable.zip` from [Releases](../../releases), extract it anywhere,
and run:

* `VPN-Bridge.bat` - system proxy mode, no admin needed
* `VPN-Bridge-FullPC.bat` - transparent tunnel for every app (needs admin)
* `Build-Exe.bat` - builds a single `VpnBridge.exe` with its own icon (run once, on Windows)

Closing the window always restores the normal connection.

## Usage

1. Turn on any VPN app on the phone.
2. Turn on the phone's hotspot.
3. Open VPN Bridge on the phone and tap the power button.
4. Connect the other device to the hotspot.
5. On Windows: run `VPN-Bridge.bat` and tap the power button.
   On another Android phone: Wi-Fi settings -> long-press the hotspot network -> Modify network
   -> Advanced options -> Proxy -> Manual -> enter the phone's IP and the HTTP proxy port shown
   in the app.
   On Linux/macOS/iOS: use the same SOCKS5 or HTTP proxy address in the OS network settings.

## Project layout

```
android/                Kotlin + Jetpack Compose app
  proxy/                SOCKS5 (CONNECT + UDP ASSOCIATE), HTTP proxy, DNS relay, service
  core/                 Settings and live throughput sampling
  ui/                   Dark-orange Compose interface, power button, live chart
windows-client/         Portable WPF client (PowerShell, zero install)
  Build-Exe.bat/.ps1    Builds a real VpnBridge.exe with an embedded icon
docs/                   Architecture notes
assets/                 Icons and screenshots
```

## Notes and limits

- The proxy listens on all interfaces so hotspot devices can reach it. It is meant for trusted
  local networks (your own hotspot) - do not expose it on a public or untrusted network.
- HTTP/HTTPS and DNS are fully proxied; UDP other than DNS depends on client support.
- On the phone, casting or VPN-app-specific quirks are unrelated to this project; VPN Bridge only
  shares the VPN connection itself.

Persian readme: [README.fa.md](README.fa.md) - MIT licensed.

---

<p align="center">Made by <a href="https://t.me/Noeron">Noah Rojhalat</a></p>
