package com.dexpro.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dexpro.app.model.BitrateMode
import com.dexpro.app.model.ShizukuStatus
import com.dexpro.app.model.StreamConfig
import com.dexpro.app.model.VideoCodec
import com.dexpro.app.shizuku.ShizukuBridge
import com.dexpro.app.ui.theme.DexColors
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    config: StreamConfig,
    shizukuStatus: ShizukuStatus,
    onUpdateConfig: ((StreamConfig) -> StreamConfig) -> Unit,
    onRegeneratePin: () -> Unit,
    onRefreshShizuku: () -> Unit
) {
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Stream & Boost Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = DexColors.TextPrimary)

        // Video Engine
        SectionCard("1080p60 Video Engine") {
            SwitchRow(
                title = "Lock 1080p Resolution",
                subtitle = "Never silently drop to blurry 720p on Wi-Fi dips — adapts bitrate only.",
                checked = config.lockResolution1080p,
                onCheckedChange = { locked ->
                    onUpdateConfig {
                        it.copy(
                            lockResolution1080p = locked,
                            targetWidth = if (locked) 1920 else it.targetWidth,
                            targetHeight = if (locked) 1080 else it.targetHeight
                        )
                    }
                }
            )
            HorizontalDivider(color = DexColors.Border)

            Text("Hardware Codec", fontSize = 12.sp, color = DexColors.TextSecondary, modifier = Modifier.padding(top = 8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                VideoCodec.entries.forEach { codec ->
                    FilterChip(
                        selected = config.codec == codec,
                        onClick = { onUpdateConfig { it.copy(codec = codec) } },
                        label = { Text(codec.shortLabel, fontSize = 12.sp) }
                    )
                }
            }

            Text("Frame Rate", fontSize = 12.sp, color = DexColors.TextSecondary, modifier = Modifier.padding(top = 6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(30, 60).forEach { fps ->
                    FilterChip(
                        selected = config.targetFps == fps,
                        onClick = { onUpdateConfig { it.copy(targetFps = fps) } },
                        label = { Text("$fps fps", fontSize = 12.sp) }
                    )
                }
            }

            Text(
                "Target Bitrate: ${config.targetBitrateMbps} Mbps",
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = DexColors.Cyan,
                modifier = Modifier.padding(top = 8.dp)
            )
            Slider(
                value = config.targetBitrateMbps.toFloat(),
                onValueChange = { v ->
                    val mbps = v.roundToInt()
                    onUpdateConfig { it.copy(targetBitrateMbps = mbps, minBitrateMbps = it.minBitrateMbps.coerceAtMost(mbps)) }
                },
                valueRange = 4f..35f,
                steps = 30
            )

            Text(
                "Adaptive Bitrate Floor: ${config.minBitrateMbps} Mbps",
                fontSize = 12.sp,
                color = DexColors.TextSecondary
            )
            Slider(
                value = config.minBitrateMbps.toFloat(),
                onValueChange = { v ->
                    val floor = v.roundToInt().coerceAtMost(config.targetBitrateMbps)
                    onUpdateConfig { it.copy(minBitrateMbps = floor) }
                },
                valueRange = 2f..20f
            )

            SwitchRow(
                title = "Adaptive Bitrate Smoothing",
                subtitle = "Dynamically trims bitrate inside your floor on Wi-Fi congestion.",
                checked = config.adaptiveBitrate,
                onCheckedChange = { checked -> onUpdateConfig { it.copy(adaptiveBitrate = checked) } }
            )

            Text("Rate Control Mode", fontSize = 12.sp, color = DexColors.TextSecondary, modifier = Modifier.padding(top = 6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BitrateMode.entries.forEach { mode ->
                    FilterChip(
                        selected = config.bitrateMode == mode,
                        onClick = { onUpdateConfig { it.copy(bitrateMode = mode) } },
                        label = { Text(mode.name, fontSize = 12.sp) }
                    )
                }
            }
        }

        // Audio & Network
        SectionCard("Audio, Network & Security") {
            SwitchRow(
                title = "Stream Internal Phone Audio",
                subtitle = "48 kHz stereo via Android 10+ AudioPlaybackCapture.",
                checked = config.captureAudio,
                onCheckedChange = { checked -> onUpdateConfig { it.copy(captureAudio = checked) } }
            )
            HorizontalDivider(color = DexColors.Border)
            SwitchRow(
                title = "Require 6-Digit PIN on Wi-Fi",
                subtitle = "Blocks unauthorized LAN devices. USB localhost stays instant.",
                checked = config.requirePin,
                onCheckedChange = { checked -> onUpdateConfig { it.copy(requirePin = checked) } }
            )
            if (config.requirePin) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "Current PIN: ${config.sessionPin}",
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = DexColors.Indigo
                    )
                    IconButton(onClick = onRegeneratePin) {
                        Icon(Icons.Rounded.Refresh, "Regenerate PIN", tint = DexColors.Cyan)
                    }
                }
            }
            HorizontalDivider(color = DexColors.Border)
            SwitchRow(
                title = "Auto-Launch on USB-C / HDMI Monitor",
                subtitle = "Opens native DexPro Desktop immediately when plugged in.",
                checked = config.autoLaunchExternalDisplay,
                onCheckedChange = { checked -> onUpdateConfig { it.copy(autoLaunchExternalDisplay = checked) } }
            )
        }

        // Optional Shizuku / ADB Boost
        SectionCard("Shizuku / ADB Boost (Optional)") {
            Text(
                shizukuStatus.detail,
                fontSize = 12.sp,
                color = if (shizukuStatus.permissionGranted) DexColors.Emerald else DexColors.Amber
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        ShizukuBridge.requestPermissionIfAvailable()
                        onRefreshShizuku()
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Check / Authorize", fontSize = 12.sp)
                }
            }

            ShizukuBridge.recommendedBoostCommands.forEach { cmd ->
                HorizontalDivider(color = DexColors.Border, modifier = Modifier.padding(vertical = 8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(cmd.title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = DexColors.TextPrimary)
                    Text(cmd.description, fontSize = 11.sp, color = DexColors.TextSecondary)
                    Text(
                        cmd.shellCommand,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = DexColors.Cyan
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText(cmd.title, cmd.shellCommand))
                            Toast.makeText(context, "Copied command", Toast.LENGTH_SHORT).show()
                        }) {
                            Icon(Icons.Rounded.ContentCopy, null, modifier = Modifier.padding(end = 4.dp))
                            Text("Copy", fontSize = 11.sp)
                        }
                        if (shizukuStatus.permissionGranted && !cmd.shellCommand.startsWith("adb ")) {
                            Button(
                                onClick = {
                                    val res = ShizukuBridge.executeShell(cmd.shellCommand)
                                    Toast.makeText(
                                        context,
                                        if (res.isSuccess) "Applied via Shizuku!" else "Failed: ${res.exceptionOrNull()?.message}",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = DexColors.Emerald)
                            ) {
                                Icon(Icons.Rounded.PlayArrow, null)
                                Text("Run", fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = DexColors.Surface),
        border = BorderStroke(1.dp, DexColors.Border)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = DexColors.TextPrimary, modifier = Modifier.padding(bottom = 8.dp))
            content()
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = DexColors.TextPrimary)
            Text(subtitle, fontSize = 11.sp, color = DexColors.TextSecondary)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
