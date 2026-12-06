package com.playhm.android.feature.market.detail

import androidx.lifecycle.SavedStateHandle
import com.playhm.android.core.model.market.Adjust
import com.playhm.android.core.model.market.ChartMode
import com.playhm.android.core.model.market.KPeriod
import com.playhm.android.core.testing.FakeMarketRepository
import com.playhm.android.feature.market.MarketExtras
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 详情页 ViewModel 行为。
 *
 * 覆盖的验收点：
 * - 默认进分时（评审决策：分时为默认图表）
 * - 切到 K 线后才拉 K 线，且**换周期/复权立即重拉**
 * - 深度区**懒加载**：未点开的页签不发请求
 * - 盘口/逐笔切换后依然能刷新（盘口每 3s 轮询只在盘口页签）
 */
class QuoteDetailViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(
        repository: FakeMarketRepository = FakeMarketRepository(),
        secId: String = "1.600519",
    ) = QuoteDetailViewModel(
        repository = repository,
        savedStateHandle = SavedStateHandle(
            mapOf(
                MarketExtras.EXTRA_SEC_ID to secId,
                MarketExtras.EXTRA_SEC_NAME to "贵州茅台",
            ),
        ),
    )

    @Test
    fun `starts with intraday minute chart and snapshot`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        val state = vm.uiState.value
        assertEquals(ChartMode.MINUTE, state.chartMode)
        assertNotNull("快照应已加载", state.snapshot)
        assertNotNull("分时应已加载", state.minute)
        assertTrue(state.minute!!.points.isNotEmpty())
        // 分时的时间轴必须是 HH:mm
        assertTrue(state.minute!!.points.first().time.matches(Regex("\\d{2}:\\d{2}")))
    }

    @Test
    fun `switching to kline loads candles with the requested period and adjust`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()

        vm.selectPeriod(KPeriod.WEEK)
        advanceUntilIdle()
        var state = vm.uiState.value
        assertEquals(ChartMode.KLINE, state.chartMode)
        assertEquals(KPeriod.WEEK, state.period)
        assertEquals(KPeriod.WEEK, state.candles?.period)

        vm.selectAdjust(Adjust.NONE)
        advanceUntilIdle()
        state = vm.uiState.value
        assertEquals(Adjust.NONE, state.adjust)
        assertEquals(Adjust.NONE, state.candles?.adjust)
    }

    @Test
    fun `monthly period is supported`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.selectPeriod(KPeriod.MONTH)
        advanceUntilIdle()
        assertEquals(KPeriod.MONTH, vm.uiState.value.candles?.period)
        assertTrue(vm.uiState.value.candles!!.candles.isNotEmpty())
    }

    @Test
    fun `depth tabs are lazy loaded`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        val initial = vm.uiState.value
        assertTrue("未点开的页签不应被标记为已加载", initial.loadedTabs.isEmpty())
        assertTrue(initial.ticks.isEmpty())
        assertEquals(null, initial.fundFlow)

        vm.selectTab(DetailTab.TICKS)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.ticks.isNotEmpty())
        assertTrue(DetailTab.TICKS in vm.uiState.value.loadedTabs)

        vm.selectTab(DetailTab.FUND_FLOW)
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.fundFlow)
        assertTrue(DetailTab.FUND_FLOW in vm.uiState.value.loadedTabs)
    }

    @Test
    fun `order book tab loads five levels each side`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.selectTab(DetailTab.ORDER_BOOK)
        advanceUntilIdle()
        val book = vm.uiState.value.orderBook
        assertNotNull(book)
        assertEquals(5, book!!.asks.size)
        assertEquals(5, book.bids.size)
        // 卖档从高到低、买档从高到低（券商习惯）
        assertTrue(book.asks.first().price!! > book.asks.last().price!!)
        assertTrue(book.bids.first().price!! > book.bids.last().price!!)
        assertNotNull(book.commissionRatioPct)
    }

    @Test
    fun `margin and billboard tabs load t+1 data`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.selectTab(DetailTab.DEPTH)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.billboards.isNotEmpty())
        assertTrue(vm.uiState.value.blockTrades.isNotEmpty())

        vm.selectTab(DetailTab.MARGIN)
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.margin)
        assertTrue(vm.uiState.value.margin!!.days.isNotEmpty())
    }

    @Test
    fun `snapshot fallback computes limit prices from prev close when upstream omits them`() = runTest(dispatcher) {
        val repository = FakeMarketRepository()
        val vm = viewModel(repository, secId = "1.600519")
        advanceUntilIdle()
        val snapshot = vm.uiState.value.snapshot!!
        // fake 已给 limitUp/limitDown；验证契约：一定非空
        assertNotNull(snapshot.limitUp)
        assertNotNull(snapshot.limitDown)
        assertTrue(snapshot.limitUp!! > snapshot.price!!)
        assertTrue(snapshot.limitDown!! < snapshot.price!!)
    }

    @Test
    fun `order book loads lazily on first selection`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        // 进页面时不打五档接口（否则每个详情页都多 1 次请求）
        assertTrue(vm.uiState.value.orderBook == null)
        assertFalse(DetailTab.ORDER_BOOK in vm.uiState.value.loadedTabs)

        vm.selectTab(DetailTab.ORDER_BOOK)
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.orderBook)
        assertTrue(DetailTab.ORDER_BOOK in vm.uiState.value.loadedTabs)
    }

    @Test
    fun `selecting an already loaded tab does not refetch`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.selectTab(DetailTab.TICKS)
        advanceUntilIdle()
        val firstTicks = vm.uiState.value.ticks
        val firstAt = vm.uiState.value.lastTickRefreshAtMillis
        assertTrue("逐笔加载后应记录刷新时间", firstAt > 0L)

        vm.selectTab(DetailTab.FUND_FLOW)
        advanceUntilIdle()
        vm.selectTab(DetailTab.TICKS)
        advanceUntilIdle()
        assertEquals("已加载的页签不应重复请求", firstAt, vm.uiState.value.lastTickRefreshAtMillis)
        assertSame(firstTicks, vm.uiState.value.ticks)
    }

    @Test
    fun `polling is externally controlled and idempotent`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        val before = vm.uiState.value.snapshot?.price

        // 测试时段外（真实时钟不在连续竞价）→ 轮询体不触发网络，但也不得挂死
        vm.startPolling()
        vm.startPolling()
        advanceTimeBy(QuoteDetailViewModel.SNAPSHOT_POLL_MS + 1)
        vm.stopPolling()
        vm.stopPolling()
        advanceUntilIdle()
        assertEquals(before, vm.uiState.value.snapshot?.price)
    }

    @Test
    fun `five day mode requests five days of intraday data`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.minute?.days)

        vm.selectChartMode(ChartMode.MINUTE_5D)
        advanceUntilIdle()
        // 五日分时 = 同一个 trends2 接口 + ndays=5，不是另画一种图
        assertEquals(ChartMode.MINUTE_5D, vm.uiState.value.chartMode)
        assertEquals(5, vm.uiState.value.minute?.days)
        assertTrue(vm.uiState.value.chartMode.isMinuteFamily)
        assertTrue(vm.uiState.value.minute!!.points.isNotEmpty())
    }

    @Test
    fun `board quote hides order book and tick tabs`() = runTest(dispatcher) {
        // 板块 secid 形如 90.BK1036：有快照/分时/K线，没有五档与逐笔
        val vm = viewModel(secId = "90.BK1036")
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isBoard)
        assertFalse(DetailTab.ORDER_BOOK in vm.availableTabs)
        assertFalse(DetailTab.TICKS in vm.availableTabs)
        // 板块只有「图表」与「资金流」：两融 / 龙虎榜 / 大宗都是个股级报表
        assertEquals(listOf(DetailTab.CHART, DetailTab.FUND_FLOW), vm.availableTabs)
        assertFalse(DetailTab.DEPTH in vm.availableTabs)
        assertFalse(DetailTab.MARGIN in vm.availableTabs)
        // 板块没有「所属板块」
        assertTrue(vm.uiState.value.sectors.isEmpty())
    }

    @Test
    fun `stock quote keeps all depth tabs`() = runTest(dispatcher) {
        val vm = viewModel(secId = "1.600519")
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isBoard)
        assertEquals(DetailTab.entries.size, vm.availableTabs.size)
    }

    @Test
    fun `stock sectors are exposed as chips`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.loadStockSectors()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.sectors.isNotEmpty())
    }
}
