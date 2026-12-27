package com.dexpro.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dexpro.app.model.LogEntry
import com.dexpro.app.ui.theme.DexColors
import com.dexpro.app.util.DexEventBus
import com.dexpro.app.util.NetworkAndDeviceUtils
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DiagnosticsScreen(logs: List<LogEntry>) {
    val context = LocalContext.current
    val codecs = remember { NetworkAndDeviceUtils.scanHardwareEncoders() }
    val displays = remember { NetworkAndDeviceUtils.getConnectedDisplays(context) }
    val ips = remember { NetworkAndDeviceUtils.getLocalIpv4Addresses() }
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Hardware Diagnostics", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = DexColors.TextPrimary)

        // Connected Displays
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = DexColors.Surface),
            border = BorderStroke(1.dp, DexColors.Border)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Displays (${displays.size})", fontWeight = FontWeight.Bold, color = DexColors.TextPrimary)
                displays.forEach { d ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(d.name, fontSize = 13.sp, color = DexColors.TextPrimary)
                            Text("${d.width}×${d.height} @ ${d.refreshRate.toInt()} Hz", fontSize = 11.sp, color = DexColors.TextSecondary)
                        }
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (d.isExternal) DexColors.Emerald.copy(0.18f) else DexColors.SurfaceElevated
                        ) {
                            Text(
                                if (d.isExternal) "EXTERNAL" else "INTERNAL",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (d.isExternal) DexColors.Emerald else DexColors.TextSecondary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }

        // Network IPs
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = DexColors.Surface),
            border = BorderStroke(1.dp, DexColors.Border)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Network Interfaces", fontWeight = FontWeight.Bold, color = DexColors.TextPrimary)
                if (ips.isEmpty()) {
                    Text("No active IPv4 LAN address (use USB Turbo adb forward)", fontSize = 12.sp, color = DexColors.Amber)
                } else {
                    ips.forEach { ip ->
                        Text(ip, fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = DexColors.Cyan)
                    }
                }
            }
        }

        // Hardware 1080p60 Encoders
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = DexColors.Surface),
            border = BorderStroke(1.dp, DexColors.Border)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("1080p60 Video Encoders (${codecs.size})", fontWeight = FontWeight.Bold, color = DexColors.TextPrimary)
                codecs.take(8).forEachIndexed { idx, c ->
                    if (idx > 0) HorizontalDivider(color = DexColors.Border)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(c.name, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = DexColors.TextPrimary)
                            Text("${c.mimeType} • max ${c.maxWidth}×${c.maxHeight} • ${c.maxBitrateMbps} Mbps", fontSize = 10.sp, color = DexColors.TextSecondary)
                        }
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (c.supports1080p60 && c.isHardwareAccelerated) DexColors.Emerald.copy(0.2f) else DexColors.SurfaceElevated
                        ) {
                            Text(
                                when {
                                    c.supports1080p60 && c.isHardwareAccelerated -> "HW 1080p60"
                                    c.isHardwareAccelerated -> "HW"
                                    else -> "SW"
                                },
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (c.supports1080p60 && c.isHardwareAccelerated) DexColors.Emerald else DexColors.TextSecondary,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }
        }

        // Reliability Event Log
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = DexColors.Surface),
            border = BorderStroke(1.dp, DexColors.Border)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Live Reliability Log", fontWeight = FontWeight.Bold, color = DexColors.TextPrimary)
                    TextButton(onClick = { DexEventBus.clearLogs() }) {
                        Text("Clear", fontSize = 12.sp)
                    }
                }
                if (logs.isEmpty()) {
                    Text("No events logged yet.", fontSize = 12.sp, color = DexColors.TextSecondary)
                } else {
                    logs.take(35).forEach { entry ->
                        val color = if (entry.isError) DexColors.Rose else DexColors.TextSecondary
                        Text(
                            "[${timeFmt.format(Date(entry.timestampMs))}] ${entry.tag}: ${entry.message}",
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = color
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}
