package com.travel.tracker.service

import android.annotation.SuppressLint
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.*
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.location.*
import com.travel.tracker.R
import com.travel.tracker.data.LocationPoint
import com.travel.tracker.data.TravelDatabase
import com.travel.tracker.data.TravelSession
import com.travel.tracker.ui.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

class TrackingService : LifecycleService() {

    companion object {
        const val CHANNEL_ID = "travel_tracking_channel"
        const val NOTIFICATION_ID = 1001

        const val ACTION_START = "ACTION_START_TRACKING"
        const val ACTION_STOP  = "ACTION_STOP_TRACKING"

        const val BROADCAST_LOCATION = "com.travel.tracker.LOCATION_UPDATE"
        const val EXTRA_SPEED_KMH  = "speed_kmh"
        const val EXTRA_MAX_SPEED  = "max_speed_kmh"
        const val EXTRA_AVG_SPEED  = "avg_speed_kmh"
        const val EXTRA_DISTANCE_M = "distance_m"
        const val EXTRA_DURATION_S = "duration_s"
        const val EXTRA_LAT        = "lat"
        const val EXTRA_LON        = "lon"
        const val EXTRA_ACCURACY   = "accuracy"

        private const val UPDATE_INTERVAL_MS     = 1_000L  // 1 s
        private const val FASTEST_INTERVAL_MS    = 500L    // 0.5 s
        private const val MIN_DISPLACEMENT_METERS = 1f
    }

    private lateinit var fusedClient: FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback
    private lateinit var db: TravelDatabase
    private lateinit var wakeLock: PowerManager.WakeLock

    // @Volatile so the GPS callback (main thread) always sees the value written by the IO coroutine
    @Volatile private var currentSessionId: Long = -1L
    private var lastLocation: Location? = null
    private var totalDistanceM: Float = 0f
    private var maxSpeedKmh: Float = 0f
    private var speedSumKmh: Double = 0.0
    private var speedReadings: Int = 0
    private var sessionStartTime: Long = 0L

