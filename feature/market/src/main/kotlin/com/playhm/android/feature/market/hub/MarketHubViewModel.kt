package com.playhm.android.feature.market.hub

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.domain.repository.MarketRepository
import com.playhm.android.core.model.market.IndexQuote
import com.playhm.android.core.model.market.LimitPools
import com.playhm.android.core.model.market.MarketBreadth
import com.playhm.android.core.model.market.MarketModule
import com.playhm.android.core.model.market.MarketSort
import com.playhm.android.core.model.market.SectorKind
import com.playhm.android.core.model.market.SectorRow
import com.playhm.android.core.model.market.StreakLadder
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 行情 Hub 的 UI 状态。
 *
 * 数据分三块并行加载（指数条 / 涨跌分布 / 板块概览），任何一块失败都**不影响**其它块：
 * 指数拿不到就显示占位条，分布拿不到就显示 `--`，模块卡本身永远可点。
 */
data class MarketHubUiState(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val error: Throwable? = null,
    val indexes: List<IndexQuote> = emptyList(),
    val breadth: MarketBreadth? = null,
    val limitPools: LimitPools? = null,
    /** 连板梯队（来自涨停池 `lbc` 聚合）；为空表示今天没有连板股 → UI 整块隐藏 */
    val streakLadder: StreakLadder = StreakLadder(),
    /** 领涨板块 Top N；为空表示取不到 → UI 整块隐藏 */
    val topSectors: List<SectorRow> = emptyList(),
    val indexAmountYuan: Double? = null,
    val updatedAtMillis: Long = 0L,
)

@HiltViewModel
class MarketHubViewModel @Inject constructor(
    private val repository: MarketRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(MarketHubUiState())
    val uiState: StateFlow<MarketHubUiState> = _uiState.asStateFlow()

    init {
        loadAll(forceRefresh = false)
    }

    fun refresh() = loadAll(forceRefresh = true)

    fun retry() = loadAll(forceRefresh = true)

    private fun loadAll(forceRefresh: Boolean) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = it.indexes.isEmpty() && it.breadth == null,
                    isRefreshing = forceRefresh,
                    error = null,
                )
            }
            // 板块模块没有自己的指数（BOARD.indexSecIds 只是占位），别混进指数条
            val unionIndexes = MarketModule.entries
                .filter { it != MarketModule.BOARD }
                .flatMap { it.indexSecIds }
                .distinct()

            // Kotlin 的 data class 才有 componentN，List 解构会退化成 Any → 显式包一层
            val results = coroutineScope {
                val indexDeferred = async { repository.getIndexQuotes(unionIndexes, forceRefresh) }
                val breadthDeferred = async { repository.getBreadth(MarketModule.CSI_ALL, forceRefresh) }
                val poolDeferred = async { repository.getLimitPools(forceRefresh) }
                // 领涨板块与上面三项互不依赖，并行拉；失败只是这块不显示
                val sectorDeferred = async {
                    repository.getSectors(SectorKind.INDUSTRY, MarketSort.CHANGE, desc = true, forceRefresh = forceRefresh)
                }
                HubResults(
                    indexes = indexDeferred.await(),
                    breadth = breadthDeferred.await(),
                    pools = poolDeferred.await(),
                    sectors = sectorDeferred.await(),
                )
            }
            val indexResult = results.indexes
            val breadthResult = results.breadth
            val poolResult = results.pools
            val sectorResult = results.sectors

            val indexes = (indexResult as? AppResult.Success)?.data.orEmpty()
            val breadth = (breadthResult as? AppResult.Success)?.data
            val topSectors = (sectorResult as? AppResult.Success)?.data.orEmpty().take(5)
            val error = when {
                indexResult is AppResult.Error && breadthResult is AppResult.Error -> indexResult.error
                // 只有一块失败时不把它当整页错误（模块卡照常可用）
                indexResult is AppResult.Error -> null
                else -> null
            }

            _uiState.update {
                it.copy(
                    isLoading = false,
                    isRefreshing = false,
                    error = error,
                    indexes = indexes.ifEmpty { it.indexes },
                    breadth = breadth ?: it.breadth,
                    limitPools = (poolResult as? AppResult.Success)?.data ?: it.limitPools,
                    streakLadder = breadth?.limitLadder ?: it.streakLadder,
                    topSectors = topSectors.ifEmpty { it.topSectors },
                    indexAmountYuan = indexes.sumOf { quote -> quote.amountYuan ?: 0.0 }.takeIf { sum -> sum > 0 },
                    updatedAtMillis = System.currentTimeMillis(),
                )
            }
        }
    }

    /** `loadAll` 的内部聚合体（只为解构/命名清楚，不进 UI 状态）。 */
    private data class HubResults(
        val indexes: AppResult<List<IndexQuote>>,
        val breadth: AppResult<MarketBreadth>,
        val pools: AppResult<LimitPools>,
        val sectors: AppResult<List<SectorRow>>,
    )
}
