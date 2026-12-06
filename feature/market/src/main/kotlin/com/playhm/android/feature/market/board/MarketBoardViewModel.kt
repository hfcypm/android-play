package com.playhm.android.feature.market.board

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.domain.repository.MarketRepository
import com.playhm.android.core.model.market.BoardSegment
import com.playhm.android.core.model.market.MarketModule
import com.playhm.android.core.model.market.MarketSort
import com.playhm.android.core.model.market.QuotePage
import com.playhm.android.core.model.market.QuoteRow
import com.playhm.android.core.model.market.SectorKind
import com.playhm.android.core.model.market.SectorRow
import com.playhm.android.feature.market.MarketExtras
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 一个页签（市场或板块分类）自己的列表状态 —— **各页签独立游标**。 */
data class BoardListState(
    val rows: List<QuoteRow> = emptyList(),
    val page: Int = 0,
    val total: Int = 0,
    val hasMore: Boolean = false,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val isRefreshing: Boolean = false,
    val error: Throwable? = null,
    /** 排序字段（页签内独立） */
    val sort: MarketSort = MarketSort.CHANGE,
    val desc: Boolean = true,
    /** 该页签第一次成功加载的时间（用于「-- 分钟前」） */
    val loadedAtMillis: Long = 0L,
) {
    val isEmpty: Boolean get() = rows.isEmpty() && !isLoading && error == null
}

/**
 * 板块模块的状态：三个分类页签各自独立。
 */
data class SectorBoardState(
    val kind: SectorKind = SectorKind.INDUSTRY,
    val rows: List<SectorRow> = emptyList(),
    val isLoading: Boolean = false,
    val error: Throwable? = null,
)

/**
 * 榜单页（沪/深/京 或 单一模块）与板块页共用的 ViewModel。
 *
 * ## 关键约束
 *
 * 1. **沪 / 深 / 京 三个页签不合并**（评审决策 ②）：每个 [BoardSegment] 一份 [BoardListState]，
 *    包括分页游标、排序、刷新时间。切页签不会重置另一个页签的滚动位置与已加载页。
 * 2. 每页 [PAGE_SIZE] = 100 条（上游 `pz` 上限，再多东财会截断）。
 * 3. `cn` 之类「隐藏页签」不在此实现——一期只有个股 + 板块。
 */
