package com.playhm.android.core.model

import com.playhm.android.core.common.clock.PlayHmTime

/**
 * Coin & Reading 7-day trend aggregation
 * (1:1 parity with `next-play-hm/src/lib/wan/coin-trend.ts` and `src/lib/history.ts`).
 */

data class TrendBarPoint(
    /** YYYY-MM-DD in Asia/Shanghai */
    val key: String,
    /** MM-DD short label */
    val label: String,
    /** Daily aggregated value */
    val value: Int,
)

object TrendAnalytics {
    const val DEFAULT_TREND_DAYS = 7

    fun buildCoinTrend(
        records: List<CoinRecord>,
        anchorMs: Long,
        days: Int = DEFAULT_TREND_DAYS,
    ): List<TrendBarPoint> {
        val totals = HashMap<String, Int>()
        for (record in records) {
            if (record.date <= 0L) continue
            val key = PlayHmTime.formatDayKey(record.date)
            totals[key] = (totals[key] ?: 0) + record.coinCount
        }
        return PlayHmTime.daySlots(anchorMs, days).map { slot ->
            TrendBarPoint(
                key = slot.key,
                label = slot.label,
                value = totals[slot.key] ?: 0,
            )
        }
    }

    fun buildReadTrend(
        entries: List<HistoryEntry>,
        anchorMs: Long,
        days: Int = DEFAULT_TREND_DAYS,
    ): List<TrendBarPoint> {
        val counts = HashMap<String, Int>()
        for (entry in entries) {
            if (entry.visitedAt <= 0L) continue
            val key = PlayHmTime.formatDayKey(entry.visitedAt)
            counts[key] = (counts[key] ?: 0) + 1
        }
        return PlayHmTime.daySlots(anchorMs, days).map { slot ->
            TrendBarPoint(
                key = slot.key,
                label = slot.label,
                value = counts[slot.key] ?: 0,
            )
        }
    }

    fun sumTrend(points: List<TrendBarPoint>): Int = points.sumOf { it.value }

    fun signedCoin(value: Int): String = when {
        value == 0 -> "0"
        value > 0 -> "+$value"
        else -> value.toString()
    }
}
