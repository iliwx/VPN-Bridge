package com.techube.vpnbridge.proxy

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import com.techube.vpnbridge.core.Prefs
import com.techube.vpnbridge.ui.MainActivity
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * The only job of this app: run SOCKS5 + HTTP + DNS relays in the foreground so any device
 * connected to this phone's hotspot (a PC, another phone, anything that can be pointed at a
 * proxy) rides whatever VPN is currently active on this phone.
 *
 * This works with any VPN app, with no root, because the relay sockets belong to this app's
 * own process - Android routes them through whichever VpnService tunnel is active.
 */
class ProxyService : Service() {

    companion object {
        const val CHANNEL_ID = "vpn_bridge_proxy"
        const val ACTION_STOP = "com.techube.vpnbridge.STOP_PROXY"
        const val NOTIFICATION_ID = 1001

        @Volatile var isRunning: Boolean = false; private set
        @Volatile var instance: ProxyService? = null; private set

        /** Address a hotspot client should point at (usually 192.168.43.1). */
        fun hotspotAddress(): String {
            runCatching {
                for (nif in NetworkInterface.getNetworkInterfaces()) {
                    val name = nif.name.lowercase()
                    if (!nif.isUp) continue
                    val looksLikeTether = name.startsWith("ap") || name.startsWith("swlan") ||
                        name.startsWith("wlan1") || name.startsWith("rndis") || name.startsWith("softap")
                    if (!looksLikeTether) continue
                    for (addr in nif.inetAddresses) {
                        if (addr is Inet4Address && !addr.isLoopbackAddress) return addr.hostAddress ?: continue
                    }
                }
            }
            return "192.168.43.1"
        }

        /** SSID of the network this phone is broadcasting or connected to. */
        fun wifiName(context: Context): String {
            return runCatching {
                val info = (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).connectionInfo
                info.ssid?.trim('"')?.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
            }.getOrNull() ?: "-"
        }
    }

    lateinit var socks: Socks5Server; private set
    lateinit var http: HttpProxyServer; private set
    lateinit var dns: DnsProxy; private set

    override fun onCreate() {
        super.onCreate()
        val prefs = Prefs(this)
        socks = Socks5Server(prefs.socksPort)
        http = HttpProxyServer(prefs.httpPort)
        dns = DnsProxy(prefs.dnsPort, prefs.upstreamDns)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, buildNotification())
        socks.start()
        http.start()
        dns.start()
        isRunning = true
        instance = this
        return START_STICKY
    }

    override fun onDestroy() {
        socks.stop()
        http.stop()
        dns.stop()
        isRunning = false
        instance = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ---- live figures consumed by the UI once per second ----
    fun totalDown(): Long = socks.bytesDown.get() + http.bytesDown.get()
    fun totalUp(): Long = socks.bytesUp.get() + http.bytesUp.get()

    private fun buildNotification(): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "VPN sharing", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val prefs = Prefs(this)
        val ip = hotspotAddress()
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            Notification.Builder(this, CHANNEL_ID) else @Suppress("DEPRECATION") Notification.Builder(this)
        return builder
            .setContentTitle("Sharing your VPN")
            .setContentText("SOCKS5 $ip:${prefs.socksPort}  |  HTTP $ip:${prefs.httpPort}")
            .setSmallIcon(com.techube.vpnbridge.R.drawable.ic_notification)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }
}