@HiltViewModel
class MarketBoardViewModel @Inject constructor(
    private val repository: MarketRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val moduleKey: String = savedStateHandle[MarketExtras.EXTRA_MODULE_KEY] ?: MarketModule.CSI_ALL.key
    val module: MarketModule = MarketModule.fromKey(moduleKey)

    /** 非空 = 本页是「某个板块的成分股榜单」，而不是模块首页。 */
    private val sectorCode: String? = savedStateHandle[MarketExtras.EXTRA_SECTOR_CODE]
    private val sectorName: String? = savedStateHandle[MarketExtras.EXTRA_SECTOR_NAME]

    val isSectorDetail: Boolean get() = !sectorCode.isNullOrBlank()

    /**
     * 板块成分页的标题（板块名）。null 表示这是模块首页，标题由 UI 层按资源取
     * （ViewModel 不持有 Context，也不硬编码中文）。
     */
    val sectorPageTitle: String? get() = if (isSectorDetail) (sectorName ?: sectorCode.orEmpty()) else null

    val segments: List<BoardSegment> = module.segments()

    /** 当前模块是否需要「市场页签」（只有沪深京需要）。 */
    val hasSegments: Boolean get() = segments.isNotEmpty()

    private val segmentStates = mutableMapOf<BoardSegment, MutableStateFlow<BoardListState>>()
    private val segmentJobs = mutableMapOf<BoardSegment, Job>()

    private val _selectedSegment = MutableStateFlow(segments.firstOrNull() ?: BoardSegment.SH)
    val selectedSegment: StateFlow<BoardSegment> = _selectedSegment.asStateFlow()

    /** 单市场模块（创业板 / 科创板 / 北交所）/ 全 A 列表状态。 */
    private val _singleState = MutableStateFlow(BoardListState(sort = MarketSort.CHANGE))
    val singleState: StateFlow<BoardListState> = _singleState.asStateFlow()

    private val _sectorState = MutableStateFlow(SectorBoardState())
    val sectorState: StateFlow<SectorBoardState> = _sectorState.asStateFlow()

    /** 榜单页顶部的「指数摘要」（模块主指数）。 */
    private val _indexSnapshot = MutableStateFlow<com.playhm.android.core.model.market.IndexQuote?>(null)
    val indexSnapshot: StateFlow<com.playhm.android.core.model.market.IndexQuote?> = _indexSnapshot.asStateFlow()

    init {
        // 板块模块不展示「指数摘要」——它与板块列表无关，放一个上证指数在上头会误导。
        // 需要指数的人从 Hub 的指数条进。
        if (!isSectorDetail && module != MarketModule.BOARD) loadIndexSnapshot()
        if (isSectorDetail) {
            loadSectorConstituents(forceRefresh = false)
        } else if (module == MarketModule.BOARD) {
            loadSector(SectorKind.INDUSTRY, forceRefresh = false)
        } else if (hasSegments) {
            segments.forEach { segment -> ensureSegmentLoaded(segment) }
        } else {
            loadSingle(forceRefresh = false)
        }
    }

    private fun loadIndexSnapshot() {
        viewModelScope.launch {
            val secId = module.primaryIndexSecId
            when (val result = repository.getIndexQuotes(module.indexSecIds)) {
                is AppResult.Success -> {
                    _indexSnapshot.value = result.data.firstOrNull { it.secId == secId } ?: result.data.firstOrNull()
                }
                is AppResult.Error -> Unit // 顶部摘要失败不阻塞列表
            }
        }
    }

    // ── 页签切换 ─────────────────────────────────────────────────────────────

    fun selectSegment(segment: BoardSegment) {
        _selectedSegment.value = segment
        ensureSegmentLoaded(segment)
    }

    /**
     * 页签状态（可写）——内部 `setSegmentSort` / `loadSegment` 需要直接改 `.value`。
     *
     * 对外暴露 `MutableStateFlow` 而不是 `StateFlow`：调用方（Activity / test）
     * 只用 `.value` 与 `collect`，两者都兼容；而 `asStateFlow()` 每次调用都会新建
     * 包装对象，在 `segmentStates` 这种按页签缓存的场景下反而拿不到同一个实例。
     */
    fun segmentState(segment: BoardSegment): MutableStateFlow<BoardListState> =
        segmentStates.getOrPut(segment) { MutableStateFlow(BoardListState()) }

    /** 组合当前选中页签的状态流（UI 只订阅一个）。 */
    fun currentSegmentState(): StateFlow<BoardListState> = segmentState(_selectedSegment.value)

    private fun ensureSegmentLoaded(segment: BoardSegment) {
        val state = segmentState(segment).value
        if (state.rows.isNotEmpty() || state.isLoading) return
        loadSegment(segment, forceRefresh = false)
    }

    // ── 加载：沪/深/京 ────────────────────────────────────────────────────────

    fun refreshSegment(segment: BoardSegment) {
        loadSegment(segment, forceRefresh = true)
    }

    fun loadMoreSegment(segment: BoardSegment) {
        val state = segmentState(segment).value
        if (!state.hasMore || state.isLoadingMore || state.isLoading) return
        loadSegment(segment, forceRefresh = false, nextPage = state.page + 1)
    }

    fun setSegmentSort(segment: BoardSegment, sort: MarketSort) {
        val flow = segmentState(segment)
        val current = flow.value
        if (current.sort == sort && current.rows.isNotEmpty()) {
            // 再点一次同一字段 → 反转方向（这是行情 App 的通用交互）
            flow.value = current.copy(desc = !current.desc)
        } else {
            flow.value = current.copy(sort = sort, desc = true)
        }
        loadSegment(segment, forceRefresh = false, nextPage = 1, keepRows = false)
    }

    private fun loadSegment(
        segment: BoardSegment,
        forceRefresh: Boolean,
        nextPage: Int = 1,
        keepRows: Boolean = true,
    ) {
        val flow = segmentState(segment)
        val current = flow.value
        segmentJobs[segment]?.cancel()
        flow.value = current.copy(
            isLoading = nextPage == 1,
            isLoadingMore = nextPage > 1,
            isRefreshing = forceRefresh,
            error = null,
        )
        segmentJobs[segment] = viewModelScope.launch {
            val result = repository.getQuoteList(
                fs = segment.fs,
                sort = flow.value.sort,
                desc = flow.value.desc,
                page = nextPage,
                pageSize = PAGE_SIZE,
                forceRefresh = forceRefresh,
            )
            applyPageResult(flow, result, nextPage, keepRows)
        }
    }

    // ── 加载：板块成分股 ────────────────────────────────────────────────────

    fun refreshConstituents() = loadSectorConstituents(forceRefresh = true)

    fun loadMoreConstituents() {
        val state = _singleState.value
        if (!state.hasMore || state.isLoadingMore || state.isLoading) return
        loadSectorConstituents(forceRefresh = false, nextPage = state.page + 1)
    }

    fun setConstituentSort(sort: MarketSort) {
        val current = _singleState.value
        _singleState.value = if (current.sort == sort && current.rows.isNotEmpty()) {
            current.copy(desc = !current.desc)
        } else {
            current.copy(sort = sort, desc = true)
        }
        loadSectorConstituents(forceRefresh = false, nextPage = 1, keepRows = false)
    }

    private fun loadSectorConstituents(forceRefresh: Boolean, nextPage: Int = 1, keepRows: Boolean = true) {
        val code = sectorCode ?: return
        _singleState.update {
            it.copy(
                isLoading = nextPage == 1,
                isLoadingMore = nextPage > 1,
                isRefreshing = forceRefresh,
                error = null,
            )
        }
        viewModelScope.launch {
            val state = _singleState.value
            val result = repository.getSectorConstituents(
                sectorCode = code,
                sort = state.sort,
                page = nextPage,
                pageSize = PAGE_SIZE,
                forceRefresh = forceRefresh,
            )
            applyPageResult(_singleState, result, nextPage, keepRows)
        }
    }

    // ── 加载：单市场模块 ─────────────────────────────────────────────────────

    fun refreshSingle() = loadSingle(forceRefresh = true)

    fun loadMoreSingle() {
        val state = _singleState.value
        if (!state.hasMore || state.isLoadingMore || state.isLoading) return
        loadSingle(forceRefresh = false, nextPage = state.page + 1)
    }

    fun setSingleSort(sort: MarketSort) {
        val current = _singleState.value
        _singleState.value = if (current.sort == sort && current.rows.isNotEmpty()) {
            current.copy(desc = !current.desc)
        } else {
            current.copy(sort = sort, desc = true)
        }
        loadSingle(forceRefresh = false, nextPage = 1, keepRows = false)
    }

    private fun loadSingle(forceRefresh: Boolean, nextPage: Int = 1, keepRows: Boolean = true) {
        val fs = module.listFs ?: BoardSegment.SH.fs
        _singleState.update {
            it.copy(
                isLoading = nextPage == 1,
                isLoadingMore = nextPage > 1,
                isRefreshing = forceRefresh,
                error = null,
            )
        }
        viewModelScope.launch {
            val state = _singleState.value
            val result = repository.getQuoteList(
                fs = fs,
                sort = state.sort,
                desc = state.desc,
                page = nextPage,
                pageSize = PAGE_SIZE,
                forceRefresh = forceRefresh,
            )
            applyPageResult(_singleState, result, nextPage, keepRows)
        }
    }

    private fun applyPageResult(
        flow: MutableStateFlow<BoardListState>,
        result: AppResult<QuotePage>,
        page: Int,
        keepRows: Boolean,
    ) {
        when (result) {
            is AppResult.Success -> {
                val data = result.data
                flow.update { previous ->
                    val merged = if (page == 1 || !keepRows) data.rows else previous.rows + data.rows
                    previous.copy(
                        rows = merged,
                        page = page,
                        total = data.total,
                        hasMore = data.hasMore,
                        isLoading = false,
                        isLoadingMore = false,
                        isRefreshing = false,
                        error = null,
                        loadedAtMillis = System.currentTimeMillis(),
                    )
                }
            }
            is AppResult.Error -> {
                flow.update {
                    it.copy(
                        isLoading = false,
                        isLoadingMore = false,
                        isRefreshing = false,
                        // 加载第 2 页失败不要清空已有数据，否则用户「滚到底刷一下全没了」
                        error = if (page == 1) result.error else it.error,
                    )
                }
            }
        }
    }

    // ── 板块 ─────────────────────────────────────────────────────────────────

    fun selectSectorKind(kind: SectorKind) {
        _sectorState.update {
            it.copy(kind = kind, rows = if (it.kind == kind) it.rows else emptyList(), error = null)
        }
        loadSector(kind, forceRefresh = false)
    }

    fun refreshSectors() = loadSector(_sectorState.value.kind, forceRefresh = true)

    private fun loadSector(kind: SectorKind, forceRefresh: Boolean) {
        val state = _sectorState.value
        if (state.rows.isNotEmpty() && state.kind == kind && !forceRefresh) {
            return
        }
        _sectorState.update { it.copy(kind = kind, isLoading = true, error = null) }
        viewModelScope.launch {
            when (val result = repository.getSectors(kind, MarketSort.CHANGE, desc = true, forceRefresh = forceRefresh)) {
                is AppResult.Success -> {
                    _sectorState.update {
                        it.copy(kind = kind, rows = result.data, isLoading = false, error = null)
                    }
                }
                is AppResult.Error -> {
                    _sectorState.update { it.copy(isLoading = false, error = result.error) }
                }
            }
        }
    }

    fun retryModule() {
        if (isSectorDetail) {
            loadSectorConstituents(forceRefresh = true)
        } else if (module == MarketModule.BOARD) {
            loadSector(_sectorState.value.kind, forceRefresh = true)
        } else if (hasSegments) {
            refreshSegment(_selectedSegment.value)
        } else {
            loadSingle(forceRefresh = true)
        }
    }

    companion object {
        const val PAGE_SIZE = 100
    }
}
