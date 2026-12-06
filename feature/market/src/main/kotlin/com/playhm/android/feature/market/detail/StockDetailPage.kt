package com.playhm.android.feature.market.detail

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.designsystem.R as DesignR
import com.playhm.android.core.designsystem.theme.PlayHmThemeManager
import com.playhm.android.core.domain.repository.MarketRepository
import com.playhm.android.core.domain.repository.SettingsRepository
import com.playhm.android.core.model.StockBookLevel
import com.playhm.android.core.model.StockCandleBar
import com.playhm.android.core.model.StockChartPeriod
import com.playhm.android.core.model.StockIntradaySeries
import com.playhm.android.core.model.StockMarketBoard
import com.playhm.android.core.model.StockQuoteDetail
import com.playhm.android.core.ui.ext.dp
import com.playhm.android.core.ui.ext.launchOnStarted
import com.playhm.android.core.ui.ext.toFriendlyMessage
import com.playhm.android.feature.market.databinding.ActivityStockDetailBinding
import com.playhm.android.feature.market.search.MarketSearchActivity
import com.playhm.android.feature.market.search.WatchlistToggleEvent
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Locale
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

data class StockDetailUiState(
    val symbol: String,
    val initialName: String = "",
    val quote: StockQuoteDetail? = null,
    val isInWatchlist: Boolean = false,
    val isQuoteLoading: Boolean = true,
    val selectedPeriod: StockChartPeriod = StockChartPeriod.INTRADAY_1D,
    val intradaySeries: StockIntradaySeries? = null,
    val klineBars: List<StockCandleBar> = emptyList(),
    val isChartLoading: Boolean = true,
    val chartError: Throwable? = null,
    val quoteError: Throwable? = null,
)

