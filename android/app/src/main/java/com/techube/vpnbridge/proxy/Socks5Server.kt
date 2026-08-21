package com.techube.vpnbridge.proxy

import android.util.Log
import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * SOCKS5 server (RFC 1928) with CONNECT and UDP ASSOCIATE support.
 *
 * WHY THIS WORKS WITH *ANY* VPN APP
 * Every socket opened here belongs to our own app process, so Android routes it through
 * whichever VpnService tunnel is currently active (Proton, Nord, V2Ray, WireGuard...).
 * A device on the phone hotspot points at this proxy and therefore rides that tunnel -
 * something Android never does for tethered traffic on its own.
 *
 * UDP ASSOCIATE matters for the desktop client's transparent mode: DNS and QUIC are UDP,
 * so without it the PC would resolve names outside the tunnel (or not at all).
 */
class Socks5Server(private val port: Int = DEFAULT_PORT) {

    companion object {
        const val DEFAULT_PORT = 1080
        private const val TAG = "Socks5Server"
        private const val BUF = 32 * 1024
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val IDLE_TIMEOUT_MS = 300_000
        private const val UDP_IDLE_TIMEOUT_MS = 120_000
    }

    val bytesUp = AtomicLong(0)      // client -> internet
    val bytesDown = AtomicLong(0)    // internet -> client

    @Volatile var activeConnections: Int = 0; private set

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
                        pool.execute { handleClient(client) }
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

    // ------------------------------------------------------------------ session
    private fun handleClient(client: Socket) {
        activeConnections++
        var upstream: Socket? = null
        var udpRelay: DatagramSocket? = null
        try {
            client.tcpNoDelay = true
            client.soTimeout = IDLE_TIMEOUT_MS
            val input = DataInputStream(client.getInputStream())
            val output = client.getOutputStream()

            // greeting: VER | NMETHODS | METHODS
            if (input.readUnsignedByte() != 0x05) return
            val methods = input.readUnsignedByte()
            input.skipBytes(methods)
            output.write(byteArrayOf(0x05, 0x00))   // no authentication
            output.flush()

            // request: VER | CMD | RSV | ATYP | ADDR | PORT
            if (input.readUnsignedByte() != 0x05) return
            val cmd = input.readUnsignedByte()
            input.readUnsignedByte()
            val atyp = input.readUnsignedByte()
            val host = when (atyp) {
                0x01 -> ByteArray(4).also { input.readFully(it) }.let { InetAddress.getByAddress(it).hostAddress!! }
                0x03 -> ByteArray(input.readUnsignedByte()).also { input.readFully(it) }.toString(Charsets.US_ASCII)
                0x04 -> ByteArray(16).also { input.readFully(it) }.let { InetAddress.getByAddress(it).hostAddress!! }
                else -> { reply(output, 0x08); return }
            }
            val targetPort = (input.readUnsignedByte() shl 8) or input.readUnsignedByte()

            when (cmd) {
                0x01 -> {   // CONNECT
                    if (ProxyPolicy.isBlocked(host, targetPort)) { reply(output, 0x02); return }
                    val socket = Socket()
                    upstream = socket
                    socket.tcpNoDelay = true
                    try {
                        socket.connect(InetSocketAddress(host, targetPort), CONNECT_TIMEOUT_MS)
                    } catch (e: Exception) {
                        reply(output, 0x05); return
                    }
                    socket.soTimeout = IDLE_TIMEOUT_MS
                    reply(output, 0x00)

                    val pump = Thread { pipe(client.getInputStream(), socket.getOutputStream(), bytesUp) }
                    pump.start()
                    pipe(socket.getInputStream(), output, bytesDown)
                    pump.join(1000)
                }

                0x03 -> {   // UDP ASSOCIATE
                    val relay = DatagramSocket(null).apply {
                        reuseAddress = true
                        bind(InetSocketAddress("0.0.0.0", 0))
                        soTimeout = UDP_IDLE_TIMEOUT_MS
                    }
                    udpRelay = relay
                    replyWithBinding(output, localAddressFor(client), relay.localPort)

                    val clientAddress = client.inetAddress
                    val worker = Thread { relayUdp(relay, clientAddress) }
                    worker.start()
                    // the association lives exactly as long as this TCP control connection
                    try { while (input.read() != -1) { /* keep-alive */ } } catch (_: Exception) { }
                    runCatching { relay.close() }
                    worker.join(500)
                }

                else -> reply(output, 0x07)   // command not supported
            }
        } catch (e: Exception) {
            Log.d(TAG, "session ended: ${e.message}")
        } finally {
            runCatching { udpRelay?.close() }
            runCatching { upstream?.close() }
            runCatching { client.close() }
            activeConnections--
        }
    }

