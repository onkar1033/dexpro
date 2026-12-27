package com.dexpro.app

import android.app.Application
import com.dexpro.app.settings.DexPreferences
import com.dexpro.app.util.DexEventBus

class DexProApp : Application() {
    lateinit var preferences: DexPreferences
        private set

    override fun onCreate() {
        super.onCreate()
        preferences = DexPreferences(this)
        DexEventBus.log("System", "DexPro initialized — ready for 1080p60 stream & external display")
    }
}
