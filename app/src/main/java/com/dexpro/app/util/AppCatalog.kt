package com.dexpro.app.util

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.dexpro.app.model.DesktopAppInfo

object AppCatalog {

    fun loadLaunchableApps(context: Context): List<DesktopAppInfo> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
        return resolveInfos
            .filter { it.activityInfo.packageName != context.packageName }
            .map { info ->
                val pkg = info.activityInfo.packageName
                DesktopAppInfo(
                    packageName = pkg,
                    label = info.loadLabel(pm).toString(),
                    category = categorize(pkg)
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    fun launchApp(context: Context, packageName: String, adjacentWindow: Boolean = true): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (adjacentWindow) {
            intent.addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        }
        return try {
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            // Fallback without multi-window flags for apps that disallow adjacent launch
            try {
                val fallback = context.packageManager.getLaunchIntentForPackage(packageName)
                    ?: return false
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(fallback)
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    private fun categorize(pkg: String): String {
        val p = pkg.lowercase()
        return when {
            p.contains("chrome") || p.contains("browser") || p.contains("firefox") || p.contains("edge") -> "Browser"
            p.contains("youtube") || p.contains("netflix") || p.contains("spotify") || p.contains("video") || p.contains("vlc") -> "Media"
            p.contains("whatsapp") || p.contains("telegram") || p.contains("discord") || p.contains("slack") || p.contains("gmail") || p.contains("mail") -> "Comms"
            p.contains("office") || p.contains("docs") || p.contains("sheets") || p.contains("notes") || p.contains("pdf") || p.contains("drive") -> "Work"
            p.contains("files") || p.contains("myfiles") || p.contains("explorer") || p.contains("settings") -> "System"
            else -> "App"
        }
    }
}
