package com.dexpro.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dexpro.app.model.QualityPreset
import com.dexpro.app.model.ShizukuStatus
import com.dexpro.app.model.StreamConfig
import com.dexpro.app.model.StreamMode
import com.dexpro.app.model.StreamState
import com.dexpro.app.model.StreamTelemetry
import com.dexpro.app.ui.theme.DexColors
import com.dexpro.app.util.NetworkAndDeviceUtils
import com.dexpro.app.util.QrCodeGenerator

@Composable
fun HomeScreen(
    config: StreamConfig,
    telemetry: StreamTelemetry,
    shizukuStatus: ShizukuStatus,
    onLaunchFullscreenDex: () -> Unit,
    onSelectStreamMode: (StreamMode) -> Unit,
    onStartStream: () -> Unit,
    onStopStream: () -> Unit,
    onLaunchExternalDesktop: () -> Unit,
    onSelectPreset: (QualityPreset) -> Unit,
    onOpenTrackpad: () -> Unit,
    onOpenDesktop: () -> Unit
) {
    val context = LocalContext.current
    val isLive = telemetry.state == StreamState.STREAMING || telemetry.state == StreamState.STARTING
    val liveUrl = telemetry.serverUrl.ifBlank { NetworkAndDeviceUtils.getPrimaryUrl(config.serverPort) }
    val tvUrl = "$liveUrl/tv"
    val mp4Url = "$liveUrl/live.mp4"
    val usbUrl = "http://127.0.0.1:${config.serverPort}"

    var qrShowsTv by remember { mutableStateOf(false) }
    val qrTarget = if (qrShowsTv) tvUrl else liveUrl
    val qrMatrix = remember(qrTarget) { QrCodeGenerator.encode(qrTarget) }

    val batteryUnrestricted = remember(telemetry.uptimeSeconds) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    val copyUrl: (String, String) -> Unit = { url, label ->
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, url))
        Toast.makeText(context, "Copied $label: $url", Toast.LENGTH_SHORT).show()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text("DexPro 2.0", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = DexColors.TextPrimary)
                Text("Samsung DeX–Class Desktop • Zero Lag • No PC Needed", style = MaterialTheme.typography.bodySmall, color = DexColors.TextSecondary)
            }
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (isLive) DexColors.Emerald.copy(alpha = 0.16f) else DexColors.Cyan.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, if (isLive) DexColors.Emerald else DexColors.Cyan.copy(0.45f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(if (isLive) DexColors.Emerald else DexColors.Cyan))
                    Text(if (isLive) "LIVE" else "READY", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (isLive) DexColors.Emerald else DexColors.Cyan)
                }
            }
        }

        // FLAGSHIP HERO CARD: Zero-Lag Miracast / Projector Desktop Mode!
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = Color.Transparent),
            border = BorderStroke(1.5.dp, DexColors.Cyan.copy(alpha = 0.65f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.linearGradient(
                            listOf(Color(0xFF0A1D3B), Color(0xFF131B44), Color(0xFF082236))
                        )
                    )
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("FOR PROJECTOR / SMART TV (MIRACAST)", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = DexColors.Cyan, letterSpacing = 1.sp)
                Text("Full-Screen DeX Desktop", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text(
                    "Turns your phone into a flagship 120 Hz landscape desktop (Browser, Files, Notes, Calculator, Clock, snapping windows & wallpapers). Cast via Smart View / Miracast for zero lag — no PC required!",
                    fontSize = 12.sp,
                    color = Color(0xFFCBD5E1)
                )
                Button(
                    onClick = onLaunchFullscreenDex,
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = DexColors.Cyan, contentColor = Color(0xFF04101B))
                ) {
                    Icon(Icons.Rounded.DesktopWindows, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Launch DeX Desktop (Zero Lag)", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
                OutlinedButton(
                    onClick = {
                        try {
                            context.startActivity(Intent(Settings.ACTION_CAST_SETTINGS))
                        } catch (_: Exception) {
                            Toast.makeText(context, "Open Quick Settings → Smart View / Cast", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(42.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, DexColors.Cyan.copy(0.45f))
                ) {
                    Icon(Icons.Rounded.Cast, null, tint = DexColors.Cyan, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Open Smart View / Miracast Picker", fontSize = 12.sp, color = DexColors.TextPrimary)
                }
            }
        }

        // Secondary Card: Wireless / USB 1080p60 Browser Stream (Laptop / PC / TV without Miracast)
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = DexColors.Surface),
            border = BorderStroke(1.dp, if (isLive) DexColors.Emerald.copy(0.6f) else DexColors.Border)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("STREAM TO LAPTOP / TV BROWSER (1080p60)", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = DexColors.TextSecondary, letterSpacing = 0.8.sp)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StreamMode.entries.forEach { mode ->
                        FilterChip(
                            selected = config.streamMode == mode,
                            onClick = { onSelectStreamMode(mode) },
                            modifier = Modifier.weight(1f),
                            label = {
                                Text(
                                    if (mode == StreamMode.DESKTOP) "DeX Desktop" else "Mirror Phone",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = DexColors.Cyan.copy(alpha = 0.22f),
                                selectedLabelColor = DexColors.Cyan
                            )
                        )
                    }
                }
                telemetry.errorMessage?.let { Text(it, color = DexColors.Rose, fontSize = 12.sp) }

                Button(
                    onClick = { if (isLive) onStopStream() else onStartStream() },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isLive) DexColors.Rose else DexColors.SurfaceElevated,
                        contentColor = Color.White
                    )
                ) {
                    Icon(if (isLive) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        when {
                            isLive -> "Stop 1080p60 Stream"
                            config.streamMode == StreamMode.DESKTOP -> "Start 1080p60 DeX Server"
                            else -> "Start Mirror Stream"
                        },
                        fontWeight = FontWeight.SemiBold
                    )
                }

                // QR + URLs
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.QrCode2, null, tint = DexColors.Cyan, modifier = Modifier.size(18.dp))
                        Text("Scan to Connect", fontWeight = FontWeight.SemiBold, color = DexColors.TextPrimary, fontSize = 13.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = !qrShowsTv, onClick = { qrShowsTv = false }, label = { Text("Laptop", fontSize = 10.sp) })
                        FilterChip(selected = qrShowsTv, onClick = { qrShowsTv = true }, label = { Text("TV/Proj", fontSize = 10.sp) })
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (qrMatrix != null) QrCodeView(matrix = qrMatrix, modifier = Modifier.size(104.dp))
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(qrTarget, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = DexColors.Cyan, fontWeight = FontWeight.SemiBold)
                        Text("Zero flags needed on Chrome, Edge, Safari, Firefox & Smart TVs.", fontSize = 11.sp, color = DexColors.TextSecondary)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(onClick = { copyUrl(qrTarget, "DexPro URL") }, modifier = Modifier.height(32.dp)) {
                                Icon(Icons.Rounded.ContentCopy, null, modifier = Modifier.size(13.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Copy", fontSize = 11.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    val share = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, "DexPro 1080p60: $qrTarget")
                                    }
                                    context.startActivity(Intent.createChooser(share, "Share DexPro Link"))
                                },
                                modifier = Modifier.height(32.dp)
                            ) {
                                Icon(Icons.Rounded.Share, null, modifier = Modifier.size(13.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Share", fontSize = 11.sp)
                            }
                        }
                    }
                }

                EndpointRow("Laptop / PC (Wi-Fi)", liveUrl) { copyUrl(liveUrl, "Laptop URL") }
                EndpointRow("Smart TV / Projector", tvUrl) { copyUrl(tvUrl, "TV URL") }
                EndpointRow("VLC / Media Player", mp4Url) { copyUrl(mp4Url, "MP4 URL") }
                EndpointRow("USB-C Turbo (<15 ms)", usbUrl) { copyUrl(usbUrl, "USB URL") }
            }
        }

        // Stream profile chips
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            QualityPreset.entries.forEach { preset ->
                FilterChip(
                    selected = config.preset == preset,
                    onClick = { onSelectPreset(preset) },
                    label = { Text(preset.label, fontSize = 11.sp) }
                )
            }
        }

        // Live telemetry tiles
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MetricTile("FPS", "${telemetry.actualFps}", "target ${config.targetFps}", DexColors.Cyan, Modifier.weight(1f))
            MetricTile("Bitrate", "%.1f".format(telemetry.actualBitrateMbps), "Mbps", DexColors.Emerald, Modifier.weight(1f))
            MetricTile("Latency", if (telemetry.rttMs > 0) "${telemetry.rttMs}" else "--", "ms RTT", DexColors.Indigo, Modifier.weight(1f))
        }

        // External HDMI/USB-C Monitor banner
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = DexColors.Surface),
            border = BorderStroke(1.dp, if (telemetry.externalDisplayConnected) DexColors.Emerald.copy(0.6f) else DexColors.Border)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(Icons.Rounded.Tv, null, tint = if (telemetry.externalDisplayConnected) DexColors.Emerald else DexColors.Cyan, modifier = Modifier.size(26.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        if (telemetry.externalDisplayConnected) telemetry.externalDisplayName ?: "Monitor Connected" else "HDMI / USB-C External Monitor",
                        fontWeight = FontWeight.SemiBold, color = DexColors.TextPrimary, fontSize = 13.sp
                    )
                    Text(
                        telemetry.externalDisplayResolution ?: "Auto-opens full DeX desktop when plugged in",
                        fontSize = 11.sp, color = DexColors.TextSecondary
                    )
                }
                if (telemetry.externalDisplayConnected) {
                    OutlinedButton(onClick = onLaunchExternalDesktop) { Text("Open", fontSize = 12.sp) }
                }
            }
        }

        // Quick Tools
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            QuickModeButton("Trackpad", "Control Desktop", Icons.Rounded.TouchApp, Modifier.weight(1f), onOpenTrackpad)
            QuickModeButton("App Drawer", "Pin to Dock", Icons.Rounded.DesktopWindows, Modifier.weight(1f), onOpenDesktop)
        }

        // Readiness
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = DexColors.Surface),
            border = BorderStroke(1.dp, DexColors.Border)
        ) {
            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                ReadinessRow(
                    title = "Play Protect Clean (No Accessibility Needed)",
                    subtitle = "Installs straight from browser with zero PC or blocked permissions",
                    ready = true,
                    onClick = {}
                )
                ReadinessRow(
                    title = "Battery Optimization Unrestricted",
                    subtitle = if (batteryUnrestricted) "Protected — zero background kills" else "Tap to keep stream smooth in background",
                    ready = batteryUnrestricted,
                    onClick = {
                        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                            data = Uri.parse("package:${context.packageName}")
                        }
                        try { context.startActivity(intent) } catch (_: Exception) {
                            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                        }
                    }
                )
                ReadinessRow(
                    title = "Shizuku / ADB Boost (Optional)",
                    subtitle = shizukuStatus.detail,
                    ready = shizukuStatus.permissionGranted,
                    onClick = { Toast.makeText(context, "Open Settings → Shizuku / ADB Boost", Toast.LENGTH_SHORT).show() }
                )
            }
        }
        Spacer(Modifier.height(14.dp))
    }
}

