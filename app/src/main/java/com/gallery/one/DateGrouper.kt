package com.gallery.one

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object DateGrouper {

    const val SEVEN_DAYS_MS = 7L * 24L * 60L * 60L * 1000L
    private const val DAY_MS = 24L * 60L * 60L * 1000L

    fun buildTimeline(
        items: List<MediaItem>,
        todayLabel: String,
        yesterdayLabel: String,
        nowMs: Long = System.currentTimeMillis()
    ): List<TimelineEntry> {
        if (items.isEmpty()) return emptyList()

        val cal = Calendar.getInstance()
        cal.timeInMillis = nowMs
        val currentYear = cal.get(Calendar.YEAR)
        val todayStartMs = dayStartMillis(cal, nowMs)
        cal.timeInMillis = todayStartMs
        cal.add(Calendar.DAY_OF_YEAR, -1)
        val yesterdayStartMs = dayStartMillis(cal, cal.timeInMillis)

        val fmtThisYear = SimpleDateFormat("EEE, d MMM", Locale.getDefault())
        val fmtOtherYear = SimpleDateFormat("d MMM yyyy", Locale.getDefault())

        val result = ArrayList<TimelineEntry>(items.size + items.size / 4)
        var currentDayKey = Long.MIN_VALUE
        var headerPos = -1
        var groupCount = 0

        for (index in items.indices) {
            val item = items[index]
            val itemMs = if (item.isTrashed && item.trashedAtMs > 0L) item.trashedAtMs else item.dateTakenMs
            val dayStart = dayStartMillis(cal, itemMs)

            if (dayStart != currentDayKey) {
                if (headerPos >= 0) {
                    val prev = result[headerPos] as TimelineEntry.DateHeader
                    result[headerPos] = prev.copy(count = groupCount)
                }
                currentDayKey = dayStart
                groupCount = 0
                cal.timeInMillis = dayStart
                val year = cal.get(Calendar.YEAR)
                val title = when (dayStart) {
                    todayStartMs -> todayLabel
                    yesterdayStartMs -> yesterdayLabel
                    else -> {
                        val date = Date(dayStart)
                        if (year == currentYear) fmtThisYear.format(date) else fmtOtherYear.format(date)
                    }
                }
                headerPos = result.size
                result.add(TimelineEntry.DateHeader(dayStart, title, 0))
            }

            groupCount++
            result.add(TimelineEntry.MediaTile(item, index))
        }

        if (headerPos >= 0) {
            val prev = result[headerPos] as TimelineEntry.DateHeader
            result[headerPos] = prev.copy(count = groupCount)
        }

        return result
    }

    private fun dayStartMillis(cal: Calendar, timeMs: Long): Long {
        cal.timeInMillis = timeMs
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    fun formatDuration(durationMs: Long): String {
        val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
        val hours = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs)
        } else {
            String.format(Locale.US, "%d:%02d", mins, secs)
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.2f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }

    fun daysLeft(trashedAtMs: Long, nowMs: Long = System.currentTimeMillis()): Int {
        if (trashedAtMs <= 0L) return 7
        val elapsed = (nowMs - trashedAtMs).coerceAtLeast(0L)
        val remaining = (SEVEN_DAYS_MS - elapsed).coerceAtLeast(0L)
        return ((remaining + DAY_MS - 1L) / DAY_MS).toInt().coerceIn(0, 7)
    }

    fun daysLeftFromExpiry(expiresAtMs: Long, nowMs: Long = System.currentTimeMillis()): Int {
        val remaining = (expiresAtMs - nowMs).coerceAtLeast(0L)
        return ((remaining + DAY_MS - 1L) / DAY_MS).toInt().coerceIn(0, 365)
    }

    fun daysLeftForItem(item: MediaItem, nowMs: Long = System.currentTimeMillis()): Int {
        if (item.isSystemTrashed && item.expiresAtMs > 0L) {
            return daysLeftFromExpiry(item.expiresAtMs, nowMs)
        }
        return daysLeft(item.trashedAtMs, nowMs)
    }
}
