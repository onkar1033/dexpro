package com.dexpro.app.util

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log

/**
 * Broadcasts DexPro on the local Wi-Fi/hotspot via mDNS (NSD `_http._tcp`) so
 * compatible browsers, laptops, and discovery tools can find it by friendly name.
 */
class NsdAdvertiser(context: Context) {

    private val nsdManager: NsdManager? =
        context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private var listener: NsdManager.RegistrationListener? = null
    private var registered = false

    fun start(port: Int, serviceName: String = "DexPro") {
        stop()
        val mgr = nsdManager ?: return
        val info = NsdServiceInfo().apply {
            this.serviceName = serviceName
            serviceType = "_http._tcp."
            setPort(port)
        }
        val regListener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                registered = true
                DexEventBus.log("Cast", "Advertising on LAN as '${serviceInfo.serviceName}' (port $port)")
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                registered = false
                Log.w(TAG, "NSD registration failed: $errorCode")
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                registered = false
            }

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "NSD unregistration failed: $errorCode")
            }
        }
        listener = regListener
        try {
            mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, regListener)
        } catch (e: Exception) {
            Log.w(TAG, "NSD unavailable: ${e.message}")
        }
    }

    fun stop() {
        val mgr = nsdManager ?: return
        val l = listener ?: return
        listener = null
        if (registered) {
            try {
                mgr.unregisterService(l)
            } catch (_: Exception) {
            }
        }
        registered = false
    }

    companion object {
        private const val TAG = "DexProNsd"
    }
}
