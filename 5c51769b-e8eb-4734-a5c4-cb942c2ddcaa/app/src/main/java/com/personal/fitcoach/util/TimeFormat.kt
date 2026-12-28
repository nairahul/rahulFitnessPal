package com.personal.fitcoach.util

import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Date, time and duration formatting in the phone's time zone. */
object TimeFormat {
    private val dateTimeFormatter = DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm", Locale.UK)
    private val fileNameFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.UK)

    fun dateTime(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        dateTimeFormatter.format(Instant.ofEpochMilli(epochMs).atZone(zone))

    fun fileStamp(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        fileNameFormatter.format(Instant.ofEpochMilli(epochMs).atZone(zone))

    /** Compact duration: `1 h 02 min 05 s`, `42 min 10 s`, `18 s`. */
    fun duration(ms: Long): String {
        if (ms < 0) return ms.toString()
        val totalSeconds = ms / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return when {
            hours > 0 -> String.format(Locale.UK, "%d h %02d min %02d s", hours, minutes, seconds)
            minutes > 0 -> String.format(Locale.UK, "%d min %02d s", minutes, seconds)
            else -> String.format(Locale.UK, "%d s", seconds)
        }
    }

    /** Short duration: `1:02:05`, `42:10`, `0:18`. */
    fun durationShort(ms: Long): String {
        if (ms <= 0L) return "0:00"
        val totalSeconds = ms / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format(Locale.UK, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.UK, "%d:%02d", minutes, seconds)
        }
    }

    fun zoneLabel(zone: ZoneId = ZoneId.systemDefault(), at: Instant = Instant.now()): String {
        val offset: ZoneOffset = zone.rules.getOffset(at)
        val totalMinutes = offset.totalSeconds / 60
        val sign = if (totalMinutes < 0) "-" else "+"
        val abs = kotlin.math.abs(totalMinutes)
        return String.format(Locale.UK, "%s (UTC%s%02d:%02d)", zone.id, sign, abs / 60, abs % 60)
    }

    fun offsetMinutes(zone: ZoneId = ZoneId.systemDefault(), at: Instant = Instant.now()): Int =
        zone.rules.getOffset(at).totalSeconds / 60

    /** Rounds a Float to at most one decimal place for display. */
    fun decimal(value: Float): String = String.format(Locale.UK, "%.1f", value)

    fun decimal(value: Double): String = String.format(Locale.UK, "%.1f", value)

}
