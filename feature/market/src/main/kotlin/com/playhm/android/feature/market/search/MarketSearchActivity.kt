package com.playhm.android.feature.market.search

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.getSystemService
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.playhm.android.core.designsystem.R as DesignR
import com.playhm.android.core.designsystem.theme.PlayHmThemeManager
import com.playhm.android.core.domain.repository.SettingsRepository
import com.playhm.android.core.model.QuoteColorScheme
import com.playhm.android.core.model.StockQuoteDetail
import com.playhm.android.core.model.StockSearchCandidate
import com.playhm.android.core.model.market.MarketFormat
import com.playhm.android.core.ui.ext.dp
import com.playhm.android.core.ui.view.market.QuoteColors
import com.playhm.android.core.ui.view.market.QuotePalette
import com.playhm.android.feature.market.detail.StockQuoteDetailActivity
import com.playhm.android.feature.market.databinding.ActivityMarketSearchBinding
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * 个股搜索页（从 lab 的 `StockSearchActivity` 迁移）。
 *
 * 两个状态共用一屏：
 * - **发现态**（输入为空）：核心指数 + 热门股，都可以直接点进详情；
 * - **结果态**（输入非空）：结果列表，右侧 `+`/`✓` 收藏。
 *
 * 点结果进入**本模块**的 `StockQuoteDetailActivity`（旧 lab 详情页已删除）。
 */
@AndroidEntryPoint
class MarketSearchActivity : AppCompatActivity() {

    @Inject
    lateinit var settingsRepository: SettingsRepository

    private lateinit var binding: ActivityMarketSearchBinding
    private val viewModel: MarketSearchViewModel by viewModels()

    private lateinit var adapter: MarketSearchAdapter
    private var palette: QuotePalette = QuotePalette.default()
    private var colorScheme: QuoteColorScheme = QuoteColorScheme.RED_UP

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val settings = runBlocking { settingsRepository.userSettings.first() }
        theme.applyStyle(PlayHmThemeManager.skinOverlayResId(settings.skin), true)
        colorScheme = settings.quoteColorScheme
        palette = QuoteColors.from(this, colorScheme)

        binding = ActivityMarketSearchBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.skinDecorMarketSearch.skin = settings.skin

