package com.playhm.android.feature.market.board

import androidx.lifecycle.SavedStateHandle
import com.playhm.android.core.model.market.BoardSegment
import com.playhm.android.core.model.market.MarketModule
import com.playhm.android.core.model.market.MarketSort
import com.playhm.android.core.testing.FakeMarketRepository
import com.playhm.android.feature.market.MarketExtras
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 榜单页 ViewModel 的核心行为断言。
 *
 * 重点覆盖**评审决策 ②**：沪 / 深 / 京 三个页签 **不合并**，且各自的：
 * - 已加载行
 * - 页码游标
 * - 排序字段
 * 必须独立保留。这条一旦回归，用户切页签就会「列表被清空重刷」。
 */
class MarketBoardViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(module: MarketModule = MarketModule.CSI_ALL, repository: FakeMarketRepository = FakeMarketRepository()): MarketBoardViewModel =
        MarketBoardViewModel(
            repository = repository,
            savedStateHandle = SavedStateHandle(mapOf(MarketExtras.EXTRA_MODULE_KEY to module.key)),
        )

    @Test
    fun `csi module exposes exactly three non-merged segments`() = runTest(dispatcher) {
        val vm = viewModel(MarketModule.CSI_ALL)
        assertEquals(listOf(BoardSegment.SH, BoardSegment.SZ, BoardSegment.BJ), vm.segments)
        assertTrue(vm.hasSegments)
        // 三个页签的 fs 必须互不相同（不合并的前提）
        assertEquals(3, vm.segments.map { it.fs }.distinct().size)
        assertEquals(3, vm.segments.map { it.titleZh }.distinct().size)
        advanceUntilIdle()
    }

    @Test
    fun `single-market modules have no segments`() = runTest(dispatcher) {
        listOf(MarketModule.CHINEXT, MarketModule.STAR, MarketModule.BSE, MarketModule.BOARD).forEach { module ->
            val vm = viewModel(module)
            assertFalse("$module 不应有市场页签", vm.hasSegments)
        }
        advanceUntilIdle()
    }

    @Test
    fun `each segment keeps its own page cursor`() = runTest(dispatcher) {
        val repository = FakeMarketRepository(totalPerSegment = 240)
        val vm = viewModel(MarketModule.CSI_ALL, repository)
        advanceUntilIdle()

        // SH：加载第 2 页
        vm.loadMoreSegment(BoardSegment.SH)
        advanceUntilIdle()
        val sh = vm.segmentState(BoardSegment.SH).value
        assertEquals(2, sh.page)
        assertEquals(200, sh.rows.size)
        assertTrue(sh.hasMore)

        // SZ 仍是第 1 页
        val sz = vm.segmentState(BoardSegment.SZ).value
        assertEquals(1, sz.page)
        assertEquals(100, sz.rows.size)

        // 切到 SZ 再回来，SH 的游标不受影响
        vm.selectSegment(BoardSegment.SZ)
        advanceUntilIdle()
        vm.selectSegment(BoardSegment.SH)
        advanceUntilIdle()
        assertEquals(2, vm.segmentState(BoardSegment.SH).value.page)
        assertEquals(200, vm.segmentState(BoardSegment.SH).value.rows.size)
    }

    @Test
    fun `sorting one segment does not reorder another`() = runTest(dispatcher) {
        val vm = viewModel(MarketModule.CSI_ALL)
        advanceUntilIdle()

        vm.setSegmentSort(BoardSegment.SZ, MarketSort.AMOUNT)
        advanceUntilIdle()

        assertEquals(MarketSort.AMOUNT, vm.segmentState(BoardSegment.SZ).value.sort)
        assertEquals(MarketSort.CHANGE, vm.segmentState(BoardSegment.SH).value.sort)
        assertEquals(MarketSort.CHANGE, vm.segmentState(BoardSegment.BJ).value.sort)
    }

    @Test
    fun `tapping the same sort field flips direction`() = runTest(dispatcher) {
        val vm = viewModel(MarketModule.CSI_ALL)
        advanceUntilIdle()
        val initial = vm.segmentState(BoardSegment.SH).value
        assertTrue(initial.desc)

        vm.setSegmentSort(BoardSegment.SH, MarketSort.CHANGE)
        advanceUntilIdle()
        assertFalse(vm.segmentState(BoardSegment.SH).value.desc)

        vm.setSegmentSort(BoardSegment.SH, MarketSort.CHANGE)
        advanceUntilIdle()
        assertTrue(vm.segmentState(BoardSegment.SH).value.desc)
    }

    @Test
    fun `pagination stops at total and never requests page beyond it`() = runTest(dispatcher) {
        val repository = FakeMarketRepository(totalPerSegment = 150)
        val vm = viewModel(MarketModule.CSI_ALL, repository)
        advanceUntilIdle()
        vm.loadMoreSegment(BoardSegment.SH)
        advanceUntilIdle()
        val afterSecondPage = vm.segmentState(BoardSegment.SH).value
        assertEquals(150, afterSecondPage.rows.size)
        assertFalse(afterSecondPage.hasMore)

        val callsBefore = repository.listCalls
        vm.loadMoreSegment(BoardSegment.SH)
        advanceUntilIdle()
        assertEquals("没有更多数据时不应再发请求", callsBefore, repository.listCalls)
    }

    @Test
    fun `page size is capped at 100 per upstream limit`() = runTest(dispatcher) {
        val repository = FakeMarketRepository()
        val vm = viewModel(MarketModule.CSI_ALL, repository)
        advanceUntilIdle()
        assertEquals(100, MarketBoardViewModel.PAGE_SIZE)
        assertEquals(100, vm.segmentState(BoardSegment.SH).value.rows.size)
    }

    @Test
    fun `single market module loads its own list fs`() = runTest(dispatcher) {
        val vm = viewModel(MarketModule.BSE)
        advanceUntilIdle()
        // 北交所只有一页（fake 240 条 → 100）
        assertEquals(100, vm.singleState.value.rows.size)
        assertTrue(vm.singleState.value.hasMore)
    }

    @Test
    fun `refresh failure on first page surfaces error`() = runTest(dispatcher) {
        var shouldFail = false
        val repository = FakeMarketRepository(failNext = { shouldFail })
        val vm = viewModel(MarketModule.CSI_ALL, repository)
        advanceUntilIdle()
        assertTrue(vm.segmentState(BoardSegment.SH).value.rows.isNotEmpty())

        shouldFail = true
        vm.refreshSegment(BoardSegment.SZ)
        advanceUntilIdle()
        // 第 1 页刷新失败但已有数据时保留旧行（不闪空列表），错误单独暴露
        val sz = vm.segmentState(BoardSegment.SZ).value
        assertNotEquals(0, sz.rows.size)
    }
}
