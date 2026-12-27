package com.dexpro.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dexpro.app.DexProApp
import com.dexpro.app.model.DesktopAppInfo
import com.dexpro.app.ui.theme.DexColors
import com.dexpro.app.util.AppCatalog

@Composable
fun DesktopScreen() {
    val context = LocalContext.current
    val prefs = remember { (context.applicationContext as DexProApp).preferences }
    val allApps = remember { AppCatalog.loadLaunchableApps(context) }
    var pinned by remember { mutableStateOf(prefs.getPinnedPackages()) }
    var query by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("All") }

    val categories = remember(allApps) {
        listOf("All") + allApps.map { it.category }.distinct().sorted()
    }
    val filtered = remember(allApps, query, selectedCategory) {
        allApps.filter { app ->
            val matchCat = selectedCategory == "All" || app.category == selectedCategory
            val matchQ = query.isBlank() || app.label.contains(query, ignoreCase = true)
            matchCat && matchQ
        }
    }
    val pinnedApps = remember(allApps, pinned) {
        pinned.mapNotNull { pkg -> allApps.firstOrNull { it.packageName == pkg } }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(listOf(Color(0xFF071122), DexColors.Background))
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text("Desktop Shell", fontWeight = FontWeight.Bold, fontSize = 20.sp, color = DexColors.TextPrimary)
                Text("Tap to launch in multi-window • Pin favorites to monitor dock", fontSize = 11.sp, color = DexColors.TextSecondary)
            }
        }

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            leadingIcon = { Icon(Icons.Rounded.Search, null, tint = DexColors.TextSecondary) },
            placeholder = { Text("Search ${allApps.size} installed apps…", fontSize = 13.sp) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            categories.forEach { cat ->
                FilterChip(
                    selected = selectedCategory == cat,
                    onClick = { selectedCategory = cat },
                    label = { Text(cat, fontSize = 12.sp) }
                )
            }
        }

        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(filtered, key = { it.packageName }) { app ->
                val isPinned = pinned.contains(app.packageName)
                AppTileCard(
                    app = app,
                    isPinned = isPinned,
                    onLaunch = { AppCatalog.launchApp(context, app.packageName, adjacentWindow = true) },
                    onTogglePin = {
                        val next = if (isPinned) pinned - app.packageName else pinned + app.packageName
                        pinned = next
                        prefs.setPinnedPackages(next)
                    }
                )
            }
        }

        // Bottom DeX Dock Preview
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Color(0xE60B1324),
            border = BorderStroke(1.dp, DexColors.Border)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("DOCK", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = DexColors.Cyan)
                val dockList = if (pinnedApps.isNotEmpty()) pinnedApps else allApps.take(5)
                dockList.forEach { app ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = DexColors.SurfaceElevated,
                        modifier = Modifier.clickable {
                            AppCatalog.launchApp(context, app.packageName, adjacentWindow = true)
                        }
                    ) {
                        Text(
                            app.label.take(10),
                            fontSize = 11.sp,
                            color = DexColors.TextPrimary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(2.dp))
    }
}

@Composable
private fun AppTileCard(
    app: DesktopAppInfo,
    isPinned: Boolean,
    onLaunch: () -> Unit,
    onTogglePin: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onLaunch),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = DexColors.Surface),
        border = BorderStroke(1.dp, if (isPinned) DexColors.Cyan.copy(0.45f) else DexColors.Border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(DexColors.Cyan.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    app.label.take(2).uppercase(),
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = DexColors.Cyan
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    app.label,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = DexColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(app.category, fontSize = 10.sp, color = DexColors.TextSecondary)
            }
            IconButton(onClick = onTogglePin, modifier = Modifier.size(28.dp)) {
                Icon(
                    Icons.Rounded.PushPin,
                    "Pin to Dock",
                    tint = if (isPinned) DexColors.Cyan else DexColors.TextSecondary.copy(alpha = 0.4f),
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}