        ViewCompat.setOnApplyWindowInsetsListener(binding.layoutMarketSearchRoot) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(top = bars.top, bottom = bars.bottom)
            insets
        }

        binding.btnSearchBack.setOnClickListener { finish() }
        binding.btnClearSearchQuery.setOnClickListener {
            binding.etSearchQuery.setText("")
            viewModel.updateQuery("")
        }

        setupSearchInput()
        setupResultList()
        observeState()
    }

    private fun setupSearchInput() {
        binding.etSearchQuery.addTextChangedListener(
            object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    val text = s?.toString().orEmpty()
                    binding.btnClearSearchQuery.isVisible = text.isNotEmpty()
                    viewModel.updateQuery(text)
                }
            },
        )
        binding.etSearchQuery.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                viewModel.submitImmediate(binding.etSearchQuery.text?.toString().orEmpty())
                hideKeyboard()
                true
            } else {
                false
            }
        }
        binding.etSearchQuery.requestFocus()
    }

    private fun setupResultList() {
        adapter = MarketSearchAdapter(
            onClick = { candidate ->
                startActivity(
                    StockQuoteDetailActivity.createIntent(
                        context = this,
                        secId = SymbolBridge.candidateToSecId(candidate),
                        name = candidate.name.ifBlank { candidate.code },
                    ),
                )
            },
            onToggleWatchlist = { candidate -> viewModel.toggleWatchlist(candidate) },
        )
        adapter.palette = palette
        binding.rvStockSearchResults.layoutManager = LinearLayoutManager(this)
        binding.rvStockSearchResults.adapter = adapter
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    val hasQuery = state.query.isNotBlank()

                    binding.scrollSearchDiscovery.isVisible = !hasQuery
                    binding.layoutSearchResultsPanel.isVisible = hasQuery
                    binding.progressStockSearch.isVisible = state.isSearching

                    adapter.submitList(state.results)
                    adapter.updateWatchedSymbols(state.watchlistSymbols)

                    binding.tvSearchResultsSummary.text = if (hasQuery && state.results.isNotEmpty()) {
                        getString(DesignR.string.stock_search_results_count, state.results.size)
                    } else {
                        ""
                    }
                    binding.tvStockSearchEmpty.isVisible = state.showEmpty

                    if (!hasQuery) {
                        renderDiscovery(state.coreIndices, state.hotStocks)
                    }
                }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.watchlistEvents.collect { event ->
                    val res = if (event.added) {
                        DesignR.string.stock_watchlist_toast_added
                    } else {
                        DesignR.string.stock_watchlist_toast_removed
                    }
                    Toast.makeText(this@MarketSearchActivity, getString(res, event.displayName), Toast.LENGTH_SHORT)
                        .show()
                }
            }
        }
    }

    /** 发现区：核心指数三行 + 热门股若干行，直接复用同一个行布局。 */
    private fun renderDiscovery(indices: List<StockQuoteDetail>, hot: List<StockSearchCandidate>) {
        binding.containerCoreIndices.removeAllViews()
        indices.forEach { quote ->
            binding.containerCoreIndices.addView(
                buildDiscoveryRow(
                    name = quote.name,
                    code = quote.symbol.uppercase(),
                    price = quote.price,
                    changePct = quote.changePercent,
                    boardLabel = null,
                    onClick = {
                        startActivity(
                            StockQuoteDetailActivity.createIntent(
                                context = this,
                                secId = SymbolBridge.symbolToSecId(quote.symbol),
                                name = quote.name,
                            ),
                        )
                    },
                ),
            )
        }
        if (indices.isEmpty()) {
            binding.containerCoreIndices.addView(buildPlaceholder())
        }

        binding.containerHotStocks.removeAllViews()
        hot.forEach { candidate ->
            binding.containerHotStocks.addView(
                buildDiscoveryRow(
                    name = candidate.name.ifBlank { candidate.code },
                    code = candidate.displayCode,
                    price = candidate.price,
                    changePct = candidate.changePercent,
                    boardLabel = candidate.board.labelZh,
                    onClick = {
                        startActivity(
                            StockQuoteDetailActivity.createIntent(
                                context = this,
                                secId = SymbolBridge.candidateToSecId(candidate),
                                name = candidate.name.ifBlank { candidate.code },
                            ),
                        )
                    },
                ),
            )
        }
    }

    @Suppress("LongMethod")
    private fun buildDiscoveryRow(
        name: String,
        code: String,
        price: Double?,
        changePct: Double?,
        boardLabel: String?,
        onClick: () -> Unit,
    ): android.view.View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(11), dp(12), dp(11))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(8) }
            isClickable = true
            isFocusable = true
            setBackgroundResource(DesignR.drawable.bg_glass_card)
            setOnClickListener { onClick() }
        }

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        textCol.addView(
            TextView(this).apply {
                text = name
                textSize = 14f
                setTextColor(palette.textPrimary)
                paint.isFakeBoldText = true
            },
        )
        textCol.addView(
            TextView(this).apply {
                text = if (boardLabel.isNullOrBlank()) code else "$boardLabel · $code"
                textSize = 11f
                setTextColor(palette.textTertiary)
            },
        )
        row.addView(textCol)

        val valueCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
        }
        valueCol.addView(
            TextView(this).apply {
                text = MarketFormat.price(price)
                textSize = 14f
                setTextColor(palette.textPrimary)
            },
        )
        valueCol.addView(
            TextView(this).apply {
                text = MarketFormat.pctWithArrow(changePct)
                textSize = 11f
                setTextColor(
                    when {
                        changePct == null || changePct == 0.0 -> palette.flat
                        changePct > 0.0 -> palette.up
                        else -> palette.down
                    },
                )
            },
        )
        row.addView(valueCol)
        return row
    }

    /** 发现区拿不到指数时的占位（不报错、不留空白）。 */
    private fun buildPlaceholder(): android.view.View =
        TextView(this).apply {
            text = "—"
            textSize = 12f
            setTextColor(palette.textTertiary)
            setPadding(0, dp(6), 0, dp(6))
        }

    private fun hideKeyboard() {
        getSystemService<InputMethodManager>()
            ?.hideSoftInputFromWindow(binding.etSearchQuery.windowToken, 0)
    }

    companion object {
        fun createIntent(context: Context): Intent =
            Intent(context, MarketSearchActivity::class.java)
    }
}
