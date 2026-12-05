package com.playhm.android.core.common.clock

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Clock & time formatting utilities (1:1 parity with `next-play-hm/src/lib/format/time.ts`).
 *
 * Fixed to `Asia/Shanghai` timezone so daily buckets for coin trend & reading trend
 * are deterministic regardless of device local timezone.
 */
fun interface Clock {
    fun nowMillis(): Long

    companion object {
        val System: Clock = Clock { java.lang.System.currentTimeMillis() }
    }
}

object PlayHmTime {
    val SHANGHAI_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")

    private val DAY_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US).withZone(SHANGHAI_ZONE)

    private val MONTH_DAY_TIME_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.US).withZone(SHANGHAI_ZONE)

    private val LABEL_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MM-dd", Locale.US)

    data class DaySlot(
        /** YYYY-MM-DD in Asia/Shanghai */
        val key: String,
        /** MM-DD short bar label */
        val label: String,
    )

    /** Millisecond epoch -> YYYY-MM-DD in Asia/Shanghai */
    fun formatDayKey(epochMillis: Long): String =
        DAY_FORMATTER.format(Instant.ofEpochMilli(epochMillis))

    /** Millisecond epoch -> MM-DD HH:mm in Asia/Shanghai */
    fun formatMonthDayTime(epochMillis: Long): String =
        MONTH_DAY_TIME_FORMATTER.format(Instant.ofEpochMilli(epochMillis))

    /**
     * Generates [days] ascending natural-day slots ending at the Shanghai day of [anchorMs].
     * Returns empty list when [days] < 1.
     */
    fun daySlots(anchorMs: Long, days: Int): List<DaySlot> {
        if (days < 1) return emptyList()
        val safeAnchor = if (anchorMs > 0L) anchorMs else java.lang.System.currentTimeMillis()
        val anchorDate = Instant.ofEpochMilli(safeAnchor).atZone(SHANGHAI_ZONE).toLocalDate()
        return ((days - 1) downTo 0).map { offset ->
            val date: LocalDate = anchorDate.minusDays(offset.toLong())
            DaySlot(
                key = date.toString(),
                label = date.format(LABEL_FORMATTER),
            )
        }
    }
}
