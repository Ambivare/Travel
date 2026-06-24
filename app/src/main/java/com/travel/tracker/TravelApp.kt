package com.travel.tracker

import android.app.Application
import org.osmdroid.config.Configuration

class TravelApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Configure OSMDroid user agent and cache
        Configuration.getInstance().apply {
            userAgentValue = packageName
            load(this@TravelApp, getSharedPreferences("osmdroid", MODE_PRIVATE))
        }
    }
}