    override fun onCreate() {
        super.onCreate()
        db = TravelDatabase.getInstance(this)
        fusedClient = LocationServices.getFusedLocationProviderClient(this)
        acquireWakeLock()
        createNotificationChannel()
        setupLocationCallback()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_START -> startTracking()
            ACTION_STOP  -> stopTracking()
        }
        return START_STICKY
    }

    private fun startTracking() {
        // Reset all stats upfront so stale values are never visible
        currentSessionId = -1L
        totalDistanceM = 0f
        maxSpeedKmh = 0f
        speedSumKmh = 0.0
        speedReadings = 0
        lastLocation = null

        val notification = buildNotification("Acquiring GPS…", 0f, 0f, 0f)
        // Android 14+ requires the foreground service type to be specified explicitly
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        // Insert session in DB first, THEN start GPS — eliminates the race where
        // handleLocation() fires before currentSessionId is set.
        lifecycleScope.launch(Dispatchers.IO) {
            db.travelDao().getActiveSession()?.let { stale ->
                db.travelDao().updateSession(
                    stale.copy(isActive = false, endTime = System.currentTimeMillis())
                )
            }
            val session = TravelSession(startTime = System.currentTimeMillis())
            currentSessionId = db.travelDao().insertSession(session)
            sessionStartTime = System.currentTimeMillis()

            withContext(Dispatchers.Main) { startLocationUpdates() }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, UPDATE_INTERVAL_MS)
            .setMinUpdateIntervalMillis(FASTEST_INTERVAL_MS)
            .setMinUpdateDistanceMeters(MIN_DISPLACEMENT_METERS)
            .setWaitForAccurateLocation(false)
            .build()
        fusedClient.requestLocationUpdates(request, locationCallback, Looper.getMainLooper())
    }

    private fun stopTracking() {
        fusedClient.removeLocationUpdates(locationCallback)

        lifecycleScope.launch(Dispatchers.IO) {
            if (currentSessionId > 0) {
                val duration = (System.currentTimeMillis() - sessionStartTime) / 1000L
                val avgSpeed = if (speedReadings > 0) (speedSumKmh / speedReadings).toFloat() else 0f
                val count    = db.travelDao().getPointCount(currentSessionId)
                db.travelDao().updateSession(
                    TravelSession(
                        id = currentSessionId,
                        startTime = sessionStartTime,
                        endTime = System.currentTimeMillis(),
                        totalDistanceMeters = totalDistanceM,
                        maxSpeedKmh = maxSpeedKmh,
                        avgSpeedKmh = avgSpeed,
                        durationSeconds = duration,
                        pointCount = count,
                        isActive = false
                    )
                )
            }
        }

        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun setupLocationCallback() {
        locationCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                result.locations.lastOrNull()?.let { handleLocation(it) }
            }
        }
    }

    private fun handleLocation(location: Location) {
        if (currentSessionId < 0) return

        val speedMs  = if (location.hasSpeed() && location.speed >= 0f) location.speed else 0f
        val speedKmh = speedMs * 3.6f

        if (speedKmh > maxSpeedKmh) maxSpeedKmh = speedKmh

        if (speedKmh > 0.5f) {
            speedSumKmh += speedKmh
            speedReadings++
        }

        lastLocation?.let { prev ->
            val dist = prev.distanceTo(location)
            if (dist > 0.5f) totalDistanceM += dist
        }
        lastLocation = location

        val durationS    = (System.currentTimeMillis() - sessionStartTime) / 1000L
        val avgSpeedKmh  = if (speedReadings > 0) (speedSumKmh / speedReadings).toFloat() else 0f
        val sessionSnap  = currentSessionId  // capture before async work

        lifecycleScope.launch(Dispatchers.IO) {
            db.travelDao().insertPoint(
                LocationPoint(
                    sessionId = sessionSnap,
                    latitude  = location.latitude,
                    longitude = location.longitude,
                    altitude  = location.altitude,
                    speedMs   = speedMs,
                    accuracy  = location.accuracy,
                    timestamp = location.time
                )
            )
            db.travelDao().updateSession(
                TravelSession(
                    id = sessionSnap,
                    startTime = sessionStartTime,
                    totalDistanceMeters = totalDistanceM,
                    maxSpeedKmh  = maxSpeedKmh,
                    avgSpeedKmh  = avgSpeedKmh,
                    durationSeconds = durationS,
                    pointCount = speedReadings,
                    isActive = true
                )
            )
        }

        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .notify(NOTIFICATION_ID, buildNotification("Tracking route…", speedKmh, maxSpeedKmh, totalDistanceM))

        // setPackage() ensures the broadcast is only delivered within this app
        // — required for reliable delivery when RECEIVER_NOT_EXPORTED is used
        sendBroadcast(Intent(BROADCAST_LOCATION).apply {
            setPackage(packageName)
            putExtra(EXTRA_SPEED_KMH,  speedKmh)
            putExtra(EXTRA_MAX_SPEED,  maxSpeedKmh)
            putExtra(EXTRA_AVG_SPEED,  avgSpeedKmh)
            putExtra(EXTRA_DISTANCE_M, totalDistanceM)
            putExtra(EXTRA_DURATION_S, durationS)
            putExtra(EXTRA_LAT,        location.latitude)
            putExtra(EXTRA_LON,        location.longitude)
            putExtra(EXTRA_ACCURACY,   location.accuracy)
        })
    }

    private fun buildNotification(status: String, speed: Float, maxSpeed: Float, distance: Float): Notification {
        val tapIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, TrackingService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val distKm = distance / 1000f
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Travel Tracker")
            .setContentText("$status | ${speed.roundToInt()} km/h")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "$status\n" +
                    "Speed: ${speed.roundToInt()} km/h  |  Max: ${maxSpeed.roundToInt()} km/h\n" +
                    "Distance: ${"%.2f".format(distKm)} km"
                )
            )
            .setSmallIcon(R.drawable.ic_tracking)
            .setContentIntent(tapIntent)
            .addAction(R.drawable.ic_stop, "Stop", stopIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID, "Location Tracking", NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Persistent notification while tracking travel"
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .createNotificationChannel(channel)
    }

    private fun acquireWakeLock() {
        wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TravelTracker::TrackingWakeLock")
        wakeLock.acquire(12 * 60 * 60 * 1000L)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::wakeLock.isInitialized && wakeLock.isHeld) wakeLock.release()
        fusedClient.removeLocationUpdates(locationCallback)
    }
}
