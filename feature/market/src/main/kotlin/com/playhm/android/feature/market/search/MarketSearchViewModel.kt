package com.playhm.android.feature.market.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.domain.repository.MarketRepository
import com.playhm.android.core.model.StockMarketBoard
import com.playhm.android.core.model.StockQuoteDetail
import com.playhm.android.core.model.StockSearchCandidate
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 收藏切换事件（用于弹 Toast）。 */
data class WatchlistToggleEvent(
    val symbol: String,
    val displayName: String,
    val added: Boolean,
)

data class MarketSearchUiState(
    val query: String = "",
    val isSearching: Boolean = false,
    val results: List<StockSearchCandidate> = emptyList(),
    /** 输入为空时的发现区：三大指数快照。 */
    val coreIndices: List<StockQuoteDetail> = emptyList(),
    /** 输入为空时的发现区：热门股（带实时价）。 */
    val hotStocks: List<StockSearchCandidate> = emptyList(),
    val watchlistSymbols: Set<String> = emptySet(),
    val error: Throwable? = null,
) {
    /** 有查询词且搜完仍无结果。 */
    val showEmpty: Boolean
        get() = query.isNotBlank() && !isSearching && results.isEmpty()
}

/**
 * 个股搜索 ViewModel（从 lab 的 `StockSearchViewModel` 迁移，逻辑保持一致）。
 *
 * 交互要点：
 * - 输入 260ms 防抖后才真正请求，避免每敲一个字都打上游；
 * - 输入清空立刻回到「发现态」，不发请求；
 * - 收藏状态由 `watchlistSymbols` 反应式驱动，在详情页收藏后回到这里也是对的。
 */
@OptIn(FlowPreview::class)
@HiltViewModel
class MarketSearchViewModel @Inject constructor(
    private val repository: MarketRepository,
) : ViewModel() {

    private val queryFlow = MutableStateFlow("")
    private val _uiState = MutableStateFlow(MarketSearchUiState())
    val uiState: StateFlow<MarketSearchUiState> = _uiState.asStateFlow()

    private val _watchlistEvents = Channel<WatchlistToggleEvent>(Channel.BUFFERED)
    val watchlistEvents = _watchlistEvents.receiveAsFlow()

    private var activeSearchJob: Job? = null

    init {
        loadDiscoveryQuotes()
        viewModelScope.launch {
            repository.watchlistSymbols.collect { symbols ->
                _uiState.update { it.copy(watchlistSymbols = symbols) }
            }
        }
        viewModelScope.launch {
            queryFlow
                .debounce(DEBOUNCE_MS)
                .distinctUntilChanged()
                .collectLatest { keyword -> executeSearch(keyword) }
        }
    }

    fun updateQuery(raw: String) {
        val trimmed = raw.trim()
        _uiState.update {
            it.copy(query = trimmed, isSearching = trimmed.isNotEmpty(), error = null)
        }
        queryFlow.value = trimmed
        if (trimmed.isEmpty()) {
            activeSearchJob?.cancel()
            _uiState.update { it.copy(isSearching = false, results = emptyList()) }
        }
    }

    /** 键盘「搜索」键：跳过防抖立刻查。 */
    fun submitImmediate(raw: String) {
        val trimmed = raw.trim()
        queryFlow.value = trimmed
        executeSearch(trimmed)
    }

    fun refreshDiscovery() = loadDiscoveryQuotes()

    fun toggleWatchlist(candidate: StockSearchCandidate) {
        viewModelScope.launch {
            val added = repository.toggleWatchlist(
                symbol = candidate.symbol,
                code = candidate.code,
                name = candidate.name,
                board = candidate.board,
                price = candidate.price,
                change = candidate.change,
                changePercent = candidate.changePercent,
            )
            _watchlistEvents.send(
                WatchlistToggleEvent(
                    symbol = candidate.symbol,
                    displayName = candidate.name.ifBlank { candidate.code },
                    added = added,
                ),
            )
        }
    }

    private fun loadDiscoveryQuotes() {
        viewModelScope.launch {
            val allSymbols = CORE_INDICES + HOT_STOCK_SEEDS.map { it.symbol }
            when (val result = repository.getBatchQuotes(allSymbols)) {
                is AppResult.Success -> {
                    val bySymbol = result.data.associateBy { it.symbol }
                    val indices = CORE_INDICES.mapNotNull { bySymbol[it] }
                    val hot = HOT_STOCK_SEEDS.map { seed ->
                        val live = bySymbol[seed.symbol]
                        if (live != null) {
                            seed.copy(
                                name = live.name.ifBlank { seed.name },
                                board = live.board,
                                price = live.price,
                                change = live.change,
                                changePercent = live.changePercent,
                            )
                        } else {
                            seed
                        }
                    }
                    _uiState.update { it.copy(coreIndices = indices, hotStocks = hot) }
                }

                is AppResult.Error -> {
                    // 网络失败时至少把热门股的名字显示出来（价格留空），
                    // 总比整块空着好——用户还能点进去。
                    if (_uiState.value.hotStocks.isEmpty()) {
                        _uiState.update { it.copy(hotStocks = HOT_STOCK_SEEDS) }
                    }
                }
            }
        }
    }

    private fun executeSearch(keyword: String) {
        activeSearchJob?.cancel()
        if (keyword.isBlank()) {
            _uiState.update { it.copy(isSearching = false, results = emptyList(), error = null) }
            return
        }
        _uiState.update { it.copy(isSearching = true, error = null) }
        activeSearchJob = viewModelScope.launch {
            when (val result = repository.searchStocks(keyword)) {
                is AppResult.Success ->
                    _uiState.update {
                        it.copy(isSearching = false, results = result.data, error = null)
                    }

                is AppResult.Error ->
                    _uiState.update {
                        it.copy(isSearching = false, results = emptyList(), error = result.error)
                    }
            }
        }
    }

    companion object {
        private const val DEBOUNCE_MS = 260L

        /** 三大指数：上证 / 深证成指 / 创业板指。 */
        private val CORE_INDICES = listOf("sh000001", "sz399001", "sz399006")

        /**
         * 热门股种子。
         *
         * 为什么是硬编码而不是「涨幅榜前 5」？
         * 搜索页在用户还没输入时就要有内容可点，涨幅榜需要额外一次榜单请求且盘中一直在变；
         * 固定几只高关注度标的体验更稳定。价格会用批量快照实时覆盖。
         */
        private val HOT_STOCK_SEEDS = listOf(
            StockSearchCandidate("sh600519", "600519", "贵州茅台", "GZMT", StockMarketBoard.SH_MAIN),
            StockSearchCandidate("sz300750", "300750", "宁德时代", "NDSD", StockMarketBoard.SZ_CHINEXT),
            StockSearchCandidate("sz002594", "002594", "比亚迪", "BYD", StockMarketBoard.SZ_MAIN),
            StockSearchCandidate("sh688981", "688981", "中芯国际", "ZXGJ", StockMarketBoard.SH_STAR),
            StockSearchCandidate("sz000001", "000001", "平安银行", "PAYH", StockMarketBoard.SZ_MAIN),
        )
    }
}
