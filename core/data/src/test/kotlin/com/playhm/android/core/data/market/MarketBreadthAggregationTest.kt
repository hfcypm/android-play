package com.playhm.android.core.data.market

import com.playhm.android.core.data.repository.DefaultMarketRepository
import com.playhm.android.core.model.market.QuoteRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 涨跌分布的本地聚合 + 交易时段判定。
 *
 * 这两块都是**纯函数**，而且是「京市兜底口径」与「盘后长 TTL」两个设计点的实现基础。
 */
class MarketBreadthAggregationTest {

    private fun row(code: String, pct: Double?, price: Double? = 10.0) = QuoteRow(
        secId = "0.$code",
        code = code,
        name = "测试$code",
        price = price,
        changePct = pct,
        changeAmount = null,
        amountYuan = null,
        turnoverPct = null,
        volumeRatio = null,
        amplitudePct = null,
        fundFlowYuan = null,
        limitUp = null,
        limitDown = null,
    )

    @Test
    fun `aggregate counts up down and flat buckets`() {
        val rows = listOf(
            row("000001", 10.0), // 涨停
            row("000002", 3.4),
            row("000003", 0.2),
            row("000004", 0.0), // 平
            row("000005", -2.6),
            row("000006", -10.0), // 跌停
            row("000007", null, price = null), // 停牌：不参与统计
        )
        val breadth = DefaultMarketRepository.aggregateBreadth(rows, limitPct = 10)
        // 10% / 3.4% / 0.2% = 3 涨；-2.6 / -10 = 2 跌；0.0 = 1 平；停牌不参与
        assertEquals(3, breadth.upCount)
        assertEquals(2, breadth.downCount)
        assertEquals(1, breadth.flatCount)
        assertEquals(1, breadth.limitUpCount)
        assertEquals(1, breadth.limitDownCount)
        assertEquals(6, breadth.totalCount)
        assertTrue(breadth.local)
        // 21 个桶：-10..10
        assertEquals(21, breadth.buckets.size)
        assertEquals(-10, breadth.buckets.first().pct)
        assertEquals(10, breadth.buckets.last().pct)
    }

    @Test
    fun `aggregate uses 20 and 30 percent bucket ranges for chiNext and BSE`() {
        val rows = listOf(row("300750", 20.0), row("830799", 30.0))
        val chiNext = DefaultMarketRepository.aggregateBreadth(rows, limitPct = 20)
        val bse = DefaultMarketRepository.aggregateBreadth(rows, limitPct = 30)
        assertEquals(41, chiNext.buckets.size)
        assertEquals(61, bse.buckets.size)
        // 20% 模块里只有 300750 是涨停；830799 涨 30% 在创业板不可能出现，
        // 不能因为「超过 20」就算涨停（否则与 20 档的柱子数对不上）
        assertEquals(1, chiNext.limitUpCount)
        // 30% 模块里只有 830799 落在 30 档；300750 的 20% 不是北交所的涨停线
        assertEquals(1, bse.limitUpCount)
    }

    @Test
    fun `bucketOf rounds to nearest integer and clamps`() {
        assertEquals(3, DefaultMarketRepository.bucketOf(3.4))
        assertEquals(4, DefaultMarketRepository.bucketOf(3.6))
        assertEquals(-3, DefaultMarketRepository.bucketOf(-3.4))
        assertEquals(-30, DefaultMarketRepository.bucketOf(-99.0))
        assertEquals(30, DefaultMarketRepository.bucketOf(99.0))
    }

    @Test
    fun `empty list produces zero breadth without NaN ratio`() {
        val breadth = DefaultMarketRepository.aggregateBreadth(emptyList(), 10)
        assertEquals(0, breadth.totalCount)
        assertEquals(0.0, breadth.upRatioPct, 1e-9)
    }
}
