package com.travel.tracker.utils

import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.roundToInt

object FormatUtils {

    fun formatSpeed(kmh: Float): String = "${kmh.roundToInt()} km/h"

    fun formatDistance(meters: Float): String = when {
        meters < 1000f -> "${meters.roundToInt()} m"
        else -> "${"%.2f".format(meters / 1000f)} km"
    }

    fun formatDuration(seconds: Long): String {
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return when {
            h > 0 -> "%d:%02d:%02d".format(h, m, s)
            else  -> "%d:%02d".format(m, s)
        }
    }

    fun formatDate(epochMillis: Long): String =
        SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault()).format(Date(epochMillis))

    fun formatTime(epochMillis: Long): String =
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(epochMillis))
}
