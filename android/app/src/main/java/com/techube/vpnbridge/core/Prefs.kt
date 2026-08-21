package com.techube.vpnbridge.core

import android.content.Context

/** Persisted settings for the proxy that shares the phone's VPN with the hotspot. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("vpn_bridge", Context.MODE_PRIVATE)

    var socksPort: Int
        get() = sp.getInt("socks_port", 1080)
        set(v) = sp.edit().putInt("socks_port", v).apply()

    var httpPort: Int
        get() = sp.getInt("http_port", 8080)
        set(v) = sp.edit().putInt("http_port", v).apply()

    var dnsPort: Int
        get() = sp.getInt("dns_port", 5354)
        set(v) = sp.edit().putInt("dns_port", v).apply()

    var upstreamDns: String
        get() = sp.getString("upstream_dns", "1.1.1.1")!!
        set(v) = sp.edit().putString("upstream_dns", v).apply()
}
