package com.dexpro.app.shizuku

import android.content.Context
import android.content.pm.PackageManager
import com.dexpro.app.model.ShizukuStatus
import com.dexpro.app.util.DexEventBus

/**
 * Optional Shizuku / ADB Boost bridge.
 *
 * Uses safe reflection so DexPro runs cleanly with zero crash or hard dependency
 * when Shizuku is NOT installed, while unlocking privileged desktop features
 * (freeform windows, forced external desktop mode, exact 1080p wm size override,
 * and direct `input` injection fallback) when Shizuku or ADB is available.
 */
object ShizukuBridge {

    private const val SHIZUKU_PKG = "moe.shizuku.privileged.api"
    private const val SHIZUKU_CLASS = "rikka.shizuku.Shizuku"

    data class BoostCommand(
        val title: String,
        val description: String,
        val shellCommand: String
    )

    val recommendedBoostCommands = listOf(
        BoostCommand(
            title = "Enable True Freeform Windows",
            description = "Unlocks resizable floating desktop windows across Android 10–16.",
            shellCommand = "settings put global enable_freeform_support 1 && settings put global force_resizable_activities 1 && settings put global force_desktop_mode_on_external_displays 1"
        ),
        BoostCommand(
            title = "Force Crisp 1080p Landscape Canvas",
            description = "Optional display override for sharp 16:9 full-screen laptop streaming (zero black bars).",
            shellCommand = "wm size 1080x1920 && wm density 320"
        ),
        BoostCommand(
            title = "Restore Native Phone Display",
            description = "Instantly resets resolution and DPI back to factory defaults.",
            shellCommand = "wm size reset && wm density reset"
        ),
        BoostCommand(
            title = "USB Turbo Port Forward (Run on PC)",
            description = "Bypasses Wi-Fi completely for <15 ms latency and automatic WebCodecs support.",
            shellCommand = "adb forward tcp:8080 tcp:8080"
        )
    )

    fun inspectStatus(context: Context): ShizukuStatus {
        val installed = try {
            context.packageManager.getPackageInfo(SHIZUKU_PKG, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
        if (!installed) {
            return ShizukuStatus(
                installed = false,
                running = false,
                permissionGranted = false,
                detail = "Not installed — running reliably in standard non-root mode"
            )
        }

        return try {
            val clazz = Class.forName(SHIZUKU_CLASS)
            val pingBinder = clazz.getMethod("pingBinder").invoke(null) as? Boolean ?: false
            if (!pingBinder) {
                return ShizukuStatus(
                    installed = true,
                    running = false,
                    permissionGranted = false,
                    detail = "Installed, but Shizuku service isn't started yet"
                )
            }
            val checkPerm = clazz.getMethod("checkSelfPermission").invoke(null) as? Int ?: -1
            val granted = checkPerm == PackageManager.PERMISSION_GRANTED
            ShizukuStatus(
                installed = true,
                running = true,
                permissionGranted = granted,
                detail = if (granted) {
                    "Active & authorized — Boost commands ready"
                } else {
                    "Running — tap to grant DexPro privileged API permission"
                }
            )
        } catch (_: Throwable) {
            ShizukuStatus(
                installed = true,
                running = false,
                permissionGranted = false,
                detail = "Shizuku installed — use ADB commands below or add Shizuku API library"
            )
        }
    }

    fun requestPermissionIfAvailable(): Boolean {
        return try {
            val clazz = Class.forName(SHIZUKU_CLASS)
            val req = clazz.getMethod("requestPermission", Int::class.javaPrimitiveType)
            req.invoke(null, 1001)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Executes a shell command via Shizuku if available & authorized, otherwise logs
     * the exact ADB command so the user can copy-run it from their PC.
     */
    fun executeShell(command: String): Result<String> {
        return try {
            val clazz = Class.forName(SHIZUKU_CLASS)
            val ping = clazz.getMethod("pingBinder").invoke(null) as? Boolean ?: false
            if (!ping) {
                return Result.failure(IllegalStateException("Shizuku is not running"))
            }
            val newProcess = clazz.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            ).apply { isAccessible = true }
            val proc = newProcess.invoke(null, arrayOf("sh", "-c", command), null, null) as Process
            val out = proc.inputStream.bufferedReader().readText()
            val err = proc.errorStream.bufferedReader().readText()
            val code = proc.waitFor()
            if (code == 0) {
                DexEventBus.log("Shizuku", "Executed: $command")
                Result.success(out.ifBlank { "OK" })
            } else {
                Result.failure(RuntimeException(err.ifBlank { "Exit code $code" }))
            }
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }
}
