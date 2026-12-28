package com.personal.fitcoach.domain.track

import com.personal.fitcoach.domain.sync.RecordParsers
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/** Titles, pace, speed and distance text for activities. Pure Kotlin, easy to test. */
object ActivityLabels {

    fun timeOfDay(startMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val hour = Instant.ofEpochMilli(startMs).atZone(zone).hour
        return when (hour) {
            in 5..11 -> "Morning"
            in 12..16 -> "Afternoon"
            in 17..20 -> "Evening"
            else -> "Night"
        }
    }

    /** Short activity noun for default titles: RUNNING -> Run, BIKING -> Ride. */
    fun activityNoun(type: String): String {
        val t = type.uppercase()
        return when {
            t.contains("RUN") -> "Run"
            t.contains("WALK") -> "Walk"
            t.contains("HIK") -> "Hike"
            t.contains("BIK") || t.contains("CYCL") -> "Ride"
            t.contains("SWIM") -> "Swim"
            else -> RecordParsers.prettyType(type)
        }
    }

    /** Default title like "Morning Run". */
    fun defaultTitle(type: String, startMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        "${timeOfDay(startMs, zone)} ${activityNoun(type)}"

    /** The user's note title first, then the source title, then the default title. */
    fun title(
        noteTitle: String?,
        customTitle: String?,
        type: String,
        startMs: Long,
        zone: ZoneId = ZoneId.systemDefault()
    ): String {
        noteTitle?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        customTitle?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        return defaultTitle(type, startMs, zone)
    }

    fun isCycling(type: String): Boolean {
        val t = type.uppercase()
        return t.contains("BIK") || t.contains("CYCL")
    }

    /** Running and walking types: here the 12 m/s GPS limit applies. */
    fun isRunOrWalkType(type: String): Boolean {
        val t = type.uppercase()
        return t.contains("RUN") || t.contains("WALK") || t.contains("HIK") || t.contains("TREADMILL")
    }

    /** Seconds per kilometre, or null when there is no distance or no duration. */
    fun paceSecPerKm(durationMs: Long?, distanceM: Double?): Double? {
        if (durationMs == null || durationMs <= 0L || distanceM == null || distanceM <= 0.0) return null
        return durationMs.toDouble() / distanceM
    }

    /** Kilometres per hour, or null when there is no distance or no duration. */
    fun speedKmh(durationMs: Long?, distanceM: Double?): Double? {
        if (durationMs == null || durationMs <= 0L || distanceM == null || distanceM <= 0.0) return null
        return distanceM * 3600.0 / durationMs
    }

    /** Formats seconds per kilometre as `m:ss /km`. */
    fun formatPace(secPerKm: Double): String {
        if (secPerKm <= 0.0 || !secPerKm.isFinite()) return "–"
        val total = Math.round(secPerKm)
        val minutes = total / 60
        val seconds = total % 60
        return String.format(Locale.UK, "%d:%02d /km", minutes, seconds)
    }

    fun formatSpeed(kmh: Double): String = String.format(Locale.UK, "%.1f km/h", kmh)

    fun formatDistanceKm(meters: Double, decimals: Int = 2): String =
        if (meters < 1000.0) {
            String.format(Locale.UK, "%.0f m", meters)
        } else {
            String.format(Locale.UK, "%.${decimals}f km", meters / 1000.0)
        }

    /** Short pace text for a chart axis: `m:ss`. */
    fun formatPaceShort(secPerKm: Double): String {
        if (secPerKm <= 0.0 || !secPerKm.isFinite()) return "–"
        val total = Math.round(secPerKm)
        return String.format(Locale.UK, "%d:%02d", total / 60, total % 60)
    }
}
