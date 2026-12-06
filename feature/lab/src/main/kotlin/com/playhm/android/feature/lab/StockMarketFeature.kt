package com.playhm.android.feature.lab

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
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
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.designsystem.R as DesignR
import com.playhm.android.core.designsystem.theme.PlayHmThemeManager
import com.playhm.android.core.domain.repository.SettingsRepository
import com.playhm.android.core.domain.repository.StockMarketRepository
import com.playhm.android.core.model.StockBookLevel
import com.playhm.android.core.model.StockCandleBar
import com.playhm.android.core.model.StockChartPeriod
import com.playhm.android.core.model.StockIntradaySeries
import com.playhm.android.core.model.StockMarketBoard
import com.playhm.android.core.model.StockQuoteDetail
import com.playhm.android.core.model.StockSearchCandidate
import com.playhm.android.core.ui.ext.dp
import com.playhm.android.core.ui.ext.launchOnStarted
import com.playhm.android.core.ui.ext.toFriendlyMessage
import com.playhm.android.feature.lab.databinding.ActivityStockDetailBinding
import com.playhm.android.feature.lab.databinding.ActivityStockSearchBinding
import com.playhm.android.feature.lab.databinding.ItemStockSearchResultBinding
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Locale
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

// =============================================================================
// 1. A-Share Stock Search ViewModel, Adapter & Activity (+ Right-Side Watchlist Button)
// =============================================================================

data class WatchlistToggleEvent(
    val symbol: String,
    val displayName: String,
    val added: Boolean,
)

data class StockSearchUiState(
    val query: String = "",
    val isSearching: Boolean = false,
    val results: List<StockSearchCandidate> = emptyList(),
    val coreIndices: List<StockQuoteDetail> = emptyList(),
    val hotStocks: List<StockSearchCandidate> = emptyList(),
    val watchlistSymbols: Set<String> = emptySet(),
    val error: Throwable? = null,
)

