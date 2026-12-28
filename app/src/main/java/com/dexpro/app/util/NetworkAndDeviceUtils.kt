package com.dexpro.app.util

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecList
import android.os.Build
import android.view.Display
import com.dexpro.app.model.CodecCapabilityInfo
import com.dexpro.app.model.DisplaySummary
import com.dexpro.app.model.VideoCodec
import java.net.Inet4Address
import java.net.NetworkInterface

object NetworkAndDeviceUtils {

    data class InterfaceCandidate(
        val name: String,
        val ipv4: String
    )

    /**
     * Pure-Kotlin selector that ranks real reachable LAN / USB-tether / Hotspot IPv4 addresses
     * first and excludes cellular/CLAT (`192.0.0.x`, `rmnet*`, `v4-rmnet*`, `ccmni*`, `pdp*`, `tun*`).
     * Supports Samsung One UI interface names (`ncm*`, `swlan*`, `rndis*`, `usb*`, `eth*`, `wlan*`, `ap*`).
     */
    fun rankLocalIpv4Candidates(candidates: List<InterfaceCandidate>): List<String> {
        fun priority(nameRaw: String, ip: String): Int {
            val n = nameRaw.lowercase()
            // Never pick cellular / 464XLAT CLAT / dummy / VPN interfaces
            if (ip.startsWith("192.0.0.") || ip.startsWith("127.") || ip.startsWith("169.254.")) return -1
            if (n.contains("rmnet") || n.startsWith("ccmni") || n.startsWith("pdp") ||
                n.startsWith("seth") || n.startsWith("dummy") || n.startsWith("tun") ||
                n.startsWith("ppp") || n.startsWith("clat") || n.startsWith("v4-")
            ) return -1

            return when {
                // Wired USB tethering / Ethernet (Samsung One UI uses ncm0 / rndis0 / usb0)
                n.startsWith("ncm") || n.startsWith("rndis") || n.startsWith("usb") || n.startsWith("eth") -> 100
                // Mobile Hotspot (Samsung One UI uses swlan0)
                n.startsWith("swlan") || n.startsWith("ap") || n.startsWith("softap") -> 90
                // Wi-Fi LAN
                n.startsWith("wlan") || n.startsWith("wi-fi") -> 80
                // Private RFC1918 fallback on unknown local interface
                isPrivateLanIpv4(ip) -> 40
                else -> -1
            }
        }

        return candidates
            .mapNotNull { c ->
                val p = priority(c.name, c.ipv4)
                if (p < 0) null else (p to c.ipv4)
            }
            .sortedByDescending { it.first }
            .map { it.second }
            .distinct()
    }

    private fun isPrivateLanIpv4(ip: String): Boolean {
        val parts = ip.split(".").mapNotNull { it.toIntOrNull() }
        if (parts.size != 4) return false
        return parts[0] == 192 && parts[1] == 168 ||
            parts[0] == 10 ||
            parts[0] == 172 && parts[1] in 16..31
    }

    fun getLocalIpv4Addresses(): List<String> {
        val candidates = mutableListOf<InterfaceCandidate>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback) continue
                val name = iface.name ?: continue
                for (addr in iface.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        candidates.add(InterfaceCandidate(name, ip))
                    }
                }
            }
        } catch (_: Exception) {
        }
        return rankLocalIpv4Candidates(candidates)
    }

    fun getPrimaryUrl(port: Int): String {
        val ip = getLocalIpv4Addresses().firstOrNull() ?: "127.0.0.1"
        return "http://$ip:$port"
    }

    fun scanHardwareEncoders(): List<CodecCapabilityInfo> {
        val codecs = mutableListOf<CodecCapabilityInfo>()
        try {
            val list = MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
            for (info in list) {
                if (!info.isEncoder) continue
                for (type in info.supportedTypes) {
                    if (!type.equals(VideoCodec.H264.mimeType, true) &&
                        !type.equals(VideoCodec.HEVC.mimeType, true)
                    ) continue
                    val caps = try {
                        info.getCapabilitiesForType(type).videoCapabilities
                    } catch (_: Exception) {
                        null
                    } ?: continue
                    val hw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        info.isHardwareAccelerated
                    } else {
                        !info.name.lowercase().startsWith("omx.google.")
                    }
                    val supports1080p60 = try {
                        caps.areSizeAndRateSupported(1920, 1080, 60.0)
                    } catch (_: Exception) {
                        false
                    }
                    codecs.add(
                        CodecCapabilityInfo(
                            name = info.name,
                            mimeType = type,
                            isHardwareAccelerated = hw,
                            supports1080p60 = supports1080p60,
                            maxWidth = caps.supportedWidths.upper,
                            maxHeight = caps.supportedHeights.upper,
                            maxBitrateMbps = (caps.bitrateRange.upper / 1_000_000).coerceAtLeast(1)
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
        return codecs.sortedWith(
            compareByDescending<CodecCapabilityInfo> { it.isHardwareAccelerated }
                .thenByDescending { it.supports1080p60 }
                .thenBy { it.mimeType }
        )
    }

    fun getConnectedDisplays(context: Context): List<DisplaySummary> {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        return dm.displays.map { d ->
            val mode = d.mode
            DisplaySummary(
                displayId = d.displayId,
                name = d.name ?: "Display ${d.displayId}",
                width = mode.physicalWidth,
                height = mode.physicalHeight,
                refreshRate = mode.refreshRate,
                isExternal = d.displayId != Display.DEFAULT_DISPLAY
            )
        }
    }

    fun getFirstExternalDisplay(context: Context): Display? {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        return dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            .firstOrNull { it.displayId != Display.DEFAULT_DISPLAY }
            ?: dm.displays.firstOrNull { it.displayId != Display.DEFAULT_DISPLAY && it.state != Display.STATE_OFF }
    }
}
