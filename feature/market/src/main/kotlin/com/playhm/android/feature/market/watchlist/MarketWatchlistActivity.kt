package com.playhm.android.feature.market.watchlist

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.core.view.isGone
import com.playhm.android.core.designsystem.R as DesignR
import com.playhm.android.core.designsystem.theme.PlayHmThemeManager
import com.playhm.android.core.domain.repository.SettingsRepository
import com.playhm.android.core.model.QuoteColorScheme
import com.playhm.android.core.model.WatchlistStockItem
import com.playhm.android.core.ui.ext.attachInfiniteScrollListener
import com.playhm.android.core.ui.view.market.QuoteColors
import com.playhm.android.core.ui.view.market.QuotePalette
import com.playhm.android.feature.market.databinding.ActivityMarketWatchlistBinding
import com.playhm.android.feature.market.detail.StockQuoteDetailActivity
import com.playhm.android.feature.market.search.MarketSearchActivity
import com.playhm.android.feature.market.search.SymbolBridge
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * 自选股页（从 lab 的 `StockWatchlistViewModel` / `WatchlistStockAdapter` 迁移而来）。
 *
 * 与旧实现的差别：
 * - 数据走本模块统一的 [com.playhm.android.core.domain.repository.MarketRepository]；
 * - 列表项点击进入**本模块**的个股详情页（`StockQuoteDetailActivity`），
 *   不再跳 lab 里那套旧详情页；
 * - 涨跌配色跟随用户设置（红涨/绿涨），与行情榜单一致。
 */
@AndroidEntryPoint
class MarketWatchlistActivity : AppCompatActivity() {

    @Inject
    lateinit var settingsRepository: SettingsRepository

    private lateinit var binding: ActivityMarketWatchlistBinding
    private val viewModel: MarketWatchlistViewModel by viewModels()

    private lateinit var adapter: MarketWatchlistAdapter
    private var palette: QuotePalette = QuotePalette.default()
    private var colorScheme: QuoteColorScheme = QuoteColorScheme.RED_UP

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val settings = runBlocking { settingsRepository.userSettings.first() }
        theme.applyStyle(PlayHmThemeManager.skinOverlayResId(settings.skin), true)
        colorScheme = settings.quoteColorScheme
        palette = QuoteColors.from(this, colorScheme)

        binding = ActivityMarketWatchlistBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.skinDecorMarketWatchlist.skin = settings.skin

        ViewCompat.setOnApplyWindowInsetsListener(binding.layoutMarketWatchlistRoot) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(top = bars.top, bottom = bars.bottom)
            insets
        }

        binding.btnWatchlistBack.setOnClickListener { finish() }
        binding.btnWatchlistSearch.setOnClickListener {
            startActivity(MarketSearchActivity.createIntent(this))
        }
        binding.btnWatchlistRefresh.setOnClickListener { viewModel.refresh() }
        binding.btnWatchlistEmptyCta.setOnClickListener {
            startActivity(MarketSearchActivity.createIntent(this))
        }

        setupList()
        binding.swipeWatchlist.setColorSchemeColors(palette.accentLine)
        binding.swipeWatchlist.setOnRefreshListener { viewModel.refresh() }

        observeState()
    }

    private fun setupList() {
        adapter = MarketWatchlistAdapter(
            onClick = { item ->
                startActivity(
                    StockQuoteDetailActivity.createIntent(
                        context = this,
                        secId = SymbolBridge.symbolToSecId(item.symbol),
                        name = item.name.ifBlank { item.code },
                    ),
                )
            },
            onRemove = { item -> viewModel.remove(item) },
        )
        adapter.palette = palette
        binding.rvWatchlist.layoutManager = LinearLayoutManager(this)
        binding.rvWatchlist.adapter = adapter
        binding.rvWatchlist.attachInfiniteScrollListener { viewModel.loadMore() }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    adapter.submitList(state.items)

                    binding.progressWatchlist.isVisible = state.isInitialLoading
                    binding.panelWatchlistEmpty.isVisible = state.isEmpty
                    binding.swipeWatchlist.isVisible = !state.isInitialLoading && !state.isEmpty
                    if (binding.swipeWatchlist.isRefreshing != state.isRefreshing) {
                        binding.swipeWatchlist.isRefreshing = state.isRefreshing
                    }

                    binding.tvWatchlistSubtitle.text = if (state.totalCount > 0) {
                        getString(DesignR.string.stock_watchlist_loaded_count, state.totalCount)
                    } else {
                        ""
                    }
                    binding.tvWatchlistSubtitle.isGone = state.totalCount == 0

                    // 新收藏的票会被置顶 → 滚回顶部
                    if (state.scrollToTopSignal > lastScrollSignal) {
                        lastScrollSignal = state.scrollToTopSignal
                        binding.rvWatchlist.scrollToPosition(0)
                    }
                }
            }
        }
    }

    private var lastScrollSignal: Long = 0L

    companion object {
        fun createIntent(context: Context): Intent =
            Intent(context, MarketWatchlistActivity::class.java)
    }
}
