package com.techube.vpnbridge.proxy

import android.util.Log
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors

/**
 * UDP DNS relay that forwards queries over TCP to an upstream resolver.
 *
 * Why TCP upstream: a TCP socket opened by our app is carried by the active VPN tunnel,
 * so tethered clients get leak-free DNS resolved on the VPN side instead of via the
 * carrier/Wi-Fi resolver.
 *
 * Port 5354 (not 53) because Android forbids unprivileged binds below 1024.
 * The Windows/TV companion clients are configured to use this port; for plain
 * "set DNS server" scenarios, a router-level or rooted setup can redirect 53 -> 5354.
 */
class DnsProxy(
    private val port: Int = DEFAULT_PORT,
    @Volatile var upstream: String = "1.1.1.1",
) {
    companion object {
        const val DEFAULT_PORT = 5354
        private const val TAG = "DnsProxy"
    }

    private val pool = Executors.newCachedThreadPool()
    private var socket: DatagramSocket? = null
    @Volatile private var running = false

    fun start() {
        if (running) return
        running = true
        pool.execute {
            try {
                val s = DatagramSocket(null).apply {
                    reuseAddress = true
                    bind(InetSocketAddress("0.0.0.0", port))
                }
                socket = s
                Log.i(TAG, "listening on 0.0.0.0:$port -> tcp://$upstream:53")
                val buf = ByteArray(1500)
                while (running) {
                    val packet = DatagramPacket(buf, buf.size)
                    s.receive(packet)
                    val query = packet.data.copyOfRange(0, packet.length)
                    val from = packet.socketAddress
                    pool.execute { forward(s, query, from) }
                }
            } catch (e: Exception) {
                if (running) Log.w(TAG, "loop stopped: ${e.message}")
            }
        }
    }

    fun stop() {
        running = false
        runCatching { socket?.close() }
        pool.shutdownNow()
    }

    private fun forward(server: DatagramSocket, query: ByteArray, from: java.net.SocketAddress) {
        try {
            Socket().use { tcp ->
                tcp.connect(InetSocketAddress(upstream, 53), 8000)
                tcp.soTimeout = 8000
                DataOutputStream(tcp.getOutputStream()).apply {
                    writeShort(query.size)   // RFC 1035: 2-byte length prefix over TCP
                    write(query)
                    flush()
                }
                val input = DataInputStream(tcp.getInputStream())
                val length = input.readUnsignedShort()
                val answer = ByteArray(length)
                input.readFully(answer)
                server.send(DatagramPacket(answer, answer.size, from))
            }
        } catch (e: Exception) {
            Log.d(TAG, "dns forward failed: ${e.message}")
        }
    }
}
