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
import androidx.compose.material.icons.rounded.Lock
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
import androidx.compose.material3.IconButton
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
    accessibilityActive: Boolean,
    shizukuStatus: ShizukuStatus,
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
        // Header brand bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    "DexPro",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = DexColors.TextPrimary
                )
                Text(
                    "Universal 1080p60 Casting & Desktop Engine",
                    style = MaterialTheme.typography.bodySmall,
                    color = DexColors.TextSecondary
                )
            }
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (isLive) DexColors.Emerald.copy(alpha = 0.16f) else DexColors.SurfaceElevated,
                border = BorderStroke(1.dp, if (isLive) DexColors.Emerald else DexColors.Border)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (isLive) DexColors.Emerald else DexColors.Amber)
                    )
                    Text(
                        if (isLive) "LIVE" else "READY",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isLive) DexColors.Emerald else DexColors.TextSecondary
                    )
                }
            }
        }

        // Hero Connection Card
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = Color.Transparent),
            border = BorderStroke(1.dp, if (isLive) DexColors.Cyan.copy(0.55f) else DexColors.Border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.linearGradient(
                            listOf(Color(0xFF0D1B32), Color(0xFF0B1322), Color(0xFF10203A))
                        )
                    )
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (isLive) "${telemetry.width}×${telemetry.height} @ ${telemetry.actualFps} fps"
                            else "${config.targetWidth}×${config.targetHeight} @ ${config.targetFps} fps",
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            color = DexColors.TextPrimary
                        )
                        Text(
                            "WebCodecs + Universal MSE • ${config.codec.shortLabel} • ${config.targetBitrateMbps} Mbps",
                            fontSize = 12.sp,
                            color = DexColors.Cyan
                        )
                    }
                    if (config.requirePin) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = DexColors.Indigo.copy(alpha = 0.2f),
                            border = BorderStroke(1.dp, DexColors.Indigo.copy(0.5f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Rounded.Lock, null, tint = DexColors.Indigo, modifier = Modifier.size(14.dp))
                                Text(config.sessionPin, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = DexColors.TextPrimary)
                            }
                        }
                    }
                }

                telemetry.errorMessage?.let { err ->
                    Text(err, color = DexColors.Rose, fontSize = 12.sp)
                }

                // Mode selector: Independent DeX Desktop (default!) vs Phone Screen Mirror
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StreamMode.entries.forEach { mode ->
                        val selected = config.streamMode == mode
                        FilterChip(
                            selected = selected,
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
                Text(
                    config.streamMode.subtitle,
                    fontSize = 11.sp,
                    color = DexColors.TextSecondary
                )

                // Primary CTA
                Button(
                    onClick = { if (isLive) onStopStream() else onStartStream() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isLive) DexColors.Rose else DexColors.Cyan,
                        contentColor = if (isLive) Color.White else Color(0xFF04101B)
                    )
                ) {
                    Icon(if (isLive) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        when {
                            isLive && telemetry.streamMode == StreamMode.DESKTOP -> "Stop DeX Desktop"
                            isLive -> "Stop Mirror Stream"
                            config.streamMode == StreamMode.DESKTOP -> "Start 1080p60 DeX Desktop"
                            else -> "Start Mirror Stream"
                        },
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                }

                // One-tap native Wireless Cast / Smart View / Miracast button
                OutlinedButton(
                    onClick = {
                        val intent = Intent(Settings.ACTION_CAST_SETTINGS)
                        try {
                            context.startActivity(intent)
                        } catch (_: Exception) {
                            Toast.makeText(context, "Open Quick Settings → Smart View / Cast", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, DexColors.Cyan.copy(0.45f))
                ) {
                    Icon(Icons.Rounded.Cast, null, tint = DexColors.Cyan, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Cast to Smart TV / Projector (Miracast / Smart View)", fontSize = 12.sp, color = DexColors.TextPrimary)
                }
            }
        }

        // Scan QR + Universal Device Links Card
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = DexColors.Surface),
            border = BorderStroke(1.dp, DexColors.Border)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.QrCode2, null, tint = DexColors.Cyan, modifier = Modifier.size(20.dp))
                        Text("Connect Any Device", fontWeight = FontWeight.Bold, color = DexColors.TextPrimary, fontSize = 14.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = !qrShowsTv,
                            onClick = { qrShowsTv = false },
                            label = { Text("Laptop/PC", fontSize = 11.sp) }
                        )
                        FilterChip(
                            selected = qrShowsTv,
                            onClick = { qrShowsTv = true },
                            label = { Text("TV/Proj", fontSize = 11.sp) }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    if (qrMatrix != null) {
                        QrCodeView(matrix = qrMatrix, modifier = Modifier.size(116.dp))
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            if (qrShowsTv) "Smart TV / Projector Mode" else "Zero-Setup Browser Receiver",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            color = DexColors.TextPrimary
                        )
                        Text(
                            if (qrShowsTv) "Full-screen, zero clutter, works with TV remote & plain HTTP."
                            else "Works on Windows, Mac, Safari, Firefox, Chrome, iPad — NO flags or adb needed.",
                            fontSize = 11.sp,
                            color = DexColors.TextSecondary
                        )
                        Text(
                            qrTarget,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = DexColors.Cyan,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = { copyUrl(qrTarget, "DexPro URL") },
                                modifier = Modifier.height(34.dp)
                            ) {
                                Icon(Icons.Rounded.ContentCopy, null, modifier = Modifier.size(14.dp))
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
                                modifier = Modifier.height(34.dp)
                            ) {
                                Icon(Icons.Rounded.Share, null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Share", fontSize = 11.sp)
                            }
                        }
                    }
                }

                // All 4 universal endpoints
                EndpointRow("Laptop / PC (Wi-Fi)", liveUrl) { copyUrl(liveUrl, "Laptop URL") }
                EndpointRow("Smart TV / Projector", tvUrl) { copyUrl(tvUrl, "TV URL") }
                EndpointRow("VLC / Media Player", mp4Url) { copyUrl(mp4Url, "MP4 URL") }
                EndpointRow("USB-C Turbo (<15 ms)", usbUrl) { copyUrl(usbUrl, "USB URL") }
            }
        }

        // Quick Quality Presets
        Text("Stream Profile", style = MaterialTheme.typography.titleSmall, color = DexColors.TextSecondary)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            QualityPreset.entries.forEach { preset ->
                val selected = config.preset == preset
                FilterChip(
                    selected = selected,
                    onClick = { onSelectPreset(preset) },
                    label = { Text(preset.label, fontSize = 12.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = DexColors.Cyan.copy(alpha = 0.2f),
                        selectedLabelColor = DexColors.Cyan
                    )
                )
            }
        }

        // Live Telemetry 3x2 Grid
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MetricTile("FPS", "${telemetry.actualFps}", "target ${config.targetFps}", DexColors.Cyan, Modifier.weight(1f))
            MetricTile("Bitrate", "%.1f".format(telemetry.actualBitrateMbps), "Mbps", DexColors.Emerald, Modifier.weight(1f))
            MetricTile("Latency", if (telemetry.rttMs > 0) "${telemetry.rttMs}" else "--", "ms RTT", DexColors.Indigo, Modifier.weight(1f))
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MetricTile("Drops", "${telemetry.droppedFrames}", "frames", if (telemetry.droppedFrames > 10) DexColors.Amber else DexColors.TextPrimary, Modifier.weight(1f))
            MetricTile("Devices", "${telemetry.connectedClients}", if (telemetry.audioActive) "+ audio" else "connected", DexColors.TextPrimary, Modifier.weight(1f))
            MetricTile("Uptime", formatUptime(telemetry.uptimeSeconds), telemetry.codecLabel, DexColors.Cyan, Modifier.weight(1f))
        }

        // External Display Banner
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = DexColors.Surface),
            border = BorderStroke(
                1.dp,
                if (telemetry.externalDisplayConnected) DexColors.Emerald.copy(0.6f) else DexColors.Border
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    Icons.Rounded.Tv,
                    null,
                    tint = if (telemetry.externalDisplayConnected) DexColors.Emerald else DexColors.Cyan,
                    modifier = Modifier.size(28.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        if (telemetry.externalDisplayConnected) {
                            telemetry.externalDisplayName ?: "External Monitor Connected"
                        } else {
                            "USB-C / HDMI External Monitor Mode"
                        },
                        fontWeight = FontWeight.SemiBold,
                        color = DexColors.TextPrimary,
                        fontSize = 14.sp
                    )
                    Text(
                        if (telemetry.externalDisplayConnected) {
                            telemetry.externalDisplayResolution ?: "Desktop presentation active"
                        } else {
                            "Plug in any monitor/TV/projector via HDMI/Type-C for instant desktop mode"
                        },
                        fontSize = 11.sp,
                        color = DexColors.TextSecondary
                    )
                }
                if (telemetry.externalDisplayConnected) {
                    OutlinedButton(onClick = onLaunchExternalDesktop) { Text("Launch", fontSize = 12.sp) }
                }
            }
        }

        // Quick actions row
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            QuickModeButton("Phone Trackpad", "Control PC / TV", Icons.Rounded.TouchApp, Modifier.weight(1f), onOpenTrackpad)
            QuickModeButton("Desktop Shell", "Taskbar & Apps", Icons.Rounded.DesktopWindows, Modifier.weight(1f), onOpenDesktop)
        }

        // Reliability Readiness Checklist
        Text("Reliability Checklist", style = MaterialTheme.typography.titleSmall, color = DexColors.TextSecondary)
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = DexColors.Surface),
            border = BorderStroke(1.dp, DexColors.Border)
        ) {
            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                ReadinessRow(
                    title = "Mouse & Keyboard Input Service",
                    subtitle = if (accessibilityActive) "Enabled — clicks, scroll & typing live" else "Optional — tap to enable remote mouse/keyboard control",
                    ready = accessibilityActive,
                    onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                )
                ReadinessRow(
                    title = "Battery Optimization Unrestricted",
                    subtitle = if (batteryUnrestricted) "Protected — Android won't kill your stream" else "Tap to exempt DexPro from Doze sleep",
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
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun QrCodeView(matrix: Array<BooleanArray>, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = Color.White,
        border = BorderStroke(2.dp, Color.White)
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(6.dp)) {
            val n = matrix.size
            val cellW = size.width / n
            val cellH = size.height / n
            for (r in 0 until n) {
                for (c in 0 until n) {
                    if (matrix[r][c]) {
                        drawRect(
                            color = Color.Black,
                            topLeft = Offset(c * cellW, r * cellH),
                            size = Size(cellW + 0.5f, cellH + 0.5f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EndpointRow(label: String, url: String, onCopy: () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onCopy),
        shape = RoundedCornerShape(10.dp),
        color = Color(0xFF070C17),
        border = BorderStroke(1.dp, DexColors.Border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 7.dp),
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
private fun MetricTile(
    label: String,
    value: String,
    unit: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = DexColors.Surface),
        border = BorderStroke(1.dp, DexColors.Border)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(label, fontSize = 10.sp, color = DexColors.TextSecondary)
            Text(value, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = accent)
            Text(unit, fontSize = 10.sp, color = DexColors.TextSecondary)
        }
    }
}

@Composable
private fun QuickModeButton(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Card(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = DexColors.SurfaceElevated),
        border = BorderStroke(1.dp, DexColors.Border)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(icon, null, tint = DexColors.Cyan)
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = DexColors.TextPrimary)
            Text(subtitle, fontSize = 11.sp, color = DexColors.TextSecondary)
        }
    }
}

@Composable
private fun ReadinessRow(
    title: String,
    subtitle: String,
    ready: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            if (ready) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
            null,
            tint = if (ready) DexColors.Emerald else DexColors.Amber,
            modifier = Modifier.size(22.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = DexColors.TextPrimary)
            Text(subtitle, fontSize = 11.sp, color = DexColors.TextSecondary)
        }
    }
}

private fun formatUptime(sec: Long): String {
    val m = sec / 60
    val s = sec % 60
    val h = m / 60
    return if (h > 0) "%d:%02d:%02d".format(h, m % 60, s) else "%02d:%02d".format(m, s)
}
