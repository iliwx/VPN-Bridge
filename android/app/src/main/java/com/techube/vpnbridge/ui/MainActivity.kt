package com.techube.vpnbridge.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.techube.vpnbridge.core.Prefs
import com.techube.vpnbridge.core.Throughput
import com.techube.vpnbridge.proxy.ProxyService
import com.techube.vpnbridge.ui.components.LinkState
import com.techube.vpnbridge.ui.components.PowerButton
import com.techube.vpnbridge.ui.components.ThroughputChart
import com.techube.vpnbridge.ui.theme.*
import kotlinx.coroutines.delay

private const val GITHUB_URL = "https://github.com/iliwx/VPN-Bridge"
private const val AUTHOR_URL = "https://t.me/Noeron"

class MainActivity : ComponentActivity() {

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* sharing works either way */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { VpnBridgeTheme { Screen() } }
    }

    private fun startSharing() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        startForegroundService(Intent(this, ProxyService::class.java))
    }

    private fun stopSharing() {
        startService(Intent(this, ProxyService::class.java).apply { action = ProxyService.ACTION_STOP })
    }

    @Composable
    private fun Screen() {
        val prefs = remember { Prefs(this) }
        val throughput = remember { Throughput() }
        val uriHandler = LocalUriHandler.current

        var sharing by remember { mutableStateOf(ProxyService.isRunning) }
        var starting by remember { mutableStateOf(false) }
        var hotspotIp by remember { mutableStateOf(ProxyService.hotspotAddress()) }
        var wifiName by remember { mutableStateOf(ProxyService.wifiName(this)) }
        var downSeries by remember { mutableStateOf(emptyList<Float>()) }
        var upSeries by remember { mutableStateOf(emptyList<Float>()) }
        var downRate by remember { mutableFloatStateOf(0f) }
        var upRate by remember { mutableFloatStateOf(0f) }
        var peak by remember { mutableFloatStateOf(16 * 1024f) }

        // one sampler tick per second drives every live number on screen
        LaunchedEffect(Unit) {
            while (true) {
                val service = ProxyService.instance
                val running = ProxyService.isRunning && service != null
                if (running && service != null) {
                    throughput.sample(service.totalDown(), service.totalUp())
                    downSeries = throughput.downSeries()
                    upSeries = throughput.upSeries()
                    downRate = throughput.downRate
                    upRate = throughput.upRate
                    peak = throughput.peak
                    starting = false
                } else {
                    throughput.reset()
                    downSeries = emptyList(); upSeries = emptyList()
                    downRate = 0f; upRate = 0f; peak = 16 * 1024f
                }
                sharing = running
                hotspotIp = ProxyService.hotspotAddress()
                wifiName = ProxyService.wifiName(this@MainActivity)
                delay(1000)
            }
        }

        val state = when {
            sharing -> LinkState.On
            starting -> LinkState.Starting
            else -> LinkState.Off
        }

        Column(
            Modifier
                .fillMaxSize()
                .background(Background)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 24.dp, bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // ---------------- header ----------------
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(9.dp)
                        .clip(RoundedCornerShape(50))
                        .background(if (sharing) Ok else Color(0xFF3A4152))
                )
                Spacer(Modifier.width(10.dp))
                Text("VPN Bridge", color = TextMain, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                Text(
                    if (sharing) "sharing on" else "idle",
                    color = if (sharing) Accent else TextMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            // ---------------- power ----------------
            Spacer(Modifier.height(20.dp))
            PowerButton(state = state) {
                if (sharing) stopSharing() else { starting = true; startSharing() }
            }

            Spacer(Modifier.height(20.dp))
            Text(
                when (state) {
                    LinkState.On -> "Sharing your VPN"
                    LinkState.Starting -> "Starting…"
                    LinkState.Off -> "Sharing is off"
                },
                color = if (sharing) Accent else TextMain,
                style = MaterialTheme.typography.titleLarge,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                if (sharing) "Any device on your hotspot can now use this phone's VPN"
                else "Turn on your VPN and hotspot, then tap the power button",
                color = TextMuted,
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodySmall,
            )

            // ---------------- connection details ----------------
            Spacer(Modifier.height(22.dp))
            Panel {
                DetailRow("Wi-Fi name", wifiName)
                Spacer(Modifier.height(9.dp))
                DetailRow("Hotspot address", hotspotIp)
                Spacer(Modifier.height(9.dp))
                DetailRow("SOCKS5", if (sharing) "$hotspotIp:${prefs.socksPort}" else "—")
                Spacer(Modifier.height(9.dp))
                DetailRow("HTTP proxy", if (sharing) "$hotspotIp:${prefs.httpPort}" else "—")
                Spacer(Modifier.height(9.dp))
                DetailRow("DNS relay", if (sharing) "$hotspotIp:${prefs.dnsPort}" else "—")
            }

            // ---------------- live traffic ----------------
            Spacer(Modifier.height(14.dp))
            Panel {
                ThroughputChart(
                    down = downSeries,
                    up = upSeries,
                    downRate = downRate,
                    upRate = upRate,
                    peak = peak,
                )
            }

            // ---------------- other devices ----------------
            Spacer(Modifier.height(14.dp))
            Panel {
                Text("Connect another device", color = TextMain, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Any PC, laptop or phone on this hotspot can use the addresses above as its " +
                        "SOCKS5 or HTTP proxy - in Wi-Fi settings on Android, or the system proxy on Windows.",
                    color = TextMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            // ---------------- footer ----------------
            Spacer(Modifier.height(26.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Made by Noah Rojhalat",
                    color = Accent,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.clickable { uriHandler.openUri(AUTHOR_URL) },
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    "GitHub",
                    color = TextMuted,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.clickable { uriHandler.openUri(GITHUB_URL) },
                )
            }
            Spacer(Modifier.height(6.dp))
        }
    }

    // ---------------------------------------------------------------- pieces
    @Composable
    private fun Panel(content: @Composable ColumnScope.() -> Unit) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(PanelColor)
                .border(1.dp, LineColor, RoundedCornerShape(16.dp))
                .padding(16.dp),
            content = content,
        )
    }

    @Composable
    private fun DetailRow(label: String, value: String) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = TextMuted, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.weight(1f))
            Text(
                value,
                color = TextMain,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
