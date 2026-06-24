package com.travel.tracker.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "travel_sessions")
data class TravelSession(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startTime: Long,
    val endTime: Long = 0L,
    val totalDistanceMeters: Float = 0f,
    val maxSpeedKmh: Float = 0f,
    val avgSpeedKmh: Float = 0f,
    val durationSeconds: Long = 0L,
    val pointCount: Int = 0,
    val isActive: Boolean = true
)
