package com.techube.vpnbridge.proxy

/**
 * Safety rails for the shared proxy.
 * The proxy listens on 0.0.0.0 (hotspot clients must reach it), so we refuse
 * requests that would let a client loop back into the phone or scan the LAN.
 */
object ProxyPolicy {

    /** Ports that make no sense to proxy and are common abuse vectors. */
    private val blockedPorts = setOf(0, 22, 23, 25, 445, 1080, 8080, 5354)

    fun isBlocked(host: String, port: Int): Boolean {
        if (port in blockedPorts) return true
        val h = host.lowercase()
        if (h == "localhost" || h.startsWith("127.") || h == "::1") return true
        // Block clients from reaching the phone itself or other hotspot peers
        if (h.startsWith("192.168.43.") || h.startsWith("192.168.49.")) return true
        return false
    }
}