@HiltViewModel
class StockDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: MarketRepository,
) : ViewModel() {

    private val symbol: String = (savedStateHandle.get<String>(StockDetailActivity.EXTRA_SYMBOL) ?: "sh600519")
        .trim()
        .lowercase(Locale.ROOT)
    private val initialName: String = savedStateHandle.get<String>(StockDetailActivity.EXTRA_NAME).orEmpty()

    private val _uiState = MutableStateFlow(
        StockDetailUiState(symbol = symbol, initialName = initialName),
    )
    val uiState: StateFlow<StockDetailUiState> = _uiState.asStateFlow()

    private val _watchlistEvents = Channel<WatchlistToggleEvent>(Channel.BUFFERED)
    val watchlistEvents = _watchlistEvents.receiveAsFlow()

    private val intradayCache = mutableMapOf<Int, StockIntradaySeries>()
    private val klineCache = mutableMapOf<StockChartPeriod, List<StockCandleBar>>()
    private var chartJob: Job? = null

    init {
        viewModelScope.launch {
            repository.observeIsInWatchlist(symbol).collect { watched ->
                _uiState.update { it.copy(isInWatchlist = watched) }
            }
        }
        refreshAll(forceChartReload = true)
    }

    fun toggleWatchlist() {
        val snapshot = _uiState.value
        val quote = snapshot.quote
        val code = quote?.code ?: symbol.drop(2)
        val name = quote?.name?.ifBlank { snapshot.initialName } ?: snapshot.initialName.ifBlank { code }
        val board = quote?.board ?: inferBoardFromSymbol(symbol)

        viewModelScope.launch {
            val added = repository.toggleWatchlist(
                symbol = symbol,
                code = code,
                name = name,
                board = board,
                price = quote?.price,
                change = quote?.change,
                changePercent = quote?.changePercent,
            )
            _watchlistEvents.send(
                WatchlistToggleEvent(
                    symbol = symbol,
                    displayName = name,
                    added = added,
                ),
            )
        }
    }

    fun selectPeriod(period: StockChartPeriod) {
        if (_uiState.value.selectedPeriod == period && !_uiState.value.isChartLoading && _uiState.value.chartError == null) {
            return
        }
        _uiState.update { it.copy(selectedPeriod = period, chartError = null) }
        loadChartForPeriod(period, forceNetwork = false)
    }

    fun refreshAll(forceChartReload: Boolean = true) {
        loadQuote()
        loadChartForPeriod(_uiState.value.selectedPeriod, forceNetwork = forceChartReload)
    }

    private fun loadQuote() {
        _uiState.update { it.copy(isQuoteLoading = true, quoteError = null) }
        viewModelScope.launch {
            when (val res = repository.getStockQuote(symbol)) {
                is AppResult.Success -> {
                    _uiState.update {
                        it.copy(
                            quote = res.data,
                            isQuoteLoading = false,
                            quoteError = null,
                        )
                    }
                }
                is AppResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isQuoteLoading = false,
                            quoteError = res.error,
                        )
                    }
                }
            }
        }
    }

    private fun loadChartForPeriod(period: StockChartPeriod, forceNetwork: Boolean) {
        chartJob?.cancel()
        if (!forceNetwork) {
            when (period) {
                StockChartPeriod.INTRADAY_1D -> intradayCache[1]?.let { cached ->
                    _uiState.update {
                        it.copy(intradaySeries = cached, isChartLoading = false, chartError = null)
                    }
                    return
                }
                StockChartPeriod.INTRADAY_5D -> intradayCache[5]?.let { cached ->
                    _uiState.update {
                        it.copy(intradaySeries = cached, isChartLoading = false, chartError = null)
                    }
                    return
                }
                else -> klineCache[period]?.let { cached ->
                    _uiState.update {
                        it.copy(klineBars = cached, isChartLoading = false, chartError = null)
                    }
                    return
                }
            }
        }

        _uiState.update { it.copy(isChartLoading = true, chartError = null) }
        chartJob = viewModelScope.launch {
            when (period) {
                StockChartPeriod.INTRADAY_1D,
                StockChartPeriod.INTRADAY_5D,
                -> {
                    val days = if (period == StockChartPeriod.INTRADAY_5D) 5 else 1
                    when (val res = repository.getIntradaySeries(symbol, days)) {
                        is AppResult.Success -> {
                            intradayCache[days] = res.data
                            _uiState.update {
                                it.copy(
                                    intradaySeries = res.data,
                                    isChartLoading = false,
                                    chartError = null,
                                )
                            }
                        }
                        is AppResult.Error -> {
                            _uiState.update {
                                it.copy(isChartLoading = false, chartError = res.error)
                            }
                        }
                    }
                }
                StockChartPeriod.KLINE_DAY,
                StockChartPeriod.KLINE_WEEK,
                StockChartPeriod.KLINE_MONTH,
                -> {
                    when (val res = repository.getKlineSeries(symbol, period, count = 120)) {
                        is AppResult.Success -> {
                            klineCache[period] = res.data.bars
                            _uiState.update {
                                it.copy(
                                    klineBars = res.data.bars,
                                    isChartLoading = false,
                                    chartError = null,
                                )
                            }
                        }
                        is AppResult.Error -> {
                            _uiState.update {
                                it.copy(isChartLoading = false, chartError = res.error)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun inferBoardFromSymbol(sym: String): StockMarketBoard = when {
        sym.startsWith("bj") -> StockMarketBoard.BJ
        sym.startsWith("sh68") -> StockMarketBoard.SH_STAR
        sym.startsWith("sz30") -> StockMarketBoard.SZ_CHINEXT
        sym.startsWith("sh000") || sym.startsWith("sz399") -> StockMarketBoard.INDEX
        sym.startsWith("sz") -> StockMarketBoard.SZ_MAIN
        else -> StockMarketBoard.SH_MAIN
    }
}

@AndroidEntryPoint
class StockDetailActivity : AppCompatActivity() {

    @Inject
    lateinit var settingsRepository: SettingsRepository

    private val viewModel: StockDetailViewModel by viewModels()
    private lateinit var binding: ActivityStockDetailBinding

    private var lastRenderedPeriod: StockChartPeriod? = null
    private var lastRenderedSeriesRef: Any? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val settings = runBlocking { settingsRepository.userSettings.first() }
        theme.applyStyle(PlayHmThemeManager.skinOverlayResId(settings.skin), true)

        binding = ActivityStockDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.skinDecorStockDetail.skin = settings.skin

        ViewCompat.setOnApplyWindowInsetsListener(binding.layoutStockDetailRoot) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(top = bars.top, bottom = bars.bottom)
            insets
        }

        val palette = StockColorPalette.from(this)
        binding.swipeRefreshStockDetail.setColorSchemeColors(palette.accent)
        binding.swipeRefreshStockDetail.setOnRefreshListener {
            viewModel.refreshAll(forceChartReload = true)
        }

        binding.btnStockDetailBack.setOnClickListener { finish() }
        binding.btnStockDetailRefresh.setOnClickListener {
            viewModel.refreshAll(forceChartReload = true)
        }
        binding.btnStockDetailSearch.setOnClickListener {
            startActivity(MarketSearchActivity.createIntent(this))
        }
        // Both top-right toolbar button and Pankou card top-right button toggle local DB watchlist
        binding.btnStockDetailWatchlist.setOnClickListener {
            viewModel.toggleWatchlist()
        }
        binding.btnPankouWatchlist.setOnClickListener {
            viewModel.toggleWatchlist()
        }

        binding.layoutToolbarStockIdentity.setOnClickListener {
            val code = viewModel.uiState.value.quote?.code ?: viewModel.uiState.value.symbol.drop(2)
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("stock_code", code))
            Toast.makeText(
                this,
                getString(DesignR.string.stock_detail_copy_code, code),
                Toast.LENGTH_SHORT,
            ).show()
        }

        setupPeriodTabs()
        setupChartScrubbing(palette)

        binding.tvChartError.setOnClickListener {
            viewModel.refreshAll(forceChartReload = true)
        }

        launchOnStarted {
            viewModel.uiState.collect { state ->
                binding.swipeRefreshStockDetail.isRefreshing = state.isQuoteLoading && state.quote != null
                styleWatchlistCapsuleButton(
                    button = binding.btnStockDetailWatchlist,
                    isWatched = state.isInWatchlist,
                    palette = palette,
                )
                styleWatchlistCapsuleButton(
                    button = binding.btnPankouWatchlist,
                    isWatched = state.isInWatchlist,
                    palette = palette,
                )
                renderToolbarAndHero(state, palette)
                renderPeriodTabStyles(state.selectedPeriod, palette)
                renderChartSection(state)
                state.quote?.let { quote ->
                    renderPankouMetrics(quote, palette)
                    renderOrderBook(quote, palette)
                }
            }
        }

        launchOnStarted {
            viewModel.watchlistEvents.collect { evt ->
                val msgRes = if (evt.added) {
                    DesignR.string.stock_watchlist_toast_added
                } else {
                    DesignR.string.stock_watchlist_toast_removed
                }
                Toast.makeText(
                    this@StockDetailActivity,
                    getString(msgRes, evt.displayName),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    private fun setupPeriodTabs() {
        val mapping = mapOf(
            binding.tabPeriodIntraday1d to StockChartPeriod.INTRADAY_1D,
            binding.tabPeriodIntraday5d to StockChartPeriod.INTRADAY_5D,
            binding.tabPeriodKlineDay to StockChartPeriod.KLINE_DAY,
            binding.tabPeriodKlineWeek to StockChartPeriod.KLINE_WEEK,
            binding.tabPeriodKlineMonth to StockChartPeriod.KLINE_MONTH,
        )
        mapping.forEach { (tabView, period) ->
            tabView.setOnClickListener { viewModel.selectPeriod(period) }
        }
    }

    private fun setupChartScrubbing(palette: StockColorPalette) {
        binding.chartStockInteractive.onScrubListener = { scrub ->
            binding.tvChartScrubPrimary.text = scrub.headline
            binding.tvChartScrubPrimary.setTextColor(
                if (scrub.isActive) {
                    palette.colorForDelta(scrub.deltaSign.toDouble())
                } else {
                    palette.secondaryText
                },
            )
            binding.tvChartScrubSecondary.isVisible = scrub.isActive && scrub.subline.isNotBlank()
            binding.tvChartScrubSecondary.text = scrub.subline
        }
    }

    private fun renderPeriodTabStyles(selected: StockChartPeriod, palette: StockColorPalette) {
        val tabs = listOf(
            binding.tabPeriodIntraday1d to StockChartPeriod.INTRADAY_1D,
            binding.tabPeriodIntraday5d to StockChartPeriod.INTRADAY_5D,
            binding.tabPeriodKlineDay to StockChartPeriod.KLINE_DAY,
            binding.tabPeriodKlineWeek to StockChartPeriod.KLINE_WEEK,
            binding.tabPeriodKlineMonth to StockChartPeriod.KLINE_MONTH,
        )
        tabs.forEach { (view, period) ->
            val isSelected = period == selected
            if (isSelected) {
                view.setBackgroundResource(DesignR.drawable.bg_accent_pill_button)
                view.setTextColor(Color.WHITE)
            } else {
                view.background = null
                view.setTextColor(palette.secondaryText)
            }
        }
        binding.tvChartQfqBadge.isVisible = selected in setOf(
            StockChartPeriod.KLINE_DAY,
            StockChartPeriod.KLINE_WEEK,
            StockChartPeriod.KLINE_MONTH,
        )
    }

    private fun renderToolbarAndHero(state: StockDetailUiState, palette: StockColorPalette) {
        val quote = state.quote
        val isEn = resources.configuration.locales.get(0)?.language == "en"

        if (quote == null) {
            binding.tvStockDetailName.text = state.initialName.ifBlank { getString(DesignR.string.stock_detail_title) }
            binding.tvStockDetailCode.text = state.symbol.uppercase(Locale.ROOT)
            binding.tvStockDetailBoardPill.isVisible = false
            if (state.quoteError != null) {
                binding.tvHeroLatestPrice.text = "--"
                binding.tvHeroUpdateTime.text = state.quoteError.toFriendlyMessage(this)
            }
            return
        }

        binding.tvStockDetailName.text = quote.name
        binding.tvStockDetailBoardPill.isVisible = true
        binding.tvStockDetailBoardPill.text = if (isEn) quote.board.labelEn else quote.board.labelZh
        binding.tvStockDetailCode.text = if (quote.source.isNotBlank()) {
            "${quote.displayCode} · ${quote.source}"
        } else {
            quote.displayCode
        }

        val deltaColor = palette.colorForDelta(quote.change)
        binding.tvHeroLatestPrice.text = String.format(Locale.US, "%.2f", quote.price)
        binding.tvHeroLatestPrice.setTextColor(deltaColor)

        val sign = if (quote.change > 0.0) "+" else ""
        binding.tvHeroPriceChange.text = "$sign${String.format(Locale.US, "%.2f", quote.change)}"
        binding.tvHeroPriceChange.setTextColor(deltaColor)

        binding.tvHeroPctPill.text = "$sign${String.format(Locale.US, "%.2f%%", quote.changePercent)}"
        binding.tvHeroPctPill.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(6).toFloat()
            setColor(palette.pillColorForDelta(quote.change))
        }

        binding.tvHeroUpdateTime.text = listOf(quote.updateTime, quote.source)
            .filter { it.isNotBlank() }
            .joinToString(" · ")

        // Day Low <-> High range bar
        binding.tvRangeLowLabel.text = "${getString(DesignR.string.stock_metric_low)} ${String.format(Locale.US, "%.2f", quote.low)}"
        binding.tvRangeHighLabel.text = "${getString(DesignR.string.stock_metric_high)} ${String.format(Locale.US, "%.2f", quote.high)}"
        val span = (quote.high - quote.low).takeIf { it > 0.0001 } ?: 1.0
        val progress = (((quote.price - quote.low) / span) * 100.0).roundToInt().coerceIn(0, 100)
        binding.progressDayRange.progress = progress
        binding.progressDayRange.progressTintList = ColorStateList.valueOf(deltaColor)
    }

    private fun renderChartSection(state: StockDetailUiState) {
        binding.progressChartLoading.isVisible = state.isChartLoading
        if (state.chartError != null && !state.isChartLoading) {
            binding.tvChartError.isVisible = true
            binding.tvChartError.text = "${state.chartError.toFriendlyMessage(this)} · ${getString(DesignR.string.common_retry)}"
            binding.chartStockInteractive.clearChart()
            return
        }
        binding.tvChartError.isVisible = false
        if (state.isChartLoading) return

        when (state.selectedPeriod) {
            StockChartPeriod.INTRADAY_1D,
            StockChartPeriod.INTRADAY_5D,
            -> {
                val series = state.intradaySeries ?: return
                if (lastRenderedPeriod != state.selectedPeriod || lastRenderedSeriesRef !== series) {
                    lastRenderedPeriod = state.selectedPeriod
                    lastRenderedSeriesRef = series
                    binding.chartStockInteractive.submitIntraday(series)
                }
            }
            StockChartPeriod.KLINE_DAY,
            StockChartPeriod.KLINE_WEEK,
            StockChartPeriod.KLINE_MONTH,
            -> {
                val bars = state.klineBars
                if (bars.isEmpty()) return
                if (lastRenderedPeriod != state.selectedPeriod || lastRenderedSeriesRef !== bars) {
                    lastRenderedPeriod = state.selectedPeriod
                    lastRenderedSeriesRef = bars
                    binding.chartStockInteractive.submitKline(bars)
                }
            }
        }
    }

    private fun renderPankouMetrics(quote: StockQuoteDetail, palette: StockColorPalette) {
        binding.containerPankouGrid.removeAllViews()

        data class MetricCell(val label: String, val value: String, val valueColor: Int = palette.primaryText)

        val openColor = palette.colorForDelta(quote.open - quote.prevClose)
        val highColor = palette.colorForDelta(quote.high - quote.prevClose)
        val lowColor = palette.colorForDelta(quote.low - quote.prevClose)

        val cells = buildList {
            add(MetricCell(getString(DesignR.string.stock_metric_open), fmtNum(quote.open), openColor))
            add(MetricCell(getString(DesignR.string.stock_metric_high), fmtNum(quote.high), highColor))
            add(MetricCell(getString(DesignR.string.stock_metric_volume), fmtHands(quote.volumeHands)))

            add(MetricCell(getString(DesignR.string.stock_metric_prev_close), fmtNum(quote.prevClose)))
            add(MetricCell(getString(DesignR.string.stock_metric_low), fmtNum(quote.low), lowColor))
            add(MetricCell(getString(DesignR.string.stock_metric_amount), fmtYuan(quote.amountYuan)))

            add(MetricCell(getString(DesignR.string.stock_metric_turnover), quote.turnoverRate?.let { "${fmtNum(it)}%" } ?: "--"))
            add(MetricCell(getString(DesignR.string.stock_metric_amplitude), quote.amplitude?.let { "${fmtNum(it)}%" } ?: "--"))
            add(MetricCell(getString(DesignR.string.stock_metric_vol_ratio), quote.volumeRatio?.let(::fmtNum) ?: "--"))

            if (!quote.isIndex) {
                add(MetricCell(getString(DesignR.string.stock_metric_pe), quote.peTtm?.let(::fmtNum) ?: "--"))
                add(MetricCell(getString(DesignR.string.stock_metric_pb), quote.pb?.let(::fmtNum) ?: "--"))
                add(MetricCell(getString(DesignR.string.stock_metric_total_cap), quote.totalMarketCapYi?.let(::fmtYi) ?: "--"))

                add(MetricCell(getString(DesignR.string.stock_metric_limit_up), quote.limitUp?.let(::fmtNum) ?: "--", palette.upRed))
                add(MetricCell(getString(DesignR.string.stock_metric_limit_down), quote.limitDown?.let(::fmtNum) ?: "--", palette.downGreen))
                add(MetricCell(getString(DesignR.string.stock_metric_float_cap), quote.floatMarketCapYi?.let(::fmtYi) ?: "--"))
            }
        }

        cells.chunked(3).forEachIndexed { rowIdx, rowCells ->
            val rowLayout = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (rowIdx > 0) topMargin = dp(10)
                }
            }
            rowCells.forEachIndexed { colIdx, cell ->
                val cellBox = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundResource(DesignR.drawable.bg_pill_unselected)
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (colIdx > 0) marginStart = dp(8)
                    }
                }
                cellBox.addView(
                    TextView(this).apply {
                        text = cell.label
                        textSize = 11f
                        maxLines = 1
                        setTextColor(palette.tertiaryText)
                    },
                )
                cellBox.addView(
                    TextView(this).apply {
                        text = cell.value
                        textSize = 13f
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                        setTextColor(cell.valueColor)
                        setPadding(0, dp(3), 0, 0)
                    },
                )
                rowLayout.addView(cellBox)
            }
            binding.containerPankouGrid.addView(rowLayout)
        }
    }

    private fun renderOrderBook(quote: StockQuoteDetail, palette: StockColorPalette) {
        val hasOrderBook = !quote.isIndex && (quote.bidLevels.isNotEmpty() || quote.askLevels.isNotEmpty())
        binding.cardStockOrderBook.isVisible = hasOrderBook
        if (!hasOrderBook) return

        val totalBidVol = quote.bidLevels.sumOf { it.volumeHands }
        val totalAskVol = quote.askLevels.sumOf { it.volumeHands }
        val sumBook = (totalBidVol + totalAskVol).coerceAtLeast(1L)
        val bidRatio = ((totalBidVol * 100.0) / sumBook).roundToInt().coerceIn(0, 100)
        val askRatio = 100 - bidRatio

        binding.tvOrderBookBidPct.text = getString(DesignR.string.stock_order_book_bid_ratio, bidRatio)
        binding.tvOrderBookBidPct.setTextColor(palette.upRed)
        binding.tvOrderBookAskPct.text = getString(DesignR.string.stock_order_book_ask_ratio, askRatio)
        binding.tvOrderBookAskPct.setTextColor(palette.downGreen)

        binding.progressOrderBookRatio.progress = bidRatio
        binding.progressOrderBookRatio.progressTintList = ColorStateList.valueOf(palette.upRed)
        binding.progressOrderBookRatio.progressBackgroundTintList = ColorStateList.valueOf(palette.downGreen)

        binding.containerOrderBookRows.removeAllViews()
        val maxSingleVol = maxOf(
            quote.bidLevels.maxOfOrNull { it.volumeHands } ?: 1L,
            quote.askLevels.maxOfOrNull { it.volumeHands } ?: 1L,
            1L,
        )

        val isEn = resources.configuration.locales.get(0)?.language == "en"
        val asksTopDown = (5 downTo 1).map { lvl ->
            quote.askLevels.find { it.level == lvl } ?: StockBookLevel(lvl, 0.0, 0L)
        }
        val bidsTopDown = (1..5).map { lvl ->
            quote.bidLevels.find { it.level == lvl } ?: StockBookLevel(lvl, 0.0, 0L)
        }

        // Render side-by-side 2-column order book: Left = Bid 1..5 (买盘), Right = Ask 1..5 (卖盘)
        for (i in 0 until 5) {
            val bid = bidsTopDown[i]
            val ask = asksTopDown[4 - i]
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (i > 0) topMargin = dp(6)
                }
            }
            row.addView(
                buildOrderBookHalfCell(
                    title = if (isEn) "B${bid.level}" else "买${CHINESE_NUM[bid.level - 1]}",
                    level = bid,
                    prevClose = quote.prevClose,
                    maxVol = maxSingleVol,
                    barColor = palette.upRed,
                    palette = palette,
                    isRightHalf = false,
                ),
            )
            row.addView(
                buildOrderBookHalfCell(
                    title = if (isEn) "S${ask.level}" else "卖${CHINESE_NUM[ask.level - 1]}",
                    level = ask,
                    prevClose = quote.prevClose,
                    maxVol = maxSingleVol,
                    barColor = palette.downGreen,
                    palette = palette,
                    isRightHalf = true,
                ),
            )
            binding.containerOrderBookRows.addView(row)
        }
    }

    private fun buildOrderBookHalfCell(
        title: String,
        level: StockBookLevel,
        prevClose: Double,
        maxVol: Long,
        barColor: Int,
        palette: StockColorPalette,
        isRightHalf: Boolean,
    ): View {
        val container = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(28), 1f).apply {
                if (isRightHalf) marginStart = dp(8)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(6).toFloat()
                setColor(ColorUtils.setAlphaComponent(palette.tertiaryText, 18))
            }
        }

        val ratio = (level.volumeHands.toFloat() / maxVol.toFloat()).coerceIn(0f, 1f)
        if (ratio > 0f) {
            val depthView = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(6).toFloat()
                    setColor(ColorUtils.setAlphaComponent(barColor, 34))
                }
            }
            container.post {
                val targetW = (container.width * ratio).roundToInt().coerceAtLeast(dp(4))
                depthView.layoutParams = FrameLayout.LayoutParams(
                    targetW,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    if (isRightHalf) Gravity.START else Gravity.END,
                )
            }
            container.addView(
                depthView,
                FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT),
            )
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), 0)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        content.addView(
            TextView(this).apply {
                text = title
                textSize = 11.5f
                setTextColor(palette.secondaryText)
            },
        )
        content.addView(
            TextView(this).apply {
                text = if (level.price > 0.0) fmtNum(level.price) else "--"
                textSize = 12f
                gravity = Gravity.CENTER
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                setTextColor(
                    if (level.price > 0.0) palette.colorForDelta(level.price - prevClose) else palette.tertiaryText,
                )
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        content.addView(
            TextView(this).apply {
                text = if (level.volumeHands > 0L) fmtCompactHands(level.volumeHands) else "--"
                textSize = 11.5f
                typeface = Typeface.MONOSPACE
                setTextColor(palette.primaryText)
            },
        )
        container.addView(content)
        return container
    }

    private fun fmtNum(v: Double): String = String.format(Locale.US, "%.2f", v)

    private fun fmtHands(hands: Long): String = when {
        hands >= 100_000_000L -> String.format(Locale.US, "%.2f亿手", hands / 100_000_000.0)
        hands >= 10_000L -> String.format(Locale.US, "%.2f万手", hands / 10_000.0)
        else -> "${hands}手"
    }

    private fun fmtCompactHands(hands: Long): String = when {
        hands >= 10_000L -> String.format(Locale.US, "%.1f万", hands / 10_000.0)
        else -> hands.toString()
    }

    private fun fmtYuan(yuan: Double): String = when {
        yuan >= 100_000_000.0 -> String.format(Locale.US, "%.2f亿", yuan / 100_000_000.0)
        yuan >= 10_000.0 -> String.format(Locale.US, "%.1f万", yuan / 10_000.0)
        yuan > 0.0 -> String.format(Locale.US, "%.0f", yuan)
        else -> "--"
    }

    private fun fmtYi(yi: Double): String = when {
        yi >= 10_000.0 -> String.format(Locale.US, "%.2f万亿", yi / 10_000.0)
        yi > 0.0 -> String.format(Locale.US, "%.1f亿", yi)
        else -> "--"
    }

    companion object {
        const val EXTRA_SYMBOL = "extra_stock_symbol"
        const val EXTRA_NAME = "extra_stock_name"
        private val CHINESE_NUM = listOf("一", "二", "三", "四", "五")

        fun createIntent(
            context: Context,
            symbol: String,
            initialName: String = "",
        ): Intent = Intent(context, StockDetailActivity::class.java).apply {
            putExtra(EXTRA_SYMBOL, symbol)
            putExtra(EXTRA_NAME, initialName)
        }
    }
}

