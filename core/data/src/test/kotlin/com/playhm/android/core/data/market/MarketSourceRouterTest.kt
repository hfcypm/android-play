package com.playhm.android.core.data.market

import com.playhm.android.core.common.error.WanError
import com.playhm.android.core.common.result.AppResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 主备源路由与冷却（`docs/07 §4.5`）。
 *
 * 这几条规则是线上容错的核心，任何一条改了都要同步改这里的断言。
 */
class MarketSourceRouterTest {

    private lateinit var router: MarketSourceRouter

    @Before
    fun setUp() {
        router = MarketSourceRouter()
    }

    @Test
    fun `primary success does not touch fallback`() = runTest {
        var fallbackCalls = 0
        val result = router.route(
            capability = MarketCapability.QUOTE_LIST,
            primary = { "em" },
            fallback = { fallbackCalls++; "tx" },
        )
        assertEquals("em", (result as AppResult.Success).data.value)
        assertEquals(MarketSourceName.EASTMONEY, result.data.source)
        assertEquals(0, fallbackCalls)
    }

    @Test
    fun `network failure falls back to secondary`() = runTest {
        val result = router.route(
            capability = MarketCapability.QUOTE_SNAPSHOT,
            primary = { throw WanError.network("boom") },
            fallback = { "tx" },
        )
        assertEquals("tx", (result as AppResult.Success).data.value)
        assertEquals(MarketSourceName.TENCENT, result.data.source)
    }

    @Test
    fun `client error does NOT fall back - upstream param bug must stay visible`() = runTest {
        var fallbackCalls = 0
        val result = router.route(
            capability = MarketCapability.QUOTE_LIST,
            primary = { throw WanError.fromStatus(403) },
            fallback = { fallbackCalls++; "tx" },
        )
        assertTrue(result is AppResult.Error)
        assertEquals(0, fallbackCalls)
    }

    @Test
    fun `parse failure falls back because upstream schema may have changed`() = runTest {
        val result = router.route(
            capability = MarketCapability.MINUTE,
            primary = { throw WanError.parse("bad json") },
            fallback = { "tx-minute" },
        )
        assertEquals("tx-minute", (result as AppResult.Success).data.value)
    }

    @Test
    fun `no fallback propagates primary error`() = runTest {
        val result = router.route(
            capability = MarketCapability.KLINE,
            primary = { throw WanError.timeout() },
            fallback = null,
        )
        assertTrue(result is AppResult.Error)
        assertEquals(com.playhm.android.core.common.error.WanErrorKind.TIMEOUT, (result as AppResult.Error).error.kind)
    }

    @Test
    fun `three consecutive failures cool down the capability`() = runTest {
        var now = 1_000_000L
        repeat(MarketSourceRouter.FAILURE_THRESHOLD) {
            router.route(
                capability = MarketCapability.FUND_FLOW,
                primary = { throw WanError.network("down") },
                fallback = null,
                nowMillis = { now },
            )
        }
        val health = router.diagnosticsSnapshot(now).first { it.capability == MarketCapability.FUND_FLOW }
        assertTrue("连续失败 ${health.consecutiveFailures} 次后应进入冷却", health.coolingDown)
        assertTrue(health.cooldownRemainMs > 0)

        // 冷却期内即使主源恢复也优先走备源（省一次必然失败的请求）
        var primaryCalls = 0
        val result = router.route(
            capability = MarketCapability.FUND_FLOW,
            primary = { primaryCalls++; "em" },
            fallback = { "tx" },
            nowMillis = { now },
        )
        assertEquals("tx", (result as AppResult.Success).data.value)
        assertEquals(0, primaryCalls)
    }

    @Test
    fun `success resets the failure counter`() = runTest {
        var now = 5_000_000L
        repeat(2) {
            router.route(
                capability = MarketCapability.BREADTH,
                primary = { throw WanError.network("down") },
                fallback = null,
                nowMillis = { now },
            )
        }
        router.route(
            capability = MarketCapability.BREADTH,
            primary = { "ok" },
            fallback = null,
            nowMillis = { now },
        )
        val health = router.diagnosticsSnapshot(now).first { it.capability == MarketCapability.BREADTH }
        assertEquals(0, health.consecutiveFailures)
        assertTrue(!health.coolingDown)
    }

    @Test
    fun `cooldown expires after five minutes`() = runTest {
        var now = 9_000_000L
        repeat(MarketSourceRouter.FAILURE_THRESHOLD) {
            router.route(
                capability = MarketCapability.SECTOR_LIST,
                primary = { throw WanError.network("down") },
                fallback = null,
                nowMillis = { now },
            )
        }
        now += MarketSourceRouter.COOLDOWN_MS + 1
        var primaryCalls = 0
        val result = router.route(
            capability = MarketCapability.SECTOR_LIST,
            primary = { primaryCalls++; "em" },
            fallback = null,
            nowMillis = { now },
        )
        assertEquals("em", (result as AppResult.Success).data.value)
        assertEquals(1, primaryCalls)
        val health = router.diagnosticsSnapshot(now).first { it.capability == MarketCapability.SECTOR_LIST }
        assertTrue(!health.coolingDown)
    }

    @Test
    fun `capabilities are cooled down independently`() = runTest {
        val now = 3_000_000L
        repeat(MarketSourceRouter.FAILURE_THRESHOLD) {
            router.route(
                capability = MarketCapability.TICKS,
                primary = { throw WanError.network("down") },
                fallback = null,
                nowMillis = { now },
            )
        }
        val ticks = router.diagnosticsSnapshot(now).first { it.capability == MarketCapability.TICKS }
        val margin = router.diagnosticsSnapshot(now).first { it.capability == MarketCapability.MARGIN }
        assertTrue(ticks.coolingDown)
        assertTrue(!margin.coolingDown)
        assertNull(margin.lastError)
    }
}
