package com.playhm.android.feature.market.detail

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.designsystem.R as DesignR
import com.playhm.android.core.domain.repository.MarketRepository
import com.playhm.android.core.model.market.Adjust
import com.playhm.android.core.model.market.BillboardEntry
import com.playhm.android.core.model.market.BlockTradeEntry
import com.playhm.android.core.model.market.CandleSeries
import com.playhm.android.core.model.market.ChartMode
import com.playhm.android.core.model.market.FundFlow
import com.playhm.android.core.model.market.KPeriod
import com.playhm.android.core.model.market.MarginSeries
import com.playhm.android.core.model.market.MinuteSeries
import com.playhm.android.core.model.market.OrderBook
import com.playhm.android.core.model.market.QuoteSnapshot
import com.playhm.android.core.model.market.SectorRow
import com.playhm.android.core.model.market.Tick
import com.playhm.android.feature.market.MarketExtras
import com.playhm.android.feature.market.search.SymbolBridge
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 详情页底部深度区页签。
 *
 * 文案走 `core:designsystem` 的字符串资源（中/英/暗色皮肤一致），不要在枚举里硬编码中文——
 * 本 App 支持 `zh` / `en` 两种语言，硬编码会让英文用户看到中文页签。
 */
enum class DetailTab(@StringRes val titleRes: Int) {
    CHART(DesignR.string.market_detail_tab_chart),
    ORDER_BOOK(DesignR.string.market_detail_tab_order_book),
    TICKS(DesignR.string.market_detail_tab_ticks),
    FUND_FLOW(DesignR.string.market_detail_tab_fund_flow),
    DEPTH(DesignR.string.market_detail_tab_depth),
    MARGIN(DesignR.string.market_detail_tab_margin),
}

data class QuoteDetailUiState(
    val secId: String = "",
    val code: String = "",
    val name: String = "",
    val snapshot: QuoteSnapshot? = null,
    val isSnapshotLoading: Boolean = true,
    val snapshotError: Throwable? = null,

    val chartMode: ChartMode = ChartMode.MINUTE,
    val period: KPeriod = KPeriod.DAY,
    val adjust: Adjust = Adjust.PRE,
    val minute: MinuteSeries? = null,
    val candles: CandleSeries? = null,
    val isChartLoading: Boolean = false,
    val chartError: Throwable? = null,

    val orderBook: OrderBook? = null,
    val ticks: List<Tick> = emptyList(),
    val fundFlow: FundFlow? = null,
    val billboards: List<BillboardEntry> = emptyList(),
    val blockTrades: List<BlockTradeEntry> = emptyList(),
    val margin: MarginSeries? = null,
    val sectors: List<SectorRow> = emptyList(),

    val selectedTab: DetailTab = DetailTab.CHART,
    /** 深度区是否正在加载（页签内容区显示骨架） */
    val depthLoading: Boolean = false,
    /** 深度区最近一次失败（`retryAll` 依赖它判断是否需要重试） */
    val depthError: Throwable? = null,
    /** 深度区是否已加载过（避免每次切页签都请求） */
    val loadedTabs: Set<DetailTab> = emptySet(),
    val lastTickRefreshAtMillis: Long = 0L,
    /**
     * 本页是不是板块指数（`90.BKxxxx`）。
     *
     * 板块**没有**五档盘口、逐笔成交、所属板块 —— 这些接口对 `90.BK` 会返回空或报错。
     * UI 据此把对应页签整块隐藏，而不是留一张永远空的卡片。
     */
    val isBoard: Boolean = false,

    /** 是否已加入自选（板块没有收藏概念，恒为 false）。 */
    val isInWatchlist: Boolean = false,
)

/**
 * 个股详情 ViewModel。
 *
 * 数据分三层：
 * 1. **快照**（头部报价）——进入即拉，每 [SNAPSHOT_POLL_MS] 刷新（仅盘中）。
 * 2. **图表**——分时默认；切到 K 线时按周期/复权拉。
 * 3. **深度区**——按页签**懒加载**（盘口/逐笔/资金流/龙虎榜/两融），一次加载后缓存。
 */