@OptIn(FlowPreview::class)
@HiltViewModel
class StockSearchViewModel @Inject constructor(
    private val stockMarketRepository: StockMarketRepository,
) : ViewModel() {

    private val queryFlow = MutableStateFlow("")
    private val _uiState = MutableStateFlow(StockSearchUiState())
    val uiState: StateFlow<StockSearchUiState> = _uiState.asStateFlow()

    private val _watchlistEvents = Channel<WatchlistToggleEvent>(Channel.BUFFERED)
    val watchlistEvents = _watchlistEvents.receiveAsFlow()

    private var activeSearchJob: Job? = null

    init {
        loadDiscoveryQuotes()
        viewModelScope.launch {
            stockMarketRepository.watchlistSymbols.collect { symbols ->
                _uiState.update { it.copy(watchlistSymbols = symbols) }
            }
        }
        viewModelScope.launch {
            queryFlow
                .debounce(260L)
                .distinctUntilChanged()
                .collectLatest { q ->
                    executeSearch(q)
                }
        }
    }

    fun updateQuery(raw: String) {
        val trimmed = raw.trim()
        _uiState.update {
            it.copy(
                query = trimmed,
                isSearching = trimmed.isNotEmpty(),
                error = null,
            )
        }
        queryFlow.value = trimmed
        if (trimmed.isEmpty()) {
            activeSearchJob?.cancel()
            _uiState.update { it.copy(isSearching = false, results = emptyList()) }
        }
    }

    fun submitImmediateSearch(raw: String) {
        val trimmed = raw.trim()
        queryFlow.value = trimmed
        executeSearch(trimmed)
    }

    fun refreshDiscovery() {
        loadDiscoveryQuotes()
    }

    fun toggleWatchlist(candidate: StockSearchCandidate) {
        viewModelScope.launch {
            val added = stockMarketRepository.toggleWatchlist(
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
            val allSymbols = CORE_INDICES_SYMBOLS + HOT_STOCK_DEFAULTS.map { it.symbol }
            when (val res = stockMarketRepository.getBatchQuotes(allSymbols)) {
                is AppResult.Success -> {
                    val map = res.data.associateBy { it.symbol }
                    val indices = CORE_INDICES_SYMBOLS.mapNotNull { map[it] }
                    val hot = HOT_STOCK_DEFAULTS.map { seed ->
                        val live = map[seed.symbol]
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
                    if (_uiState.value.hotStocks.isEmpty()) {
                        _uiState.update { it.copy(hotStocks = HOT_STOCK_DEFAULTS) }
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
            when (val res = stockMarketRepository.searchStocks(keyword)) {
                is AppResult.Success -> {
                    _uiState.update {
                        it.copy(
                            isSearching = false,
                            results = res.data,
                            error = null,
                        )
                    }
                }
                is AppResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isSearching = false,
                            results = emptyList(),
                            error = res.error,
                        )
                    }
                }
            }
        }
    }

    companion object {
        private val CORE_INDICES_SYMBOLS = listOf("sh000001", "sz399001", "sz399006")
        private val HOT_STOCK_DEFAULTS = listOf(
            StockSearchCandidate("sh600519", "600519", "贵州茅台", "GZMT", StockMarketBoard.SH_MAIN),
            StockSearchCandidate("sz300750", "300750", "宁德时代", "NDSD", StockMarketBoard.SZ_CHINEXT),
            StockSearchCandidate("sz002594", "002594", "比亚迪", "BYD", StockMarketBoard.SZ_MAIN),
            StockSearchCandidate("sh688981", "688981", "中芯国际", "ZXGJ", StockMarketBoard.SH_STAR),
            StockSearchCandidate("sz000001", "000001", "平安银行", "PAYH", StockMarketBoard.SZ_MAIN),
        )
    }
}

class StockSearchResultAdapter(
    private val onClick: (StockSearchCandidate) -> Unit,
    private val onToggleWatchlist: (StockSearchCandidate) -> Unit,
) : ListAdapter<StockSearchCandidate, StockSearchResultAdapter.ViewHolder>(DiffCallback) {

    private var watchedSymbols: Set<String> = emptySet()

    fun updateWatchedSymbols(symbols: Set<String>) {
        if (watchedSymbols == symbols) return
        watchedSymbols = symbols
        if (itemCount > 0) {
            notifyItemRangeChanged(0, itemCount)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemStockSearchResultBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false,
        )
        return ViewHolder(binding, onClick, onToggleWatchlist)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = getItem(position)
        val norm = item.symbol.lowercase(Locale.ROOT)
        holder.bind(item, isWatched = norm in watchedSymbols)
    }

    class ViewHolder(
        private val binding: ItemStockSearchResultBinding,
        private val onClick: (StockSearchCandidate) -> Unit,
        private val onToggleWatchlist: (StockSearchCandidate) -> Unit,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: StockSearchCandidate, isWatched: Boolean) {
            val ctx = binding.root.context
            binding.tvItemStockName.text = item.name.ifBlank { item.displayCode }
            val isEn = ctx.resources.configuration.locales.get(0)?.language == "en"
            binding.tvItemStockBoard.text = if (isEn) item.board.labelEn else item.board.labelZh
            binding.tvItemStockCode.text = if (item.pinyin.isNotBlank()) {
                "${item.displayCode} · ${item.pinyin}"
            } else {
                item.displayCode
            }

            val price = item.price
            val pct = item.changePercent
            val palette = StockColorPalette.from(ctx)
            val signColor = palette.colorForDelta(pct ?: 0.0)

            binding.tvItemStockPrice.text = price?.let { String.format(Locale.US, "%.2f", it) } ?: "--"
            binding.tvItemStockPrice.setTextColor(
                if (price != null) signColor else palette.neutralText,
            )

            binding.tvItemStockPct.text = pct?.let {
                val sign = if (it > 0.0) "+" else ""
                "$sign${String.format(Locale.US, "%.2f%%", it)}"
            } ?: "--"
            binding.tvItemStockPct.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = ctx.dp(8).toFloat()
                setColor(if (pct != null) palette.pillColorForDelta(pct) else palette.flatBadgeBg)
            }

            styleWatchlistCapsuleButton(
                button = binding.btnItemToggleWatchlist,
                isWatched = isWatched,
                palette = palette,
            )

            binding.cardStockSearchItem.setOnClickListener { onClick(item) }
            binding.btnItemToggleWatchlist.setOnClickListener { onToggleWatchlist(item) }
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<StockSearchCandidate>() {
        override fun areItemsTheSame(oldItem: StockSearchCandidate, newItem: StockSearchCandidate): Boolean =
            oldItem.symbol == newItem.symbol

        override fun areContentsTheSame(oldItem: StockSearchCandidate, newItem: StockSearchCandidate): Boolean =
            oldItem == newItem
    }
}

@AndroidEntryPoint
class StockSearchActivity : AppCompatActivity() {

    @Inject
    lateinit var settingsRepository: SettingsRepository

    private val viewModel: StockSearchViewModel by viewModels()
    private lateinit var binding: ActivityStockSearchBinding
    private lateinit var resultAdapter: StockSearchResultAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val settings = runBlocking { settingsRepository.userSettings.first() }
        theme.applyStyle(PlayHmThemeManager.skinOverlayResId(settings.skin), true)

        binding = ActivityStockSearchBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.skinDecorStockSearch.skin = settings.skin

        ViewCompat.setOnApplyWindowInsetsListener(binding.layoutStockSearchRoot) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.updatePadding(top = bars.top, bottom = bars.bottom)
            insets
        }

        binding.btnSearchBack.setOnClickListener { finish() }
        binding.btnRefreshIndices.setOnClickListener { viewModel.refreshDiscovery() }

        resultAdapter = StockSearchResultAdapter(
            onClick = { candidate ->
                saveRecentStock(candidate)
                openStockDetail(candidate.symbol, candidate.name)
            },
            onToggleWatchlist = { candidate ->
                viewModel.toggleWatchlist(candidate)
            },
        )
        binding.rvStockSearchResults.layoutManager = LinearLayoutManager(this)
        binding.rvStockSearchResults.adapter = resultAdapter

        binding.btnClearSearchQuery.setOnClickListener {
            binding.etStockSearchQuery.setText("")
        }
        binding.btnClearRecentSearches.setOnClickListener {
            clearRecentStocks()
            renderRecentStocks()
        }

        binding.etStockSearchQuery.addTextChangedListener(
            object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    val q = s?.toString().orEmpty()
                    binding.btnClearSearchQuery.isVisible = q.isNotEmpty()
                    viewModel.updateQuery(q)
                }
            },
        )
        binding.etStockSearchQuery.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                hideKeyboard()
                viewModel.submitImmediateSearch(binding.etStockSearchQuery.text?.toString().orEmpty())
                true
            } else {
                false
            }
        }

        renderRecentStocks()

        launchOnStarted {
            viewModel.uiState.collect { state ->
                binding.progressStockSearch.isVisible = state.isSearching
                val hasQuery = state.query.isNotEmpty()
                binding.scrollSearchDiscovery.isVisible = !hasQuery
                binding.layoutSearchResultsPanel.isVisible = hasQuery

                resultAdapter.updateWatchedSymbols(state.watchlistSymbols)

                if (hasQuery) {
                    resultAdapter.submitList(state.results)
                    binding.tvSearchResultsSummary.text =
                        getString(DesignR.string.stock_search_results_count, state.results.size)
                    val showEmpty = !state.isSearching && state.results.isEmpty()
                    binding.tvStockSearchEmpty.isVisible = showEmpty
                    binding.rvStockSearchResults.isVisible = !showEmpty
                    if (showEmpty && state.error != null) {
                        binding.tvStockSearchEmpty.text = state.error.toFriendlyMessage(this@StockSearchActivity)
                    } else if (showEmpty) {
                        binding.tvStockSearchEmpty.setText(DesignR.string.stock_search_empty)
                    }
                } else {
                    renderCoreIndices(state.coreIndices)
                    renderHotStocks(state.hotStocks, state.watchlistSymbols)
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
                    this@StockSearchActivity,
                    getString(msgRes, evt.displayName),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        renderRecentStocks()
    }

    private fun renderCoreIndices(indices: List<StockQuoteDetail>) {
        binding.containerCoreIndices.removeAllViews()
        val palette = StockColorPalette.from(this)
        val displayList = indices.ifEmpty {
            listOf(
                placeholderIndex("sh000001", "000001", "上证指数"),
                placeholderIndex("sz399001", "399001", "深证成指"),
                placeholderIndex("sz399006", "399006", "创业板指"),
            )
        }
        displayList.forEachIndexed { idx, quote ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(DesignR.drawable.bg_glass_card)
                setPadding(dp(10), dp(11), dp(10), dp(11))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = dp(8)
                }
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    openStockDetail(quote.symbol, quote.name)
                }
            }
            card.addView(
                TextView(this).apply {
                    text = quote.name
                    textSize = 12f
                    paint.isFakeBoldText = true
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(palette.primaryText)
                },
            )
            val hasValidPrice = quote.price > 0.0
            val deltaColor = if (hasValidPrice) palette.colorForDelta(quote.changePercent) else palette.secondaryText
            card.addView(
                TextView(this).apply {
                    text = if (hasValidPrice) String.format(Locale.US, "%.2f", quote.price) else "--"
                    textSize = 15f
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                    setTextColor(deltaColor)
                    setPadding(0, dp(4), 0, dp(2))
                },
            )
            card.addView(
                TextView(this).apply {
                    val sign = if (quote.changePercent > 0.0) "+" else ""
                    text = if (hasValidPrice) {
                        "$sign${String.format(Locale.US, "%.2f%%", quote.changePercent)}"
                    } else {
                        "--"
                    }
                    textSize = 11f
                    typeface = Typeface.MONOSPACE
                    setTextColor(deltaColor)
                },
            )
            binding.containerCoreIndices.addView(card)
        }
    }

    private fun renderHotStocks(
        stocks: List<StockSearchCandidate>,
        watchedSymbols: Set<String>,
    ) {
        binding.containerHotStocks.removeAllViews()
        stocks.forEach { item ->
            val rowBinding = ItemStockSearchResultBinding.inflate(
                layoutInflater,
                binding.containerHotStocks,
                false,
            )
            val isWatched = item.symbol.lowercase(Locale.ROOT) in watchedSymbols
            StockSearchResultAdapter.ViewHolder(
                binding = rowBinding,
                onClick = { picked ->
                    saveRecentStock(picked)
                    openStockDetail(picked.symbol, picked.name)
                },
                onToggleWatchlist = { picked ->
                    viewModel.toggleWatchlist(picked)
                },
            ).bind(item, isWatched = isWatched)
            binding.containerHotStocks.addView(rowBinding.root)
        }
    }

    private fun renderRecentStocks() {
        val recents = loadRecentStocks()
        binding.sectionRecentSearches.isVisible = recents.isNotEmpty()
        binding.containerRecentChips.removeAllViews()
        if (recents.isEmpty()) return

        var currentRow: LinearLayout? = null
        recents.forEachIndexed { idx, (symbol, label) ->
            if (idx % 3 == 0) {
                currentRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        if (idx > 0) topMargin = dp(6)
                    }
                }
                binding.containerRecentChips.addView(currentRow)
            }
            val chip = TextView(this).apply {
                text = label
                textSize = 12f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                setBackgroundResource(DesignR.drawable.bg_glass_card)
                setTextColor(StockColorPalette.from(this@StockSearchActivity).primaryText)
                setPadding(dp(10), dp(8), dp(10), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx % 3 != 0) marginStart = dp(8)
                }
                setOnClickListener {
                    val nameOnly = label.substringBefore(" ").trim()
                    openStockDetail(symbol, nameOnly)
                }
            }
            currentRow?.addView(chip)
        }
        val rem = recents.size % 3
        if (rem != 0) {
            repeat(3 - rem) {
                currentRow?.addView(
                    View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(0, 1, 1f).apply {
                            marginStart = dp(8)
                        }
                    },
                )
            }
        }
    }

    private fun openStockDetail(symbol: String, name: String) {
        hideKeyboard()
        startActivity(StockDetailActivity.createIntent(this, symbol = symbol, initialName = name))
    }

    private fun saveRecentStock(item: StockSearchCandidate) {
        val prefs = getSharedPreferences(PREFS_RECENT_STOCKS, Context.MODE_PRIVATE)
        val entry = "${item.symbol}|${item.name.ifBlank { item.code }} ${item.code}"
        val existing = prefs.getString(KEY_RECENT_LIST, "").orEmpty()
            .split(";")
            .filter { it.isNotBlank() && !it.startsWith("${item.symbol}|") }
        val merged = (listOf(entry) + existing).take(6)
        prefs.edit().putString(KEY_RECENT_LIST, merged.joinToString(";")).apply()
    }

    private fun loadRecentStocks(): List<Pair<String, String>> {
        val prefs = getSharedPreferences(PREFS_RECENT_STOCKS, Context.MODE_PRIVATE)
        return prefs.getString(KEY_RECENT_LIST, "").orEmpty()
            .split(";")
            .mapNotNull { token ->
                val parts = token.split("|")
                if (parts.size == 2 && parts[0].isNotBlank()) parts[0] to parts[1] else null
            }
    }

    private fun clearRecentStocks() {
        getSharedPreferences(PREFS_RECENT_STOCKS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_RECENT_LIST)
            .apply()
    }

    private fun placeholderIndex(symbol: String, code: String, name: String) = StockQuoteDetail(
        symbol = symbol,
        code = code,
        name = name,
        board = StockMarketBoard.INDEX,
        price = 0.0,
        prevClose = 0.0,
        open = 0.0,
        high = 0.0,
        low = 0.0,
        change = 0.0,
        changePercent = 0.0,
        volumeHands = 0L,
        amountYuan = 0.0,
        turnoverRate = null,
        amplitude = null,
        volumeRatio = null,
        peTtm = null,
        pb = null,
        totalMarketCapYi = null,
        floatMarketCapYi = null,
        limitUp = null,
        limitDown = null,
        isIndex = true,
    )

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        currentFocus?.let { imm?.hideSoftInputFromWindow(it.windowToken, 0) }
    }

    companion object {
        private const val PREFS_RECENT_STOCKS = "playhm_recent_stocks"
        private const val KEY_RECENT_LIST = "recent_entries"

        fun createIntent(context: Context): Intent =
            Intent(context, StockSearchActivity::class.java)
    }
}

// =============================================================================
// 2. Stock Detail ViewModel & Activity (Quote + Pankou + Intraday/K-Line + Watchlist)
// =============================================================================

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
    private val stockMarketRepository: StockMarketRepository,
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
            stockMarketRepository.observeIsInWatchlist(symbol).collect { watched ->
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
            val added = stockMarketRepository.toggleWatchlist(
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
            when (val res = stockMarketRepository.getStockQuote(symbol)) {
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
                    when (val res = stockMarketRepository.getIntradaySeries(symbol, days)) {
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
                    when (val res = stockMarketRepository.getKlineSeries(symbol, period, count = 120)) {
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
            startActivity(StockSearchActivity.createIntent(this))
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
