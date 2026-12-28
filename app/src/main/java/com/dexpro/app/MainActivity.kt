package com.dexpro.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.core.content.ContextCompat
import com.dexpro.app.desktop.DexDesktopActivity
import com.dexpro.app.model.StreamMode
import com.dexpro.app.service.DexForegroundService
import com.dexpro.app.shizuku.ShizukuBridge
import com.dexpro.app.ui.screens.DesktopScreen
import com.dexpro.app.ui.screens.DiagnosticsScreen
import com.dexpro.app.ui.screens.HomeScreen
import com.dexpro.app.ui.screens.SettingsScreen
import com.dexpro.app.ui.screens.TrackpadScreen
import com.dexpro.app.ui.theme.DexColors
import com.dexpro.app.ui.theme.DexProTheme
import com.dexpro.app.util.DexEventBus

private data class NavTab(val label: String, val icon: ImageVector)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DexEventBus.setCurrentActivity(this)
        enableEdgeToEdge()
        val prefs = (application as DexProApp).preferences
        if (prefs.config.value.keepScreenAwake) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        setContent {
            DexProTheme {
                DexProRoot(activity = this)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        DexEventBus.setCurrentActivity(this)
    }

    override fun onDestroy() {
        if (DexEventBus.getCurrentActivity() === this) {
            DexEventBus.setCurrentActivity(null)
        }
        super.onDestroy()
    }
}

@Composable
private fun DexProRoot(activity: Activity) {
    val prefs = remember { (activity.application as DexProApp).preferences }
    val config by prefs.config.collectAsState()
    val telemetry by DexEventBus.telemetry.collectAsState()
    val desktopConnected by DexEventBus.activeDesktopAttached.collectAsState()
    val logs by DexEventBus.logs.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) }
    var shizukuStatus by remember { mutableStateOf(ShizukuBridge.inspectStatus(activity)) }

    val runtimePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {}

    val projectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val svcIntent = Intent(activity, DexForegroundService::class.java).apply {
                action = DexForegroundService.ACTION_START_STREAM
                putExtra(DexForegroundService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(DexForegroundService.EXTRA_RESULT_DATA, result.data)
            }
            ContextCompat.startForegroundService(activity, svcIntent)
        }
    }

    LaunchedEffect(Unit) {
        val toRequest = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            toRequest.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            toRequest.add(Manifest.permission.RECORD_AUDIO)
        }
        if (toRequest.isNotEmpty()) runtimePermLauncher.launch(toRequest.toTypedArray())
    }

    val launchFullscreenDex: () -> Unit = {
        activity.startActivity(Intent(activity, DexDesktopActivity::class.java))
    }

    val startStream: () -> Unit = {
        if (config.streamMode == StreamMode.DESKTOP) {
            val svcIntent = Intent(activity, DexForegroundService::class.java).apply {
                action = DexForegroundService.ACTION_START_DESKTOP_STREAM
            }
            ContextCompat.startForegroundService(activity, svcIntent)
        } else {
            val mgr = activity.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projectionLauncher.launch(mgr.createScreenCaptureIntent())
        }
    }

    val stopStream: () -> Unit = {
        activity.startService(Intent(activity, DexForegroundService::class.java).apply {
            action = DexForegroundService.ACTION_STOP_STREAM
        })
    }

    val launchExternalDesktop: () -> Unit = {
        ContextCompat.startForegroundService(
            activity,
            Intent(activity, DexForegroundService::class.java).apply {
                action = DexForegroundService.ACTION_START_EXTERNAL_DESKTOP
            }
        )
    }

    val tabs = remember {
        listOf(
            NavTab("DeX", Icons.Rounded.Cast),
            NavTab("Apps", Icons.Rounded.DesktopWindows),
            NavTab("Trackpad", Icons.Rounded.TouchApp),
            NavTab("Settings", Icons.Rounded.Settings),
            NavTab("Diag", Icons.Rounded.MonitorHeart)
        )
    }

    Scaffold(
        containerColor = DexColors.Background,
        bottomBar = {
            NavigationBar(containerColor = DexColors.Surface) {
                tabs.forEachIndexed { idx, tab ->
                    NavigationBarItem(
                        selected = selectedTab == idx,
                        onClick = { selectedTab = idx },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = DexColors.Cyan,
                            selectedTextColor = DexColors.Cyan,
                            indicatorColor = DexColors.Cyan.copy(alpha = 0.14f),
                            unselectedIconColor = DexColors.TextSecondary,
                            unselectedTextColor = DexColors.TextSecondary
                        )
                    )
                }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (selectedTab) {
                0 -> HomeScreen(
                    config = config,
                    telemetry = telemetry,
                    shizukuStatus = shizukuStatus,
                    onLaunchFullscreenDex = launchFullscreenDex,
                    onSelectStreamMode = { mode -> prefs.update { it.copy(streamMode = mode) } },
                    onStartStream = startStream,
                    onStopStream = stopStream,
                    onLaunchExternalDesktop = launchExternalDesktop,
                    onSelectPreset = { preset -> prefs.applyPreset(preset) },
                    onOpenTrackpad = { selectedTab = 2 },
                    onOpenDesktop = { selectedTab = 1 }
                )
                1 -> DesktopScreen()
                2 -> TrackpadScreen(desktopConnected = desktopConnected)
                3 -> SettingsScreen(
                    config = config,
                    shizukuStatus = shizukuStatus,
                    onUpdateConfig = { transform -> prefs.update(transform) },
                    onRegeneratePin = { prefs.regeneratePin() },
                    onRefreshShizuku = { shizukuStatus = ShizukuBridge.inspectStatus(activity) }
                )
                4 -> DiagnosticsScreen(logs = logs)
            }
        }
    }
}
