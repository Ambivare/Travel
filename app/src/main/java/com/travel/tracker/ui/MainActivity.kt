package com.travel.tracker.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.*
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import com.travel.tracker.R
import com.travel.tracker.databinding.ActivityMainBinding
import com.travel.tracker.service.TrackingService
import com.travel.tracker.utils.FormatUtils
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.compass.CompassOverlay
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var fusedClient: FusedLocationProviderClient

    private lateinit var locationOverlay: MyLocationNewOverlay
    private var polyline: Polyline? = null
    private val routePoints = mutableListOf<GeoPoint>()
    private var isTracking = false
    private var followLocation = true

    // ── Broadcast receiver ────────────────────────────────────────────────────

    private val locationReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            if (intent.action != TrackingService.BROADCAST_LOCATION) return
            val speedKmh  = intent.getFloatExtra(TrackingService.EXTRA_SPEED_KMH, 0f)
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

    // ── Permission launchers ──────────────────────────────────────────────────

    private val locationPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val fineGranted = results[Manifest.permission.ACCESS_FINE_LOCATION] == true
        if (fineGranted) {
            locationOverlay.enableMyLocation()
            checkBackgroundPermission()
        } else {
            Toast.makeText(this, "Location permission is required for tracking", Toast.LENGTH_LONG).show()
        }
    }

    private val backgroundPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* optional — tracking works while screen is on without it */ }

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* optional — service runs without notification permission */ }

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Configuration.getInstance().load(this, getSharedPreferences("osmdroid", MODE_PRIVATE))
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        fusedClient = LocationServices.getFusedLocationProviderClient(this)
        setupMap()
        setupButtons()
        requestPermissionsIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        binding.map.onResume()
        if (hasLocationPermission()) locationOverlay.enableMyLocation()

        // ContextCompat.registerReceiver handles the API 33+ flag requirement
        // correctly on all API levels ≥ 26 — do NOT call the raw 3-arg
        // registerReceiver(receiver, filter, flags) which only exists from API 33.
        ContextCompat.registerReceiver(
            this,
            locationReceiver,
            IntentFilter(TrackingService.BROADCAST_LOCATION),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onPause() {
        super.onPause()
        binding.map.onPause()
        locationOverlay.disableMyLocation()
        unregisterReceiver(locationReceiver)
    }

    // ── Map setup ─────────────────────────────────────────────────────────────

    private fun setupMap() {
        binding.map.apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(15.0)
        }

        locationOverlay = MyLocationNewOverlay(GpsMyLocationProvider(this), binding.map).apply {
            runOnFirstFix {
                runOnUiThread {
                    binding.map.controller.animateTo(myLocation)
                    binding.map.controller.setZoom(17.0)
                }
            }
        }
        binding.map.overlays.add(locationOverlay)
        binding.map.overlays.add(CompassOverlay(this, binding.map).apply { enableCompass() })
    }

    // ── Buttons ───────────────────────────────────────────────────────────────

    private fun setupButtons() {
        binding.btnStartStop.setOnClickListener {
            if (isTracking) stopTracking() else startTracking()
        }
        binding.btnHistory.setOnClickListener {
            startActivity(Intent(this, HistoryActivity::class.java))
        }
        binding.btnCenterMap.setOnClickListener {
            followLocation = true
            centerMapOnMyLocation()
        }
    }

    // Center map — try overlay location first; fall back to FusedLocationProvider
    // because locationOverlay.myLocation is null until the GPS overlay itself gets a fix.
    @SuppressLint("MissingPermission")
    private fun centerMapOnMyLocation() {
        val overlayLoc = locationOverlay.myLocation
        if (overlayLoc != null) {
            binding.map.controller.animateTo(overlayLoc)
            binding.map.controller.setZoom(17.0)
            return
        }

        if (!hasLocationPermission()) { requestPermissionsIfNeeded(); return }

        fusedClient.lastLocation.addOnSuccessListener { loc ->
            if (loc != null) {
                val gp = GeoPoint(loc.latitude, loc.longitude)
                binding.map.controller.animateTo(gp)
                binding.map.controller.setZoom(17.0)
                // Seed the overlay so it appears immediately
                locationOverlay.onLocationChanged(loc, null)
            } else {
                Toast.makeText(this, "Acquiring GPS signal…", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ── Tracking control ──────────────────────────────────────────────────────

    private fun startTracking() {
        if (!hasLocationPermission()) { requestPermissionsIfNeeded(); return }

        isTracking = true
        routePoints.clear()
        polyline?.let { binding.map.overlays.remove(it) }
        polyline = null

        updateTrackingUI(true)
        resetStats()

        ContextCompat.startForegroundService(
            this,
            Intent(this, TrackingService::class.java).apply { action = TrackingService.ACTION_START }
        )
    }

    private fun stopTracking() {
        isTracking = false
        updateTrackingUI(false)
        startService(Intent(this, TrackingService::class.java).apply {
            action = TrackingService.ACTION_STOP
        })
    }

    private fun updateTrackingUI(tracking: Boolean) {
        binding.btnStartStop.text = if (tracking) "STOP" else "START"
        binding.btnStartStop.setBackgroundColor(
            getColor(if (tracking) R.color.red_stop else R.color.green_start)
        )
        binding.trackingIndicator.visibility = if (tracking) View.VISIBLE else View.GONE
        binding.statsCard.visibility = if (tracking) View.VISIBLE else View.GONE
    }

    // ── Stats ─────────────────────────────────────────────────────────────────

    private fun resetStats() {
        binding.tvSpeed.text    = "0"
        binding.tvMaxSpeed.text = "0 km/h"
        binding.tvAvgSpeed.text = "0 km/h"
        binding.tvDistance.text = "0 m"
        binding.tvDuration.text = "0:00"
    }

    private fun updateStats(speed: Float, maxSpeed: Float, avgSpeed: Float, distM: Float, durationS: Long) {
        binding.tvSpeed.text    = speed.toInt().toString()
        binding.tvMaxSpeed.text = FormatUtils.formatSpeed(maxSpeed)
        binding.tvAvgSpeed.text = FormatUtils.formatSpeed(avgSpeed)
        binding.tvDistance.text = FormatUtils.formatDistance(distM)
        binding.tvDuration.text = FormatUtils.formatDuration(durationS)
    }

    private fun addRoutePoint(point: GeoPoint) {
        routePoints.add(point)

        if (polyline == null) {
            polyline = Polyline(binding.map).apply {
                outlinePaint.color       = getColor(R.color.polyline_color)
                outlinePaint.strokeWidth = 8f
                outlinePaint.alpha       = 220
                isGeodesic               = true
            }
            binding.map.overlays.add(polyline)
        }

        polyline!!.setPoints(routePoints.toList())
        if (followLocation) binding.map.controller.animateTo(point)
        binding.map.invalidate()
    }

    // ── Permissions ───────────────────────────────────────────────────────────

    private fun requestPermissionsIfNeeded() {
        // Notification permission (Android 13+) is asked separately — do NOT
        // bundle it with location permissions, or the batch result will return
        // false for the whole group when the user denies notifications.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        if (!hasLocationPermission()) {
            locationPermLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        } else {
            checkBackgroundPermission()
        }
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
