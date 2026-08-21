package com.techube.vpnbridge.proxy

import android.util.Log
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * HTTP/HTTPS proxy (CONNECT tunnelling + absolute-URI forwarding).
 *
 * Needed because most non-Android clients (Windows system proxy, smart TVs that expose a
 * "Proxy" field in Wi-Fi settings, game consoles) speak HTTP proxy but not SOCKS5.
 * Same routing trick as Socks5Server: sockets are created by our app, so the active VPN
 * tunnel carries them.
 */
class HttpProxyServer(private val port: Int = DEFAULT_PORT) {

    companion object {
        const val DEFAULT_PORT = 8080
        private const val TAG = "HttpProxyServer"
        private const val BUF = 32 * 1024
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val IDLE_TIMEOUT_MS = 300_000
    }

    val bytesUp = AtomicLong(0)
    val bytesDown = AtomicLong(0)

    private val pool = Executors.newCachedThreadPool()
    private var serverSocket: ServerSocket? = null
    @Volatile private var running = false

    fun start() {
        if (running) return
        running = true
        pool.execute {
            try {
                ServerSocket().use { ss ->
                    ss.reuseAddress = true
                    ss.bind(InetSocketAddress("0.0.0.0", port))
                    serverSocket = ss
                    Log.i(TAG, "listening on 0.0.0.0:$port")
                    while (running) {
                        val client = ss.accept()
                        pool.execute { handle(client) }
                    }
                }
            } catch (e: Exception) {
                if (running) Log.w(TAG, "accept loop stopped: ${e.message}")
            }
        }
    }

    fun stop() {
        running = false
        runCatching { serverSocket?.close() }
        pool.shutdownNow()
    }

    private fun handle(client: Socket) {
        var upstream: Socket? = null
        try {
            client.tcpNoDelay = true
            client.soTimeout = IDLE_TIMEOUT_MS
            val input = BufferedInputStream(client.getInputStream())
            val output = client.getOutputStream()

            val requestLine = readLine(input) ?: return
            val headers = ArrayList<String>()
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                headers.add(line)
            }

            val parts = requestLine.split(' ')
            if (parts.size < 3) return
            val method = parts[0]
            val target = parts[1]

            if (method.equals("CONNECT", ignoreCase = true)) {
                val host = target.substringBeforeLast(':')
                val p = target.substringAfterLast(':').toIntOrNull() ?: 443
                if (ProxyPolicy.isBlocked(host, p)) { writeStatus(output, "403 Forbidden"); return }
                upstream = Socket().apply {
                    tcpNoDelay = true
                    connect(InetSocketAddress(host, p), CONNECT_TIMEOUT_MS)
                    soTimeout = IDLE_TIMEOUT_MS
                }
                writeStatus(output, "200 Connection Established")
            } else {
                // absolute-form request: GET http://host:port/path HTTP/1.1
                val withoutScheme = target.removePrefix("http://")
                val authority = withoutScheme.substringBefore('/')
                val path = "/" + withoutScheme.substringAfter('/', "")
                val host = authority.substringBefore(':')
                val p = authority.substringAfter(':', "80").toIntOrNull() ?: 80
                if (ProxyPolicy.isBlocked(host, p)) { writeStatus(output, "403 Forbidden"); return }
                upstream = Socket().apply {
                    tcpNoDelay = true
                    connect(InetSocketAddress(host, p), CONNECT_TIMEOUT_MS)
                    soTimeout = IDLE_TIMEOUT_MS
                }
                val out = upstream.getOutputStream()
                val rebuilt = StringBuilder("$method $path ${parts[2]}\r\n")
                headers.filterNot { it.startsWith("Proxy-Connection", true) }.forEach { rebuilt.append(it).append("\r\n") }
                rebuilt.append("\r\n")
                out.write(rebuilt.toString().toByteArray())
                out.flush()
            }

            val u = upstream!!
            val t = Thread { pipe(input, u.getOutputStream(), bytesUp) }
            t.start()
            pipe(u.getInputStream(), output, bytesDown)
            t.join(1000)
        } catch (e: Exception) {
            Log.d(TAG, "session ended: ${e.message}")
        } finally {
            runCatching { upstream?.close() }
            runCatching { client.close() }
        }
    }

    private fun writeStatus(out: OutputStream, status: String) {
        out.write("HTTP/1.1 $status\r\n\r\n".toByteArray())
        out.flush()
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().removeSuffix("\r")
            sb.append(b.toChar())
            if (sb.length > 8192) return sb.toString()
        }
    }

    private fun pipe(from: InputStream, to: OutputStream, counter: AtomicLong) {
        val buffer = ByteArray(BUF)
        try {
            while (true) {
                val read = from.read(buffer)
                if (read < 0) break
                to.write(buffer, 0, read)
                to.flush()
                counter.addAndGet(read.toLong())
            }
        } catch (_: Exception) {
        } finally {
            runCatching { to.close() }
            runCatching { from.close() }
        }
    }
}
