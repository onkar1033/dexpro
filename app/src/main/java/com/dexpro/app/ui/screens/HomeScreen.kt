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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TouchApp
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.dexpro.app.model.StreamState
import com.dexpro.app.model.StreamTelemetry
import com.dexpro.app.ui.theme.DexColors
import com.dexpro.app.util.NetworkAndDeviceUtils

@Composable
fun HomeScreen(
    config: StreamConfig,
    telemetry: StreamTelemetry,
    accessibilityActive: Boolean,
    shizukuStatus: ShizukuStatus,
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
    val batteryUnrestricted = remember(telemetry.uptimeSeconds) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        pm.isIgnoringBatteryOptimizations(context.packageName)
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
                    "Zero-Drop 1080p60 Desktop Engine",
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
                            if (config.lockResolution1080p) "1080p Resolution Lock ON • ${config.codec.shortLabel} • ${config.targetBitrateMbps} Mbps"
                            else "${config.codec.shortLabel} • ${config.targetBitrateMbps} Mbps • Adaptive",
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

                // URL bar
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF070C17),
                    border = BorderStroke(1.dp, DexColors.Border)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Wi-Fi / LAN Browser Receiver", fontSize = 10.sp, color = DexColors.TextSecondary)
                            Text(liveUrl, fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = DexColors.Cyan, fontWeight = FontWeight.SemiBold)
                            Text("USB Turbo: http://127.0.0.1:${config.serverPort}", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = DexColors.TextSecondary)
                        }
                        IconButton(onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("DexPro URL", liveUrl))
                            Toast.makeText(context, "Copied $liveUrl", Toast.LENGTH_SHORT).show()
                        }) {
                            Icon(Icons.Rounded.ContentCopy, "Copy URL", tint = DexColors.TextPrimary, modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = {
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, "DexPro 1080p60 Desktop: $liveUrl")
                            }
                            context.startActivity(Intent.createChooser(share, "Share DexPro Link"))
                        }) {
                            Icon(Icons.Rounded.Share, "Share URL", tint = DexColors.TextPrimary, modifier = Modifier.size(18.dp))
                        }
                    }
                }

                telemetry.errorMessage?.let { err ->
                    Text(err, color = DexColors.Rose, fontSize = 12.sp)
                }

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
                    Icon(
                        if (isLive) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                        contentDescription = null
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (isLive) "Stop 1080p60 Stream" else "Start 1080p60 Stream",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                }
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
            MetricTile("Clients", "${telemetry.connectedClients}", if (telemetry.audioActive) "+ audio" else "video", DexColors.TextPrimary, Modifier.weight(1f))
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
                    Icons.Rounded.DesktopWindows,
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
                            "Plug in any monitor via USB-C/HDMI for instant native desktop mode"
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
            QuickModeButton("Phone Trackpad", "Control PC / Monitor", Icons.Rounded.TouchApp, Modifier.weight(1f), onOpenTrackpad)
            QuickModeButton("Desktop Shell", "Taskbar & App Launcher", Icons.Rounded.DesktopWindows, Modifier.weight(1f), onOpenDesktop)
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
                    subtitle = if (accessibilityActive) "Enabled — clicks, scroll & typing live" else "Tap to enable AccessibilityService (non-root)",
                    ready = accessibilityActive,
                    onClick = {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }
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
                    onClick = {
                        Toast.makeText(context, "Open Settings → Shizuku / ADB Boost", Toast.LENGTH_SHORT).show()
                    }
                )
            }
        }
        Spacer(Modifier.height(16.dp))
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
