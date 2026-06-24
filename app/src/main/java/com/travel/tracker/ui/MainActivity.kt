package com.travel.tracker.ui

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.travel.tracker.R
import com.travel.tracker.databinding.ActivityMainBinding
import com.travel.tracker.service.TrackingService
import com.travel.tracker.utils.FormatUtils
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.compass.CompassOverlay
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    // Map overlays
    private lateinit var locationOverlay: MyLocationNewOverlay
    private var polyline: Polyline? = null
    private var routePoints = mutableListOf<GeoPoint>()
    private var isTracking = false
    private var followLocation = true

    // Broadcast receiver for live stats
    private val locationReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            if (intent.action != TrackingService.BROADCAST_LOCATION) return

            val speedKmh = intent.getFloatExtra(TrackingService.EXTRA_SPEED_KMH, 0f)
            val maxSpeed  = intent.getFloatExtra(TrackingService.EXTRA_MAX_SPEED, 0f)
            val avgSpeed  = intent.getFloatExtra(TrackingService.EXTRA_AVG_SPEED, 0f)
            val distM     = intent.getFloatExtra(TrackingService.EXTRA_DISTANCE_M, 0f)
            val durationS = intent.getLongExtra(TrackingService.EXTRA_DURATION_S, 0L)
            val lat       = intent.getDoubleExtra(TrackingService.EXTRA_LAT, 0.0)
            val lon       = intent.getDoubleExtra(TrackingService.EXTRA_LON, 0.0)

            updateStats(speedKmh, maxSpeed, avgSpeed, distM, durationS)
            addRoutePoint(GeoPoint(lat, lon))
        }
    }

    // Permission launchers
    private val permissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.all { it.value }) {
            checkBackgroundPermission()
        } else {
            Toast.makeText(this, "Location permissions required for tracking", Toast.LENGTH_LONG).show()
        }
    }

    private val backgroundPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            Toast.makeText(this, "Background location recommended for continuous tracking", Toast.LENGTH_LONG).show()
        }
    }

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* notification permission result — continue regardless */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Configuration.getInstance().load(this, getSharedPreferences("osmdroid", MODE_PRIVATE))
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupMap()
        setupButtons()
        requestPermissions()
    }

    override fun onResume() {
        super.onResume()
        binding.map.onResume()
        locationOverlay.enableMyLocation()
        registerReceiver(
            locationReceiver,
            IntentFilter(TrackingService.BROADCAST_LOCATION),
            RECEIVER_NOT_EXPORTED
        )
    }

    override fun onPause() {
        super.onPause()
        binding.map.onPause()
        locationOverlay.disableMyLocation()
        unregisterReceiver(locationReceiver)
    }

    // ── Map setup ──────────────────────────────────────────────────────────────

    private fun setupMap() {
        binding.map.apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(17.0)
        }

        locationOverlay = MyLocationNewOverlay(GpsMyLocationProvider(this), binding.map).apply {
            enableMyLocation()
            enableFollowLocation()
            runOnFirstFix {
                runOnUiThread {
                    binding.map.controller.animateTo(myLocation)
                }
            }
        }

        val compass = CompassOverlay(this, binding.map).apply { enableCompass() }

        binding.map.overlays.addAll(listOf(locationOverlay, compass))
    }

    // ── Buttons ────────────────────────────────────────────────────────────────

    private fun setupButtons() {
        binding.btnStartStop.setOnClickListener {
            if (isTracking) stopTracking() else startTracking()
        }

        binding.btnHistory.setOnClickListener {
            startActivity(Intent(this, HistoryActivity::class.java))
        }

        binding.btnCenterMap.setOnClickListener {
            locationOverlay.myLocation?.let { binding.map.controller.animateTo(it) }
            followLocation = true
        }
    }

    // ── Tracking control ───────────────────────────────────────────────────────

    private fun startTracking() {
        if (!hasLocationPermission()) {
            requestPermissions()
            return
        }
        isTracking = true
        routePoints.clear()
        polyline?.let { binding.map.overlays.remove(it) }
        polyline = null

        updateTrackingUI(true)
        resetStats()

        val intent = Intent(this, TrackingService::class.java).apply {
            action = TrackingService.ACTION_START
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun stopTracking() {
        isTracking = false
        updateTrackingUI(false)
        startService(Intent(this, TrackingService::class.java).apply {
            action = TrackingService.ACTION_STOP
        })
    }

    private fun updateTrackingUI(tracking: Boolean) {
        if (tracking) {
            binding.btnStartStop.text = "STOP"
            binding.btnStartStop.setBackgroundColor(getColor(R.color.red_stop))
            binding.trackingIndicator.visibility = View.VISIBLE
            binding.statsCard.visibility = View.VISIBLE
        } else {
            binding.btnStartStop.text = "START"
            binding.btnStartStop.setBackgroundColor(getColor(R.color.green_start))
            binding.trackingIndicator.visibility = View.GONE
        }
    }

    // ── Stats & polyline ───────────────────────────────────────────────────────

    private fun resetStats() {
        binding.tvSpeed.text = "0"
        binding.tvMaxSpeed.text = "0"
        binding.tvAvgSpeed.text = "0"
        binding.tvDistance.text = "0 m"
        binding.tvDuration.text = "0:00"
    }

    private fun updateStats(speed: Float, maxSpeed: Float, avgSpeed: Float, distM: Float, durationS: Long) {
        binding.tvSpeed.text = speed.toInt().toString()
        binding.tvMaxSpeed.text = FormatUtils.formatSpeed(maxSpeed)
        binding.tvAvgSpeed.text = FormatUtils.formatSpeed(avgSpeed)
        binding.tvDistance.text = FormatUtils.formatDistance(distM)
        binding.tvDuration.text = FormatUtils.formatDuration(durationS)
    }

    private fun addRoutePoint(point: GeoPoint) {
        routePoints.add(point)

        if (polyline == null) {
            polyline = Polyline(binding.map).apply {
                outlinePaint.color = getColor(R.color.polyline_color)
                outlinePaint.strokeWidth = 8f
                outlinePaint.alpha = 220
                isGeodesic = true
            }
            binding.map.overlays.add(polyline)
        }

        polyline!!.setPoints(routePoints.toList())

        if (followLocation) {
            binding.map.controller.animateTo(point)
        }

        binding.map.invalidate()
    }

    // ── Permissions ────────────────────────────────────────────────────────────

    private fun requestPermissions() {
        val needed = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        permissionsLauncher.launch(needed.toTypedArray())
    }

    private fun checkBackgroundPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            backgroundPermLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }
    }

    private fun hasLocationPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
}
