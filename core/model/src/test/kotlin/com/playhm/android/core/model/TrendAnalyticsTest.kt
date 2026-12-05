package com.playhm.android.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class TrendAnalyticsTest {

    // 2026-12-05 12:00:00 +08:00 = 2026-12-05T04:00:00Z
    private val anchorMs = 1_796_443_200_000L
    private val dayMs = 86_400_000L

    @Test
    fun `buildReadTrend buckets visits by Asia Shanghai date and sums 7d`() {
        val entries = listOf(
            HistoryEntry("https://a.com/1", "A1", anchorMs - 1_000L),
            HistoryEntry("https://a.com/2", "A2", anchorMs - 30_000L),
            HistoryEntry("https://a.com/3", "A3", anchorMs - 2 * dayMs),
            HistoryEntry("https://a.com/old", "Old", anchorMs - 10 * dayMs),
        )

        val points = TrendAnalytics.buildReadTrend(entries, anchorMs = anchorMs, days = 7)
        assertEquals(7, points.size)
        assertEquals(2, points.last().value)
        assertEquals(3, TrendAnalytics.sumTrend(points))
        assertEquals("2026-12-05", points.last().key)
    }

    @Test
    fun `buildCoinTrend sums coin deltas per Shanghai day`() {
        val records = listOf(
            CoinRecord(id = 1, coinCount = 15, date = anchorMs, desc = "", reason = "Sign in"),
            CoinRecord(id = 2, coinCount = 10, date = anchorMs - 3_600_000L, desc = "", reason = "Article"),
            CoinRecord(id = 3, coinCount = 20, date = anchorMs - dayMs, desc = "", reason = "Yesterday"),
        )

        val buckets = TrendAnalytics.buildCoinTrend(records, anchorMs = anchorMs, days = 7)
        assertEquals(7, buckets.size)
        assertEquals(25, buckets.last().value)
        assertEquals(20, buckets[buckets.size - 2].value)
        assertEquals("+45", TrendAnalytics.signedCoin(TrendAnalytics.sumTrend(buckets)))
    }

    @Test
    fun `AppSkin resolve falls back to NONE on unknown key`() {
        assertEquals(AppSkin.SPRING_FESTIVAL, AppSkin.resolve("spring-festival"))
        assertEquals(AppSkin.NONE, AppSkin.resolve("unknown-skin"))
        assertEquals(AppSkin.NONE, AppSkin.resolve(null))
    }
}