@Composable
private fun QrCodeView(matrix: Array<BooleanArray>, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, shape = RoundedCornerShape(12.dp), color = Color.White, border = BorderStroke(2.dp, Color.White)) {
        Canvas(modifier = Modifier.fillMaxSize().padding(6.dp)) {
            val n = matrix.size
            val cw = size.width / n
            val ch = size.height / n
            for (r in 0 until n) for (c in 0 until n) if (matrix[r][c]) {
                drawRect(Color.Black, topLeft = Offset(c * cw, r * ch), size = Size(cw + 0.5f, ch + 0.5f))
            }
        }
    }
}

@Composable
private fun EndpointRow(label: String, url: String, onCopy: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onCopy),
        shape = RoundedCornerShape(10.dp),
        color = Color(0xFF070C17),
        border = BorderStroke(1.dp, DexColors.Border)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(label, fontSize = 10.sp, color = DexColors.TextSecondary)
                Text(url, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = DexColors.Cyan)
            }
            Icon(Icons.Rounded.ContentCopy, "Copy", tint = DexColors.TextSecondary, modifier = Modifier.size(14.dp))
        }
    }
}

@Composable
private fun MetricTile(label: String, value: String, unit: String, accent: Color, modifier: Modifier = Modifier) {
    Card(modifier = modifier, shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = DexColors.Surface), border = BorderStroke(1.dp, DexColors.Border)) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(label, fontSize = 10.sp, color = DexColors.TextSecondary)
            Text(value, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = accent)
            Text(unit, fontSize = 10.sp, color = DexColors.TextSecondary)
        }
    }
}

@Composable
private fun QuickModeButton(title: String, subtitle: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Card(modifier = modifier.clickable(onClick = onClick), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = DexColors.SurfaceElevated), border = BorderStroke(1.dp, DexColors.Border)) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Icon(icon, null, tint = DexColors.Cyan)
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = DexColors.TextPrimary)
            Text(subtitle, fontSize = 11.sp, color = DexColors.TextSecondary)
        }
    }
}

@Composable
private fun ReadinessRow(title: String, subtitle: String, ready: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(if (ready) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber, null, tint = if (ready) DexColors.Emerald else DexColors.Amber, modifier = Modifier.size(20.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = DexColors.TextPrimary)
            Text(subtitle, fontSize = 11.sp, color = DexColors.TextSecondary)
        }
    }
}
