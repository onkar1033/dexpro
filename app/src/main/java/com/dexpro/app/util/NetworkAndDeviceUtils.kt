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

    fun getLocalIpv4Addresses(): List<String> {
        val results = mutableListOf<String>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback) continue
                val name = iface.name.lowercase()
                for (addr in iface.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        // Prioritize Wi-Fi / Ethernet / USB tether over cellular
                        if (name.startsWith("wlan") || name.startsWith("eth") || name.startsWith("rndis") || name.startsWith("ap")) {
                            results.add(0, ip)
                        } else {
                            results.add(ip)
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        return results.distinct()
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