@HiltViewModel
class QuoteDetailViewModel @Inject constructor(
    private val repository: MarketRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val secId: String = savedStateHandle[MarketExtras.EXTRA_SEC_ID] ?: "1.600519"
    private val initialName: String = savedStateHandle[MarketExtras.EXTRA_SEC_NAME] ?: ""

    private val _uiState = MutableStateFlow(
        QuoteDetailUiState(
            secId = secId,
            code = secId.substringAfter('.'),
            name = initialName,
            isBoard = secId.startsWith("90.") || secId.substringAfter('.').startsWith("BK"),
        ),
    )
    val uiState: StateFlow<QuoteDetailUiState> = _uiState.asStateFlow()

    /**
     * 当前标的实际可用的深度页签。
     *
     * 板块指数（`90.BKxxxx`）只有图表与资金流：
     * - ❌ 盘口 / 逐笔：`stock/get` 与 `details/get` 对板块返回空；
     * - ❌ 两融 / 龙虎榜 / 大宗：都是「个股级」报表（`RPTA_WEB_RZRQ_GGMX` 等），板块没有；
     * - ✅ 资金流：`fflow/daykline` 对板块有效（`secid=90.BK1036`）。
     */
    val availableTabs: List<DetailTab>
        get() = if (_uiState.value.isBoard) {
            listOf(DetailTab.CHART, DetailTab.FUND_FLOW)
        } else {
            DetailTab.entries.toList()
        }

    private var pollJob: Job? = null
    private var chartJob: Job? = null
    private var depthJob: Job? = null

    init {
        loadSnapshot(forceRefresh = false)
        loadChart()
        observeWatchlist()
    }

    // ── 自选股 ───────────────────────────────────────────────────────────────

    /**
     * 订阅本地自选股集合，驱动顶栏星标状态。
     *
     * 为什么监听整个集合而不是 `observeIsInWatchlist(symbol)`？
     * 后者需要 `sh/sz` 前缀的 symbol，而本页只有 secId；用集合 + 前端换算更省事，
     * 且集合本身很轻（几十个字符串），不会成为性能问题。板块直接跳过。
     */
    private fun observeWatchlist() {
        if (_uiState.value.isBoard) return
        viewModelScope.launch {
            repository.watchlistSymbols.collect { symbols ->
                val symbol = SymbolBridge.secIdToSymbol(secId)
                _uiState.update { it.copy(isInWatchlist = symbols.contains(symbol)) }
            }
        }
    }

    /** 顶栏星标点击：收藏 / 取消收藏。板块不参与。 */
    fun toggleWatchlist() {
        val state = _uiState.value
        if (state.isBoard) return
        val symbol = SymbolBridge.secIdToSymbol(secId)
        val snapshot = state.snapshot
        viewModelScope.launch {
            val added = repository.toggleWatchlist(
                symbol = symbol,
                code = state.code,
                name = state.name.ifBlank { snapshot?.name.orEmpty() },
                board = SymbolBridge.boardOf(secId),
                price = snapshot?.price,
                change = snapshot?.changeAmount,
                changePercent = snapshot?.changePct,
            )
            _uiState.update { it.copy(isInWatchlist = added) }
        }
    }

    // ── 快照 ─────────────────────────────────────────────────────────────────

    fun loadSnapshot(forceRefresh: Boolean) {
        viewModelScope.launch {
            when (val result = repository.getSnapshot(secId, forceRefresh)) {
                is AppResult.Success -> _uiState.update {
                    it.copy(
                        snapshot = result.data,
                        name = result.data.name.ifBlank { it.name },
                        isSnapshotLoading = false,
                        snapshotError = null,
                    )
                }
                is AppResult.Error -> _uiState.update {
                    it.copy(isSnapshotLoading = false, snapshotError = result.error)
                }
            }
        }
    }

    /**
     * 开始盘中轮询（每 3 秒刷一次报价；在盘口页签时顺带刷五档）。
     *
     * **由 Activity 的 `onStart`/`onStop` 成对调用**，不要让 ViewModel 自己在 init 里启动：
     * 1. 后台页面不该持续打行情接口（会被东财限流）；
     * 2. 无限 `delay` 循环会让单元测试的 `advanceUntilIdle()` 永不返回。
     */
    fun startPolling() {
        if (pollJob?.isActive == true) return
        pollJob = viewModelScope.launch {
            while (isActive) {
                delay(SNAPSHOT_POLL_MS)
                if (com.playhm.android.core.model.market.TradingCalendar.isInSession()) {
                    loadSnapshot(forceRefresh = true)
                    if (_uiState.value.selectedTab == DetailTab.ORDER_BOOK && !_uiState.value.isBoard) {
                        loadOrderBook()
                    }
                }
            }
        }
    }

    /** 停止轮询（页面不可见时调用）。 */
    fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    // ── 图表 ─────────────────────────────────────────────────────────────────

    fun selectChartMode(mode: ChartMode) {
        if (_uiState.value.chartMode == mode) return
        _uiState.update { it.copy(chartMode = mode) }
        loadChart()
    }

    fun selectPeriod(period: KPeriod) {
        _uiState.update { it.copy(period = period, chartMode = ChartMode.KLINE) }
        loadChart()
    }

    fun selectAdjust(adjust: Adjust) {
        if (_uiState.value.adjust == adjust) return
        _uiState.update { it.copy(adjust = adjust) }
        if (_uiState.value.chartMode == ChartMode.KLINE) loadChart()
    }

    fun loadChart(forceRefresh: Boolean = false) {
        val state = _uiState.value
        chartJob?.cancel()
        _uiState.update { it.copy(isChartLoading = true, chartError = null) }
        chartJob = viewModelScope.launch {
            if (state.chartMode.isMinuteFamily) {
                // 分时 / 五日分时是同一个接口，只是 ndays 不同（东财原生支持 1~5）
                when (val result = repository.getMinuteSeries(secId, state.chartMode.minuteDays, forceRefresh)) {
                    is AppResult.Success -> _uiState.update {
                        it.copy(minute = result.data, isChartLoading = false, chartError = null)
                    }
                    is AppResult.Error -> _uiState.update {
                        it.copy(isChartLoading = false, chartError = result.error)
                    }
                }
            } else {
                when (val result = repository.getCandles(secId, state.period, state.adjust, limit = 320, forceRefresh = forceRefresh)) {
                    is AppResult.Success -> _uiState.update {
                        it.copy(candles = result.data, isChartLoading = false, chartError = null)
                    }
                    is AppResult.Error -> _uiState.update {
                        it.copy(isChartLoading = false, chartError = result.error)
                    }
                }
            }
        }
    }

    // ── 深度区 ───────────────────────────────────────────────────────────────

    fun selectTab(tab: DetailTab) {
        // 兜底：不可用的页签（板块的盘口/逐笔/两融…）直接忽略，不发请求
        if (tab !in availableTabs) return
        _uiState.update { it.copy(selectedTab = tab) }
        if (tab !in _uiState.value.loadedTabs) loadDepth(tab)
    }

    fun loadDepth(tab: DetailTab, forceRefresh: Boolean = false) {
        if (tab !in availableTabs) return
        if (!forceRefresh && tab in _uiState.value.loadedTabs && tab != DetailTab.ORDER_BOOK) return
        depthJob?.cancel()
        _uiState.update { it.copy(depthLoading = true, depthError = null) }
        depthJob = viewModelScope.launch {
            when (tab) {
                DetailTab.ORDER_BOOK -> loadOrderBook()
                DetailTab.TICKS -> when (val result = repository.getTicks(secId, limit = 60)) {
                    is AppResult.Success -> _uiState.update {
                        it.copy(
                            ticks = result.data,
                            depthLoading = false,
                            loadedTabs = it.loadedTabs + tab,
                            lastTickRefreshAtMillis = System.currentTimeMillis(),
                        )
                    }
                    is AppResult.Error -> _uiState.update { it.copy(depthLoading = false, depthError = result.error) }
                }
                DetailTab.FUND_FLOW -> when (val result = repository.getFundFlow(secId, forceRefresh)) {
                    is AppResult.Success -> _uiState.update {
                        it.copy(fundFlow = result.data, depthLoading = false, loadedTabs = it.loadedTabs + tab)
                    }
                    is AppResult.Error -> _uiState.update { it.copy(depthLoading = false, depthError = result.error) }
                }
                DetailTab.DEPTH -> {
                    val billboardResult = repository.getBillboard("", forceRefresh)
                    val blockResult = repository.getBlockTrades(_uiState.value.code, forceRefresh)
                    val billboards = (billboardResult as? AppResult.Success)?.data.orEmpty()
                    val blocks = (blockResult as? AppResult.Success)?.data.orEmpty()
                    val error = (billboardResult as? AppResult.Error)?.error ?: (blockResult as? AppResult.Error)?.error
                    _uiState.update {
                        it.copy(
                            billboards = billboards,
                            blockTrades = blocks,
                            depthLoading = false,
                            depthError = if (billboards.isEmpty() && blocks.isEmpty()) error else null,
                            loadedTabs = it.loadedTabs + tab,
                        )
                    }
                }
                DetailTab.MARGIN -> when (val result = repository.getMargin(_uiState.value.code, 60, forceRefresh)) {
                    is AppResult.Success -> _uiState.update {
                        it.copy(margin = result.data, depthLoading = false, loadedTabs = it.loadedTabs + tab)
                    }
                    is AppResult.Error -> _uiState.update { it.copy(depthLoading = false, depthError = result.error) }
                }
                DetailTab.CHART -> loadChart(forceRefresh)
            }
        }
    }

    private suspend fun loadOrderBook() {
        when (val result = repository.getOrderBook(secId)) {
            is AppResult.Success -> _uiState.update {
                it.copy(
                    orderBook = result.data,
                    depthLoading = false,
                    loadedTabs = it.loadedTabs + DetailTab.ORDER_BOOK,
                )
            }
            is AppResult.Error -> _uiState.update { it.copy(depthLoading = false, depthError = result.error) }
        }
    }

    /** 个股所属板块（底部 chips）。 */
    fun loadStockSectors() {
        // 板块指数没有「所属板块」这个概念（slist/get 对 90.BK 无意义）
        if (_uiState.value.isBoard) return
        viewModelScope.launch {
            when (val result = repository.getStockSectors(secId)) {
                is AppResult.Success -> _uiState.update { it.copy(sectors = result.data) }
                is AppResult.Error -> Unit
            }
        }
    }

    fun retryAll() {
        _uiState.value.snapshotError?.let { loadSnapshot(forceRefresh = true) }
        _uiState.value.chartError?.let { loadChart(forceRefresh = true) }
        _uiState.value.depthError?.let { loadDepth(_uiState.value.selectedTab, forceRefresh = true) }
    }

    companion object {
        const val SNAPSHOT_POLL_MS = 3_000L
    }
}
