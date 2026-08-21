# Roadmap

## Shipped
- SOCKS5 server with CONNECT and UDP ASSOCIATE
- HTTP/CONNECT proxy for clients that cannot speak SOCKS5
- UDP to TCP DNS relay so tethered devices never leak lookups
- Foreground service with live per-second throughput
- Dark/orange Compose UI on Android with an animated power button
- Windows WPF client: system-proxy mode, whole-PC tunnel mode, live chart, guaranteed revert on
  close, single-exe build script

## Planned
- Pairing token so the proxy stops accepting anonymous connections on the hotspot
- Per-app split tunnelling on Android (choose which apps use the shared VPN vs. direct internet)
- A short in-app guide for configuring the proxy on iOS and other operating systems
- IPv6 support end to end
- Auto-reconnect after the phone's VPN drops and reconnects
