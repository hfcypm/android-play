package com.playhm.android.feature.market.watchlist

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.playhm.android.core.designsystem.theme.PlayHmThemeManager
import com.playhm.android.core.domain.repository.SettingsRepository
import com.playhm.android.core.model.QuoteColorScheme
import com.playhm.android.core.ui.view.market.QuoteColors
import com.playhm.android.core.ui.view.market.QuotePalette
import com.playhm.android.feature.market.databinding.ActivityMarketWatchlistBinding
import com.playhm.android.feature.market.detail.StockDetailActivity
import com.playhm.android.feature.market.search.MarketSearchActivity
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.flow.first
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

        // 列表逻辑集中在 WatchlistPaneView 里，与 Hub 的自选页签共用同一份实现
        binding.watchlistPane.setPalette(palette)
        binding.watchlistPane.bind(
            viewModel = viewModel,
            onClick = { item ->
                startActivity(
                    StockDetailActivity.createIntent(
                        context = this,
                        symbol = item.symbol,
                        initialName = item.name.ifBlank { item.code },
                    ),
                )
            },
            onSearch = { startActivity(MarketSearchActivity.createIntent(this)) },
        )
    }

    companion object {
        fun createIntent(context: Context): Intent =
            Intent(context, MarketWatchlistActivity::class.java)
    }
}
