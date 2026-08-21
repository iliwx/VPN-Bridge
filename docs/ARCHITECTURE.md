# Architecture

## Why sharing works with any VPN app, with no root

```
PC / phone / any device --LAN--> phone:1080 SOCKS5 |
                                 phone:8080 HTTP    |-- sockets owned by the VPN Bridge app
                                 phone:5354 DNS     |             |
                                                                  v
                                                  active VpnService tunnel (any vendor)
                                                                  |
                                                                  v
                                                              VPN server
```

Android only routes traffic from local app sockets into a `VpnService` tunnel - it never does
this for tethered/hotspot traffic automatically. VPN Bridge's proxy servers are local app
sockets, so whatever VPN tunnel is active on the phone carries them. Any device that is
configured to use that proxy (Windows system proxy, another phone's manual Wi-Fi proxy, a
browser's proxy settings, etc.) inherits the same tunnel.

## Components (Android)

- `proxy/Socks5Server.kt` - SOCKS5 server; supports CONNECT (TCP) and UDP ASSOCIATE (UDP,
  needed for DNS/QUIC when a client tunnels everything through this proxy).
- `proxy/HttpProxyServer.kt` - HTTP/CONNECT proxy for clients that only support HTTP proxies
  (most OS "system proxy" settings, some smart TVs and consoles).
- `proxy/DnsProxy.kt` - relays UDP DNS queries over TCP to an upstream resolver, so lookups made
  by tethered devices also travel through the tunnel instead of leaking to the local network.
- `proxy/ProxyPolicy.kt` - blocks loopback, hotspot-peer addresses and a few risky ports.
- `proxy/ProxyService.kt` - foreground service that starts/stops the three servers and reports
  live throughput and basic Wi-Fi info to the UI.
- `core/Throughput.kt` - turns cumulative byte counters into a rolling per-second series for the
  chart.
- `ui/` - Jetpack Compose interface: power button with a breathing halo when connected, a live
  chart, and the addresses to give to other devices.

## Windows client

PowerShell + WPF, no build step and no dependency beyond what Windows ships.

- `proxy` mode writes the Windows system proxy (`ProxySettings` in the registry) and calls
  `InternetSetOption` so running apps pick it up immediately.
- `tun` mode drives [tun2socks](https://github.com/xjasonlyu/tun2socks) against the phone's
  SOCKS5 port for a transparent, whole-PC tunnel.
- Throughput is read from `NetworkInterface.GetIPv4Statistics()` on the adapter that carries the
  traffic, sampled once per second.
- The window's `Closing` event always reverts the system proxy and stops the tunnel engine, so
  exiting is guaranteed to leave the machine in its original state.
- `Build-Exe.bat` compiles the script into a single portable `.exe` (via
  [PS2EXE](https://github.com/MScholtes/PS2EXE)) with its own embedded icon, so the app can run
  without showing a PowerShell window or icon.

## Security

The proxy binds to all interfaces so hotspot devices can reach it. `ProxyPolicy` rejects
loopback and hotspot-peer targets, but there is currently no authentication - treat it like any
other open LAN service and only run it on a network you trust (your own hotspot).
