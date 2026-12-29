package com.example.allowlistbrowser

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.time.ZoneId
import kotlin.concurrent.thread

/** A single foreground fix, cancelled on stop. Neither the fix nor map queries leave the app. */
internal class ZoneFinder(context: Context) {
    private val app = context.applicationContext
    private val manager = app.getSystemService(LocationManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var listener: LocationListener? = null
    private var generation = 0

    fun permitted() = app.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun cancel() {
        generation++
        listener?.let { runCatching { manager?.removeUpdates(it) } }
        listener = null
        main.removeCallbacksAndMessages(null)
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION") // pre-30 LocationListener callbacks
    fun detect(done: (ZoneId?) -> Unit) {
        cancel()
        val manager = manager ?: return done(null)
        if (app.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED)
            return done(null)
        fun enabled(provider: String) = runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false)
        // AOSP devices without a network provider may need to wake the satellite provider.
        // On Android 12+ Android still limits the result to the granted approximate precision.
        val providers = buildList {
            if (Build.VERSION.SDK_INT >= 31 && enabled(LocationManager.FUSED_PROVIDER)) add(LocationManager.FUSED_PROVIDER)
            if (enabled(LocationManager.NETWORK_PROVIDER)) add(LocationManager.NETWORK_PROVIDER)
            else if (Build.VERSION.SDK_INT >= 31 && enabled(LocationManager.GPS_PROVIDER)) add(LocationManager.GPS_PROVIDER)
        }
        val request = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                if (listener !== this) return
                val age = SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos
                if (age !in 0..120_000_000_000L || !location.hasAccuracy()) return
                cancel()
                if (if (Build.VERSION.SDK_INT >= 31) location.isMock else location.isFromMockProvider) return done(null)
                val id = generation
                thread(name = "Offline time zone") {
                    val zone = runCatching {
                        app.assets.open("zone-map.bin").use {
                            ZoneMap(it).lookup(location.latitude, location.longitude, location.accuracy)
                        }
                    }.getOrNull()
                    main.post { if (generation == id && permitted()) done(zone) }
                }
            }
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }
        listener = request
        main.postDelayed({ cancel(); done(null) }, 12_000L)
        var registered = false
        for (provider in providers) {
            val result = runCatching {
                manager.requestLocationUpdates(provider, 0L, 0f, request, Looper.getMainLooper())
            }
            if (result.isSuccess) registered = true
        }
        if (!registered) { cancel(); done(null) }
    }
}
