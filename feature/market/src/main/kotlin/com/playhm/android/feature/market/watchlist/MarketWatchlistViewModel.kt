package com.playhm.android.feature.market.watchlist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.domain.repository.MarketRepository
import com.playhm.android.core.model.WatchlistStockItem
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * 自选股页状态。
 *
 * 与 `QuoteDetailViewModel` 等保持一致：整个页面**只有一个** `uiState`，
 * 避免多个 `StateFlow` 在同一帧里各自 emit 导致 UI 抖动。
 */
data class MarketWatchlistUiState(
    val items: List<WatchlistStockItem> = emptyList(),
    val totalCount: Int = 0,
    val isInitialLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val error: Throwable? = null,
    /** 每次 +1 让 UI 滚回顶部（新收藏的票会被置顶）。 */
    val scrollToTopSignal: Long = 0L,
) {
    val isEmpty: Boolean get() = !isInitialLoading && items.isEmpty() && error == null
}

/**
 * 自选股 ViewModel（从 lab 的 `StockWatchlistViewModel` 迁移而来，逻辑保持一致）。
 *
 * 只依赖 [MarketRepository]——自选股的能力已并入该仓库，不再需要
 * main 侧那个独立的 `StockMarketRepository`。
 */
@HiltViewModel
class MarketWatchlistViewModel @Inject constructor(
    private val repository: MarketRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(MarketWatchlistUiState())
    val uiState: StateFlow<MarketWatchlistUiState> = _uiState.asStateFlow()

    private var currentPage: Int = 1
    private var activeLoadJob: Job? = null
    private var lastKnownTopSymbol: String? = null

    init {
        loadFirstPage(isPullRefresh = false)
        // 本地库变化（在搜索页 / 详情页收藏或移除）→ 自动刷新第一页。
        // drop(1) 跳过订阅瞬间的第一次发射，避免与上面的 loadFirstPage 重复请求。
        viewModelScope.launch {
            repository.watchlistSymbols
                .drop(1)
                // ⚠️ 这里的异常必须就地捕获。
                // `viewModelScope` 默认没有 CoroutineExceptionHandler，Flow 里抛出的异常会
                // 直接传播成**未捕获异常 → 进程崩溃**（不是显示错误，是闪退）。
                // 触发条件很具体：空库时 Flow 只发一次、且被 drop(1) 跳过；
                // 一旦写入数据，观察者才真正开始查询，此时若数据库读失败就会崩 ——
                // 与「卸载后首开正常、加股票后一读就崩」的现象完全对应。
                .catch { t ->
                    Timber.e(t, "watchlistSymbols flow failed")
                    // 降级：不因观察流中断而停掉整个页面，用户仍可手动下拉刷新
                    _uiState.update { it.copy(error = t, isInitialLoading = false) }
                }
                .collect { symbols ->
                    val newTop = symbols.firstOrNull()
                    val bumpedTop = newTop != null && newTop != lastKnownTopSymbol
                    lastKnownTopSymbol = newTop
                    loadFirstPage(isPullRefresh = false, requestScrollTop = bumpedTop)
                }
        }
    }

    fun refresh() = loadFirstPage(isPullRefresh = true)

    fun loadFirstPage(isPullRefresh: Boolean = false, requestScrollTop: Boolean = false) {
        activeLoadJob?.cancel()
        activeLoadJob = viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    isInitialLoading = !isPullRefresh && state.items.isEmpty(),
                    isRefreshing = isPullRefresh,
                    isLoadingMore = false,
                    error = null,
                )
            }
            when (
                val result = repository.getWatchlistPage(
                    page = 1,
                    pageSize = WatchlistStockItem.PAGE_SIZE,
                    refreshLiveQuotes = true,
                )
            ) {
                is AppResult.Success -> {
                    val page = result.data
                    currentPage = 1
                    lastKnownTopSymbol = page.items.firstOrNull()?.symbol
                    _uiState.update { prev ->
                        prev.copy(
                            items = page.items,
                            totalCount = page.totalCount,
                            isInitialLoading = false,
                            isRefreshing = false,
                            isLoadingMore = false,
                            hasMore = page.hasMore,
                            error = null,
                            scrollToTopSignal = if (requestScrollTop) {
                                prev.scrollToTopSignal + 1L
                            } else {
                                prev.scrollToTopSignal
                            },
                        )
                    }
                }

                is AppResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isInitialLoading = false,
                            isRefreshing = false,
                            isLoadingMore = false,
                            error = result.error,
                        )
                    }
                }
            }
        }
    }

    fun loadMore() {
        val state = _uiState.value
        if (state.isInitialLoading || state.isRefreshing || state.isLoadingMore || !state.hasMore) return
        val nextPage = currentPage + 1
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMore = true) }
            when (
                val result = repository.getWatchlistPage(
                    page = nextPage,
                    pageSize = WatchlistStockItem.PAGE_SIZE,
                    refreshLiveQuotes = true,
                )
            ) {
                is AppResult.Success -> {
                    val page = result.data
                    currentPage = nextPage
                    _uiState.update { prev ->
                        val merged = (prev.items + page.items).distinctBy { it.symbol }
                        prev.copy(
                            items = merged,
                            totalCount = page.totalCount,
                            isLoadingMore = false,
                            // 上游 page 已按 offset 切好，再兜一层 distinctBy 后可能少几条，
                            // 因此用「合并后数量 < 总数」判断，而不是直接信 page.hasMore。
                            hasMore = page.hasMore && merged.size < page.totalCount,
                        )
                    }
                }

                is AppResult.Error -> _uiState.update { it.copy(isLoadingMore = false) }
            }
        }
    }

    fun remove(item: WatchlistStockItem) {
        viewModelScope.launch { repository.removeFromWatchlist(item.symbol) }
    }
}
