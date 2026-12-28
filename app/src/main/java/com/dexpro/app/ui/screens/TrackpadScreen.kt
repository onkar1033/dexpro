package com.dexpro.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dexpro.app.ui.theme.DexColors
import com.dexpro.app.util.DexEventBus

@Composable
fun TrackpadScreen(desktopConnected: Boolean) {
    var oledDim by remember { mutableStateOf(false) }
    var textDraft by remember { mutableStateOf("") }
    var cursorX by remember { mutableFloatStateOf(0.5f) }
    var cursorY by remember { mutableFloatStateOf(0.5f) }
    var statusLabel by remember { mutableStateOf("Glide finger to move cursor • Tap to click") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(if (oledDim) Color.Black else DexColors.Background)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    "Phone Trackpad",
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = if (oledDim) Color(0xFF475569) else DexColors.TextPrimary
                )
                Text(
                    if (desktopConnected) statusLabel else "Start DeX Desktop or connect an HDMI monitor first",
                    fontSize = 11.sp,
                    color = if (desktopConnected) DexColors.Cyan else DexColors.Amber
                )
            }
            IconButton(onClick = { oledDim = !oledDim }) {
                Icon(Icons.Rounded.DarkMode, "OLED Saver", tint = if (oledDim) DexColors.Cyan else DexColors.TextSecondary)
            }
        }

        // Precision laptop-style trackpad surface (zero AccessibilityService!)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = {
                            statusLabel = "Left Click"
                            DexEventBus.activeInputSink?.onTap(cursorX, cursorY)
                        },
                        onLongPress = {
                            statusLabel = "Right Click Menu"
                            DexEventBus.activeInputSink?.onDown(cursorX, cursorY, 2)
                        }
                    )
                }
                .pointerInput(Unit) {
                    detectDragGestures { _, drag ->
                        val dx = (drag.x / size.width.coerceAtLeast(1)) * 1.45f
                        val dy = (drag.y / size.height.coerceAtLeast(1)) * 1.45f
                        cursorX = (cursorX + dx).coerceIn(0f, 1f)
                        cursorY = (cursorY + dy).coerceIn(0f, 1f)
                        DexEventBus.activeInputSink?.onMove(cursorX, cursorY)
                    }
                },
            shape = RoundedCornerShape(22.dp),
            color = if (oledDim) Color(0xFF040404) else DexColors.Surface,
            border = BorderStroke(1.dp, if (oledDim) Color(0xFF1E293B) else DexColors.Border)
        ) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    if (oledDim) "OLED Saver Active" else "TRACKPAD\nSlide = Cursor  •  Tap = Click  •  Hold = Right Menu",
                    fontSize = 13.sp,
                    color = if (oledDim) Color(0xFF1E293B) else DexColors.TextSecondary.copy(alpha = 0.68f)
                )
            }
        }

        // Mouse buttons
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = {
                    statusLabel = "Left Click"
                    DexEventBus.activeInputSink?.onTap(cursorX, cursorY)
                },
                modifier = Modifier.weight(1f).height(46.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = DexColors.SurfaceElevated, contentColor = DexColors.TextPrimary)
            ) { Text("Left Click") }
            Button(
                onClick = {
                    statusLabel = "Right Click Menu"
                    DexEventBus.activeInputSink?.onDown(cursorX, cursorY, 2)
                },
                modifier = Modifier.weight(1f).height(46.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = DexColors.SurfaceElevated, contentColor = DexColors.TextPrimary)
            ) { Text("Right Click") }
        }

        // Keyboard sender
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = textDraft,
                onValueChange = { textDraft = it },
                placeholder = { Text("Type text onto DeX desktop…", fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = {
                if (textDraft.isNotEmpty()) {
                    DexEventBus.activeInputSink?.onText(textDraft)
                    textDraft = ""
                    statusLabel = "Sent text"
                }
            }) {
                Icon(Icons.Rounded.Send, "Send text", tint = DexColors.Cyan)
            }
        }

        Surface(
            shape = RoundedCornerShape(16.dp),
            color = DexColors.Surface,
            border = BorderStroke(1.dp, DexColors.Border)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                NavIconBtn(Icons.AutoMirrored.Rounded.ArrowBack, "Back") { DexEventBus.activeInputSink?.onAction("back") }
                NavIconBtn(Icons.Rounded.Home, "Desktop") { DexEventBus.activeInputSink?.onAction("home") }
                NavIconBtn(Icons.Rounded.Layers, "Apps") { DexEventBus.activeInputSink?.onAction("recents") }
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun NavIconBtn(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, label, tint = DexColors.TextPrimary)
        Text(label, fontSize = 10.sp, color = DexColors.TextSecondary)
    }
}