// =============================================================================
// Shared A-Share Color Semantics & Watchlist Button Styling
// =============================================================================

internal fun styleWatchlistCapsuleButton(
    button: TextView,
    isWatched: Boolean,
    palette: StockColorPalette,
) {
    val ctx = button.context
    if (isWatched) {
        button.text = "✓ ${ctx.getString(DesignR.string.stock_watchlist_added)}"
        button.setTextColor(palette.secondaryText)
        button.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = ctx.dp(999).toFloat()
            setColor(PlayHmThemeManager.resolveAttrColor(ctx, DesignR.attr.palPill))
            setStroke(ctx.dp(1), PlayHmThemeManager.resolveAttrColor(ctx, DesignR.attr.palCardBorder))
        }
    } else {
        button.text = ctx.getString(DesignR.string.stock_watchlist_add)
        button.setTextColor(palette.accent)
        button.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = ctx.dp(999).toFloat()
            setColor(ColorUtils.setAlphaComponent(palette.accent, 24))
            setStroke(ctx.dp(1), palette.accent)
        }
    }
}

internal class StockColorPalette private constructor(
    val isDark: Boolean,
    val accent: Int,
    val primaryText: Int,
    val secondaryText: Int,
    val tertiaryText: Int,
) {
    val upRed: Int = if (isDark) Color.parseColor("#FF5252") else Color.parseColor("#E53935")
    val downGreen: Int = if (isDark) Color.parseColor("#26C281") else Color.parseColor("#00A86B")
    val neutralText: Int = secondaryText
    val flatBadgeBg: Int = Color.parseColor("#78909C")

    fun colorForDelta(delta: Double): Int = when {
        delta > 0.0001 -> upRed
        delta < -0.0001 -> downGreen
        else -> neutralText
    }

    fun pillColorForDelta(delta: Double): Int = when {
        delta > 0.0001 -> upRed
        delta < -0.0001 -> downGreen
        else -> flatBadgeBg
    }

    companion object {
        fun from(context: Context): StockColorPalette {
            fun attr(id: Int, def: Int): Int {
                val tv = TypedValue()
                return if (context.theme.resolveAttribute(id, tv, true)) tv.data else def
            }
            val bg = attr(DesignR.attr.palBgMid, Color.WHITE)
            val isDark = ColorUtils.calculateLuminance(bg) < 0.42
            return StockColorPalette(
                isDark = isDark,
                accent = attr(DesignR.attr.palAccent, Color.parseColor("#D32F2F")),
                primaryText = attr(DesignR.attr.palTextPrimary, Color.BLACK),
                secondaryText = attr(DesignR.attr.palTextSecondary, Color.DKGRAY),
                tertiaryText = attr(DesignR.attr.palTextTertiary, Color.GRAY),
            )
        }
    }
}