    // ------------------------------------------------------------------ udp relay
    /**
     * One socket serves both directions:
     *  - datagrams from the client carry a SOCKS UDP header and are forwarded to the target
     *  - datagrams from anywhere else are answers and get the header prepended back
     */
    private fun relayUdp(relay: DatagramSocket, clientAddress: InetAddress) {
        val buffer = ByteArray(65_507)
        var clientPort = -1
        try {
            while (!relay.isClosed) {
                val packet = DatagramPacket(buffer, buffer.size)
                relay.receive(packet)

                if (packet.address == clientAddress) {
                    clientPort = packet.port
                    val data = packet.data
                    var offset = packet.offset
                    if (packet.length < 10) continue
                    offset += 3                                   // RSV(2) + FRAG(1)
                    val atyp = data[offset].toInt() and 0xFF
                    offset += 1
                    val target: InetAddress = when (atyp) {
                        0x01 -> InetAddress.getByAddress(data.copyOfRange(offset, offset + 4)).also { offset += 4 }
                        0x03 -> {
                            val len = data[offset].toInt() and 0xFF
                            offset += 1
                            val name = String(data, offset, len, Charsets.US_ASCII)
                            offset += len
                            InetAddress.getByName(name)
                        }
                        0x04 -> InetAddress.getByAddress(data.copyOfRange(offset, offset + 16)).also { offset += 16 }
                        else -> continue
                    }
                    val targetPort = ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)
                    offset += 2
                    val payloadLength = packet.offset + packet.length - offset
                    if (payloadLength <= 0) continue
                    if (ProxyPolicy.isBlocked(target.hostAddress ?: "", targetPort)) continue

                    relay.send(DatagramPacket(data, offset, payloadLength, target, targetPort))
                    bytesUp.addAndGet(payloadLength.toLong())
                } else {
                    if (clientPort < 0) continue
                    val header = udpHeader(packet.address, packet.port)
                    val out = ByteArray(header.size + packet.length)
                    System.arraycopy(header, 0, out, 0, header.size)
                    System.arraycopy(packet.data, packet.offset, out, header.size, packet.length)
                    relay.send(DatagramPacket(out, out.size, clientAddress, clientPort))
                    bytesDown.addAndGet(packet.length.toLong())
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "udp relay closed: ${e.message}")
        }
    }

    private fun udpHeader(address: InetAddress, port: Int): ByteArray {
        val raw = address.address
        val atyp: Byte = if (raw.size == 4) 0x01 else 0x04
        return byteArrayOf(0, 0, 0, atyp) + raw +
            byteArrayOf(((port shr 8) and 0xFF).toByte(), (port and 0xFF).toByte())
    }

    // ------------------------------------------------------------------ replies
    private fun reply(out: OutputStream, status: Int) {
        out.write(byteArrayOf(0x05, status.toByte(), 0x00, 0x01, 0, 0, 0, 0, 0, 0))
        out.flush()
    }

    /** UDP ASSOCIATE must tell the client which address to send its datagrams to. */
    private fun replyWithBinding(out: OutputStream, address: InetAddress, port: Int) {
        val raw = address.address
        val atyp: Byte = if (raw.size == 4) 0x01 else 0x04
        out.write(byteArrayOf(0x05, 0x00, 0x00, atyp) + raw +
            byteArrayOf(((port shr 8) and 0xFF).toByte(), (port and 0xFF).toByte()))
        out.flush()
    }

    private fun localAddressFor(client: Socket): InetAddress =
        runCatching { client.localAddress }.getOrNull() ?: InetAddress.getByName("0.0.0.0")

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
