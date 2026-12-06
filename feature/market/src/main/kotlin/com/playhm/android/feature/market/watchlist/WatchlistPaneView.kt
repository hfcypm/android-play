package com.playhm.android.feature.market.watchlist

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.widget.FrameLayout
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.playhm.android.core.designsystem.R as DesignR
import com.playhm.android.core.model.WatchlistStockItem
import com.playhm.android.core.ui.ext.attachInfiniteScrollListener
import com.playhm.android.core.ui.view.market.QuotePalette
import com.playhm.android.feature.market.databinding.ViewWatchlistPaneBinding
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * 自选股面板（可内嵌）。
 *
 * 只是为了「一份 UI 两处用」：`MarketWatchlistActivity` 的独立页和 `MarketHubActivity`
 * 的自选页签共用它，避免把同一套列表 / 空态 / 分页绑定逻辑抄两遍。
 *
 * **不持有 ViewModel** —— 由宿主 Activity 提供 [MarketWatchlistViewModel] 与配色。
 *
 * 绑定时机是这里唯一需要小心的地方：`bind()` 通常在 `Activity.onCreate` 里调用，
 * 此刻视图可能尚未 attach 到窗口，`findViewTreeLifecycleOwner()` 会返回 null。
 * 直接 `?: return` 会导致**列表永远不刷新**（且不报错），因此改为
 * 「记下参数 → attach 之后再真正订阅」，见 [onAttachedToWindow]。
 */
class WatchlistPaneView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    private val binding = ViewWatchlistPaneBinding.inflate(LayoutInflater.from(context), this, true)

    private val adapter = MarketWatchlistAdapter(
        onClick = { item -> itemClickListener?.invoke(item) },
        onRemove = { item -> currentViewModel?.remove(item) },
    )

    private var currentViewModel: MarketWatchlistViewModel? = null
    private var itemClickListener: ((WatchlistStockItem) -> Unit)? = null
    private var searchLauncher: (() -> Unit)? = null
    private var lastScrollSignal: Long = 0L
    private var observeJob: Job? = null

    init {
        binding.rvWatchlist.layoutManager = LinearLayoutManager(context)
        binding.rvWatchlist.adapter = adapter
        binding.rvWatchlist.attachInfiniteScrollListener { currentViewModel?.loadMore() }
        binding.btnWatchlistEmptyCta.setOnClickListener { searchLauncher?.invoke() }
    }

    fun setPalette(palette: QuotePalette) {
        adapter.palette = palette
        binding.swipeWatchlist.setColorSchemeColors(palette.accentLine)
    }

    /**
     * 绑定 ViewModel。可以在 `onCreate` 里调用 —— 若此时还没 attach，订阅会推迟到 attach 之后。
     */
    fun bind(
        viewModel: MarketWatchlistViewModel,
        onClick: (WatchlistStockItem) -> Unit,
        onSearch: () -> Unit,
    ) {
        currentViewModel = viewModel
        itemClickListener = onClick
        searchLauncher = onSearch

        binding.swipeWatchlist.setOnRefreshListener { viewModel.refresh() }

        // 重复 bind（如 Fragment 重建）时先断开旧的
        observeJob?.cancel()
        observeJob = null
        startObservingIfPossible()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startObservingIfPossible()
    }

    override fun onDetachedFromWindow() {
        observeJob?.cancel()
        observeJob = null
        super.onDetachedFromWindow()
    }

    /** attach 之后才能拿到 LifecycleOwner；没准备好就等下一次 attach。 */
    private fun startObservingIfPossible() {
        if (observeJob != null) return
        val viewModel = currentViewModel ?: return
        val owner: LifecycleOwner = findViewTreeLifecycleOwner() ?: return

        observeJob = owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState
                    // StateFlow 正常情况下不抛，但 `_uiState` 被下游 update 抛异常污染时
                    // 会走 error 通道 → 没有 catch 就是进程崩溃。兜住。
                    .catch { t -> Timber.e(t, "watchlist uiState collect failed") }
                    .collect { state ->
                    adapter.submitList(state.items)

                    binding.progressWatchlist.isVisible = state.isInitialLoading
                    binding.panelWatchlistEmpty.isVisible = state.isEmpty
                    binding.swipeWatchlist.isVisible = !state.isInitialLoading && !state.isEmpty
                    if (binding.swipeWatchlist.isRefreshing != state.isRefreshing) {
                        binding.swipeWatchlist.isRefreshing = state.isRefreshing
                    }

                    binding.tvWatchlistSubtitle.text = if (state.totalCount > 0) {
                        // ⚠️ 这个格式串有**两个**占位符（%1$d 总数 / %2$d 已加载），
                        // 只传一个会抛 MissingFormatArgumentException。
                        // 它被 totalCount > 0 挡着 —— 空库永远不执行、一加股票立刻执行，
                        // 正是「空列表正常、有数据就崩」的真凶。
                        context.getString(
                            DesignR.string.stock_watchlist_loaded_count,
                            state.totalCount,
                            state.items.size,
                        )
                    } else {
                        ""
                    }
                    binding.tvWatchlistSubtitle.isVisible = state.totalCount != 0

                    // 新收藏的票会被置顶 → 滚回顶部
                    if (state.scrollToTopSignal > lastScrollSignal) {
                        lastScrollSignal = state.scrollToTopSignal
                        binding.rvWatchlist.scrollToPosition(0)
                    }
                }
            }
        }
    }
}
