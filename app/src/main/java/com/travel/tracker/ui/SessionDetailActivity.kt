package com.travel.tracker.ui

import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.travel.tracker.data.LocationPoint
import com.travel.tracker.data.TravelDatabase
import com.travel.tracker.databinding.ActivitySessionDetailBinding
import com.travel.tracker.utils.FormatUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline

class SessionDetailActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_SESSION_ID = "session_id"
    }

    private lateinit var binding: ActivitySessionDetailBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Configuration.getInstance().load(this, getSharedPreferences("osmdroid", MODE_PRIVATE))
        binding = ActivitySessionDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)

        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        val sessionId = intent.getLongExtra(EXTRA_SESSION_ID, -1L)
        if (sessionId < 0) { finish(); return }

        setupMap()
        loadSession(sessionId)
    }

    override fun onResume() { super.onResume(); binding.map.onResume() }
    override fun onPause()  { super.onPause();  binding.map.onPause()  }
    override fun onSupportNavigateUp(): Boolean { finish(); return true }

    private fun setupMap() {
        binding.map.apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
        }
    }

    private fun loadSession(sessionId: Long) {
        val db = TravelDatabase.getInstance(this)
        lifecycleScope.launch {
            val session = withContext(Dispatchers.IO) { db.travelDao().getSession(sessionId) } ?: return@launch
            val points  = withContext(Dispatchers.IO) { db.travelDao().getPointsForSession(sessionId) }

            supportActionBar?.title = FormatUtils.formatDate(session.startTime)

            binding.tvDetailDate.text     = FormatUtils.formatDate(session.startTime)
            binding.tvDetailDuration.text = FormatUtils.formatDuration(session.durationSeconds)
            binding.tvDetailDistance.text = FormatUtils.formatDistance(session.totalDistanceMeters)
            binding.tvDetailMaxSpeed.text = FormatUtils.formatSpeed(session.maxSpeedKmh)
            binding.tvDetailAvgSpeed.text = FormatUtils.formatSpeed(session.avgSpeedKmh)
            binding.tvDetailPoints.text   = "${points.size} GPS points"

            if (points.size >= 2) drawRoute(points)
        }
    }

    private fun drawRoute(points: List<LocationPoint>) {
        val geoPoints = points.map { GeoPoint(it.latitude, it.longitude) }

        val polyline = Polyline(binding.map).apply {
            setPoints(geoPoints)
            outlinePaint.color = getColor(com.travel.tracker.R.color.polyline_color)
            outlinePaint.strokeWidth = 8f
            outlinePaint.alpha = 220
            isGeodesic = true
        }

        // Start marker
        val startMarker = Marker(binding.map).apply {
            position = geoPoints.first()
            title = "Start"
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            icon = getDrawable(com.travel.tracker.R.drawable.ic_marker_start)
        }

        // End marker
        val endMarker = Marker(binding.map).apply {
            position = geoPoints.last()
            title = "End"
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            icon = getDrawable(com.travel.tracker.R.drawable.ic_marker_end)
        }

        binding.map.overlays.addAll(listOf(polyline, startMarker, endMarker))

        // Fit map to route
        val box = BoundingBox.fromGeoPoints(geoPoints)
        binding.map.post {
            binding.map.zoomToBoundingBox(box.increaseByScale(1.2f), true)
        }
        binding.map.invalidate()
    }
}
