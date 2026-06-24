package com.travel.tracker.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface TravelDao {

    // ── Sessions ──────────────────────────────────────────────────────────────

    @Insert
    suspend fun insertSession(session: TravelSession): Long

    @Update
    suspend fun updateSession(session: TravelSession)

    @Query("SELECT * FROM travel_sessions ORDER BY startTime DESC")
    fun getAllSessions(): Flow<List<TravelSession>>

    @Query("SELECT * FROM travel_sessions WHERE id = :id")
    suspend fun getSession(id: Long): TravelSession?

    @Query("SELECT * FROM travel_sessions WHERE isActive = 1 LIMIT 1")
    suspend fun getActiveSession(): TravelSession?

    @Query("DELETE FROM travel_sessions WHERE id = :id")
    suspend fun deleteSession(id: Long)

    @Query("DELETE FROM travel_sessions")
    suspend fun deleteAllSessions()

    // ── Location points ───────────────────────────────────────────────────────

    @Insert
    suspend fun insertPoint(point: LocationPoint): Long

    @Query("SELECT * FROM location_points WHERE sessionId = :sessionId ORDER BY timestamp ASC")
    suspend fun getPointsForSession(sessionId: Long): List<LocationPoint>

    @Query("SELECT * FROM location_points WHERE sessionId = :sessionId ORDER BY timestamp ASC")
    fun getPointsForSessionFlow(sessionId: Long): Flow<List<LocationPoint>>

    @Query("SELECT COUNT(*) FROM location_points WHERE sessionId = :sessionId")
    suspend fun getPointCount(sessionId: Long): Int

    @Query("DELETE FROM location_points WHERE sessionId = :sessionId")
    suspend fun deletePointsForSession(sessionId: Long)
}
