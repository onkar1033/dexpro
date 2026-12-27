package com.dexpro.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Notifications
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
import com.dexpro.app.input.DexAccessibilityService
import com.dexpro.app.ui.theme.DexColors

@Composable
fun TrackpadScreen(accessibilityActive: Boolean) {
    var oledDim by remember { mutableStateOf(false) }
    var textDraft by remember { mutableStateOf("") }
    var cursorX by remember { mutableFloatStateOf(0.5f) }
    var cursorY by remember { mutableFloatStateOf(0.5f) }
    var statusLabel by remember { mutableStateOf("Tap, drag, or swipe to scroll") }

    val a11y = DexAccessibilityService.instance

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
                    if (accessibilityActive) statusLabel else "Enable AccessibilityService on Home to control gestures",
                    fontSize = 11.sp,
                    color = if (accessibilityActive) DexColors.Cyan else DexColors.Amber
                )
            }
            IconButton(onClick = { oledDim = !oledDim }) {
                Icon(
                    Icons.Rounded.DarkMode,
                    "OLED Dim Saver",
                    tint = if (oledDim) DexColors.Cyan else DexColors.TextSecondary
                )
            }
        }

        // Main touch surface
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .pointerInput(accessibilityActive) {
                    detectTapGestures(
                        onTap = {
                            statusLabel = "Left Click (${(cursorX * 100).toInt()}%, ${(cursorY * 100).toInt()}%)"
                            a11y?.performTapNormalized(cursorX, cursorY, 45L)
                        },
                        onDoubleTap = {
                            statusLabel = "Double Click"
                            a11y?.performTapNormalized(cursorX, cursorY, 40L)
                            a11y?.performTapNormalized(cursorX, cursorY, 40L)
                        },
                        onLongPress = {
                            statusLabel = "Long Press / Context"
                            a11y?.performTapNormalized(cursorX, cursorY, 550L)
                        }
                    )
                }
                .pointerInput(accessibilityActive) {
                    detectVerticalDragGestures { _, dragAmount ->
                        val dyNorm = (dragAmount / size.height.coerceAtLeast(1)) * 1.4f
                        cursorY = (cursorY + dyNorm).coerceIn(0.05f, 0.95f)
                        statusLabel = if (dragAmount > 0) "Scroll Up / Drag Down" else "Scroll Down / Drag Up"
                        if (kotlin.math.abs(dragAmount) > 18f) {
                            val dir = if (dragAmount > 0) 0.14f else -0.14f
                            a11y?.performSwipeNormalized(0.5f, 0.5f, 0.5f, (0.5f + dir).coerceIn(0.1f, 0.9f), 120L)
                        }
                    }
                },
            shape = RoundedCornerShape(22.dp),
            color = if (oledDim) Color(0xFF040404) else DexColors.Surface,
            border = BorderStroke(1.dp, if (oledDim) Color(0xFF1E293B) else DexColors.Border)
        ) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    if (oledDim) "OLED Saver Active" else "TOUCH SURFACE\nTap = Click  •  Long-press = Hold  •  Drag = Scroll",
                    fontSize = 13.sp,
                    color = if (oledDim) Color(0xFF1E293B) else DexColors.TextSecondary.copy(alpha = 0.65f)
                )
            }
        }

        // Mouse buttons
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = {
                    statusLabel = "Left Click"
                    a11y?.performTapNormalized(0.5f, 0.5f, 45L)
                },
                modifier = Modifier.weight(1f).height(46.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = DexColors.SurfaceElevated, contentColor = DexColors.TextPrimary)
            ) { Text("Left Click") }
            Button(
                onClick = {
                    statusLabel = "Right Click → Back"
                    a11y?.performGlobal("back")
                },
                modifier = Modifier.weight(1f).height(46.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = DexColors.SurfaceElevated, contentColor = DexColors.TextPrimary)
            ) { Text("Right (Back)") }
        }

        // Quick keyboard sender
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = textDraft,
                onValueChange = { textDraft = it },
                placeholder = { Text("Type text to send…", fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = {
                if (textDraft.isNotEmpty()) {
                    a11y?.injectText(textDraft)
                    textDraft = ""
                    statusLabel = "Text sent"
                }
            }) {
                Icon(Icons.Rounded.Send, "Send text", tint = DexColors.Cyan)
            }
        }

        // Android desktop navigation strip
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = DexColors.Surface,
            border = BorderStroke(1.dp, DexColors.Border)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                NavIconBtn(Icons.AutoMirrored.Rounded.ArrowBack, "Back") { a11y?.performGlobal("back") }
                NavIconBtn(Icons.Rounded.Home, "Home") { a11y?.performGlobal("home") }
                NavIconBtn(Icons.Rounded.Layers, "Recents") { a11y?.performGlobal("recents") }
                NavIconBtn(Icons.Rounded.Notifications, "Shade") { a11y?.performGlobal("notifications") }
                NavIconBtn(Icons.Rounded.Lock, "Lock") { a11y?.performGlobal("lock") }
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun NavIconBtn(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, label, tint = DexColors.TextPrimary)
        Text(label, fontSize = 10.sp, color = DexColors.TextSecondary)
    }
}
