package com.playhm.android.feature.market.board

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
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
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.playhm.android.core.designsystem.R as DesignR
import com.playhm.android.core.designsystem.theme.PlayHmThemeManager
import com.playhm.android.core.domain.repository.SettingsRepository
import com.playhm.android.core.model.QuoteColorScheme
import com.playhm.android.core.model.market.BoardSegment
import com.playhm.android.core.model.market.IndexQuote
import com.playhm.android.core.model.market.MarketFormat
import com.playhm.android.core.model.market.MarketModule
import com.playhm.android.core.model.market.MarketSort
import com.playhm.android.core.model.market.QuoteRow
import com.playhm.android.core.model.market.SectorKind
import com.playhm.android.core.model.market.SectorRow
import com.playhm.android.core.ui.ext.attachInfiniteScrollListener
import com.playhm.android.core.ui.ext.dp
import com.playhm.android.core.ui.view.PageStateController
import com.playhm.android.core.ui.view.SegmentedTabsView
import com.playhm.android.core.ui.view.market.QuoteColors
import com.playhm.android.core.ui.view.market.QuotePalette
import com.playhm.android.feature.market.MarketExtras
import com.playhm.android.feature.market.MarketStrings
import com.playhm.android.feature.market.databinding.ActivityMarketBoardBinding
import com.playhm.android.feature.market.databinding.ItemMarketQuoteRowBinding
import com.playhm.android.feature.market.detail.StockDetailActivity
import com.playhm.android.feature.market.detail.StockQuoteDetailActivity
import com.playhm.android.feature.market.search.SymbolBridge
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * 榜单页。
 *
 * - 「沪深京」模块：顶部 [SegmentedTabsView] 是 **沪市 / 深市 / 京市** 三个独立页签（评审决策 ②），
 *   每个页签自己维护页游标、排序、已加载行。切换页签**不重置**别的页签。
 * - 「板块」模块：页签是 行业 / 概念 / 地域，上方是热力图，下方是板块列表。
 * - 其余模块：单一市场列表。
 */
@AndroidEntryPoint
class MarketBoardActivity : AppCompatActivity() {

    @Inject
    lateinit var settingsRepository: SettingsRepository

    private lateinit var binding: ActivityMarketBoardBinding
    private val viewModel: MarketBoardViewModel by viewModels()

    private lateinit var stateController: PageStateController
    private lateinit var adapter: QuoteRowAdapter
    private lateinit var sectorAdapter: SectorRowAdapter

    private var segmentJob: kotlinx.coroutines.Job? = null
    private var palette: QuotePalette = QuotePalette.default()
    private var colorScheme: QuoteColorScheme = QuoteColorScheme.RED_UP

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val settings = runBlocking { settingsRepository.userSettings.first() }
        theme.applyStyle(PlayHmThemeManager.skinOverlayResId(settings.skin), true)
        colorScheme = settings.quoteColorScheme
        palette = QuoteColors.from(this, colorScheme)

        binding = ActivityMarketBoardBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.skinDecorMarketBoard.skin = settings.skin

        ViewCompat.setOnApplyWindowInsetsListener(binding.layoutMarketBoardRoot) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(top = bars.top, bottom = bars.bottom)
            insets
        }

        binding.btnMarketBoardBack.setOnClickListener { finish() }
        binding.btnMarketBoardColorScheme.setOnClickListener { toggleColorScheme() }
        binding.swipeMarketBoard.setColorSchemeColors(
            PlayHmThemeManager.resolveAttrColor(this, DesignR.attr.palAccent),
        )
        binding.swipeMarketBoard.isEnabled = true

        binding.tvMarketBoardTitle.text =
            viewModel.sectorPageTitle ?: MarketStrings.label(this, viewModel.module)
        stateController = PageStateController(binding.stateMarketBoard)
        stateController.hide()

        adapter = QuoteRowAdapter(palette) { row ->
            // 个股走原有的详情页（盘口/分时/K 线交互更完整）；
            // 板块与指数没有「个股详情」，仍用模块内的 StockQuoteDetailActivity。
            startActivity(
                StockDetailActivity.createIntent(this, SymbolBridge.secIdToSymbol(row.secId), row.name),
            )
        }
        sectorAdapter = SectorRowAdapter(palette) { bar ->
            openSector(bar)
        }
        binding.rvMarketBoard.apply {
            layoutManager = LinearLayoutManager(this@MarketBoardActivity)
            adapter = this@MarketBoardActivity.adapter
        }

        binding.swipeMarketBoard.setOnRefreshListener { onRefresh() }
        binding.rvMarketBoard.attachInfiniteScrollListener(prefetchThreshold = 6) { onLoadMore() }

        setupSegmentTabs()
        setupSectorTabs()
        buildSortChips()

        observeState()
    }

    // ── 页签 ─────────────────────────────────────────────────────────────────

    private fun setupSegmentTabs() {
        if (!viewModel.hasSegments) {
            binding.tabsMarketBoardSegments.isVisible = false
            return
        }
        binding.tabsMarketBoardSegments.isVisible = true
        binding.tabsMarketBoardSegments.setSegments(
            segments = viewModel.segments.map { SegmentedTabsView.Segment(it, MarketStrings.label(this, it)) },
            selectedKey = viewModel.selectedSegment.value,
        ) { segment -> viewModel.selectSegment(segment) }
    }

    private fun setupSectorTabs() {
        if (viewModel.module != MarketModule.BOARD || viewModel.isSectorDetail) {
            binding.tabsMarketBoardSectors.isVisible = false
            return
        }
        binding.tabsMarketBoardSegments.isVisible = false
        binding.tabsMarketBoardSectors.isVisible = true
        binding.tabsMarketBoardSectors.setSegments(
            segments = SectorKind.entries.map { SegmentedTabsView.Segment(it, MarketStrings.label(this, it)) },
            selectedKey = SectorKind.INDUSTRY,
        ) { kind ->
            viewModel.selectSectorKind(kind)
            buildSortChips()
        }
    }

    private fun buildSortChips() {
        val row = binding.rowMarketBoardSorts
        row.removeAllViews()
        if (viewModel.module == MarketModule.BOARD && !viewModel.isSectorDetail) {
            binding.scrollMarketBoardSorts.isVisible = false
            return
        }
        binding.scrollMarketBoardSorts.isVisible = true
        val currentState = if (viewModel.hasSegments) {
            viewModel.currentSegmentState().value
        } else {
            viewModel.singleState.value
        }
        val descending = currentState.desc
        MarketSort.entries.forEach { sort ->
            val selected = sort == currentState.sort
            row.addView(
                TextView(this).apply {
                    val label = MarketStrings.label(this@MarketBoardActivity, sort)
                    text = if (selected) label + " " + (if (descending) "↓" else "↑") else label
                    textSize = 12f
                    gravity = Gravity.CENTER
                    setPadding(dp(12), dp(6), dp(12), dp(6))
                    setTextColor(
                        if (selected) {
                            0xFFFFFFFF.toInt()
                        } else {
                            PlayHmThemeManager.resolveAttrColor(this@MarketBoardActivity, DesignR.attr.palTextSecondary)
                        },
                    )
                    setBackgroundResource(DesignR.drawable.bg_quote_chip)
                    isSelected = selected
                    isClickable = true
                    isFocusable = true
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { marginEnd = dp(8) }
                    setOnClickListener {
                        when {
                            viewModel.hasSegments -> viewModel.setSegmentSort(viewModel.selectedSegment.value, sort)
                            viewModel.isSectorDetail -> viewModel.setConstituentSort(sort)
                            else -> viewModel.setSingleSort(sort)
                        }
                        buildSortChips()
                    }
                },
            )
        }
    }

    // ── 状态观察 ──────────────────────────────────────────────────────────────

    private fun observeState() {
        when {
            viewModel.isSectorDetail -> observeSingle()
            viewModel.module == MarketModule.BOARD -> observeSectors()
            viewModel.hasSegments -> observeSegments()
            else -> observeSingle()
        }
    }

    private fun observeSegments() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.selectedSegment.collect { segment ->
                        binding.tabsMarketBoardSegments.selectKey(segment)
                        bindSegment(segment)
                    }
                }
                launch {
                    viewModel.indexSnapshot.collect { renderIndex(it) }
                }
            }
        }
    }

    /**
     * 订阅某个页签的状态。切换页签时取消上一次订阅（[segmentJob]），避免多个页签同时更新同一个列表。
     */
    private fun bindSegment(segment: BoardSegment) {
        segmentJob?.cancel()
        segmentJob = lifecycleScope.launch {
            viewModel.segmentState(segment).collect { state ->
                renderListState(state)
                buildSortChips()
            }
        }
    }

    private fun observeSingle() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.singleState.collect { state ->
                        renderListState(state)
                        buildSortChips()
                    }
                }
                launch { viewModel.indexSnapshot.collect { renderIndex(it) } }
            }
        }
    }

    private fun observeSectors() {
        binding.rvMarketBoard.adapter = sectorAdapter
        binding.tvMarketBoardPriceHeader.text = getString(DesignR.string.market_col_change)
        binding.tvMarketBoardChangeHeader.text = getString(DesignR.string.market_col_updown)
        binding.tvMarketBoardExtraHeader.text = getString(DesignR.string.market_col_amount)
        binding.treemapMarketSectors.isVisible = true
        binding.treemapMarketSectors.onSectorClick = { sector -> openSector(sector) }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.sectorState.collect { state ->
                        binding.swipeMarketBoard.isRefreshing = false
                        sectorAdapter.palette = palette
                        sectorAdapter.submitList(state.rows)
                        binding.treemapMarketSectors.setData(state.rows, palette)
                        when {
                            state.isLoading && state.rows.isEmpty() -> {
                                binding.swipeMarketBoard.isVisible = false
                                stateController.showLoading()
                            }
                            state.error != null && state.rows.isEmpty() -> {
                                binding.swipeMarketBoard.isVisible = false
                                stateController.showError(state.error) { viewModel.refreshSectors() }
                            }
                            else -> {
                                binding.swipeMarketBoard.isVisible = true
                                stateController.hide()
                            }
                        }
                    }
                }
                launch { viewModel.indexSnapshot.collect { renderIndex(it) } }
            }
        }
    }

    private fun renderListState(state: BoardListState) {
        adapter.palette = palette
        adapter.submitList(state.rows)
        binding.swipeMarketBoard.isRefreshing = state.isRefreshing
        binding.tvMarketBoardExtraHeader.text = getString(DesignR.string.market_col_amount)

        when {
            state.isLoading && state.rows.isEmpty() -> {
                binding.swipeMarketBoard.isVisible = false
                stateController.showLoading()
            }
            state.error != null && state.rows.isEmpty() -> {
                binding.swipeMarketBoard.isVisible = false
                stateController.showError(state.error) { viewModel.retryModule() }
            }
            state.rows.isEmpty() && !state.isLoading -> {
                binding.swipeMarketBoard.isVisible = false
                stateController.showEmpty(getString(DesignR.string.market_empty_list))
            }
            else -> {
                binding.swipeMarketBoard.isVisible = true
                stateController.hide()
            }
        }
    }

    private fun renderIndex(quote: IndexQuote?) {
        binding.cardMarketBoardIndex.isVisible = quote != null && !viewModel.isSectorDetail
        if (quote == null) return
        binding.tvMarketBoardIndexName.text = quote.name
        binding.tvMarketBoardIndexPrice.text = MarketFormat.index(quote.price)
        binding.tvMarketBoardIndexPrice.setTextColor(palette.forChange(quote.changePct))
        binding.tvMarketBoardIndexChange.text =
            "${MarketFormat.delta(quote.changeAmount)}   ${MarketFormat.pct(quote.changePct)}"
        binding.tvMarketBoardIndexChange.setTextColor(palette.forChange(quote.changePct))
    }

    // ── 交互 ─────────────────────────────────────────────────────────────────

    private fun onRefresh() {
        if (viewModel.isSectorDetail) {
            viewModel.refreshConstituents()
        } else if (viewModel.module == MarketModule.BOARD) {
            viewModel.refreshSectors()
        } else if (viewModel.hasSegments) {
            viewModel.refreshSegment(viewModel.selectedSegment.value)
        } else {
            viewModel.refreshSingle()
        }
    }

    private fun onLoadMore() {
        if (!viewModel.isSectorDetail && viewModel.module == MarketModule.BOARD) return
        if (viewModel.isSectorDetail) {
            viewModel.loadMoreConstituents()
        } else if (viewModel.hasSegments) {
            viewModel.loadMoreSegment(viewModel.selectedSegment.value)
        } else {
            viewModel.loadMoreSingle()
        }
    }

    private fun openSector(sector: SectorRow) {
        // 板块详情 = 详情页的「图表部分」（快照 + 分时 + K线） + 成分股榜单。
        // 板块的 secId 是 `90.BKxxxx`，快照/分时/K线接口都认，五档/逐笔/所属板块不认
        // → 详情页用 isBoard 把那些卡片整块隐藏（不做假卡片）。
        startActivity(
            StockQuoteDetailActivity.createIntent(this, sector.secId, sector.name).apply {
                putExtra(MarketExtras.EXTRA_SECTOR_CODE, sector.code)
                putExtra(MarketExtras.EXTRA_SECTOR_NAME, sector.name)
            },
        )
    }

    private fun toggleColorScheme() {
        colorScheme = if (colorScheme == QuoteColorScheme.RED_UP) {
            QuoteColorScheme.GREEN_UP
        } else {
            QuoteColorScheme.RED_UP
        }
        palette = QuoteColors.from(this, colorScheme)
        lifecycleScope.launch { settingsRepository.setQuoteColorScheme(colorScheme) }
        adapter.palette = palette
        sectorAdapter.palette = palette
        adapter.notifyDataSetChanged()
        sectorAdapter.notifyDataSetChanged()
        renderIndex(viewModel.indexSnapshot.value)
    }

    override fun onResume() {
        super.onResume()
        if (!::binding.isInitialized) return
        lifecycleScope.launch {
            val settings = settingsRepository.userSettings.first()
            if (settings.quoteColorScheme != colorScheme) {
                colorScheme = settings.quoteColorScheme
                palette = QuoteColors.from(this@MarketBoardActivity, colorScheme)
                adapter.palette = palette
                sectorAdapter.palette = palette
                adapter.notifyDataSetChanged()
                sectorAdapter.notifyDataSetChanged()
                renderIndex(viewModel.indexSnapshot.value)
            }
        }
    }

    companion object {
        fun createIntent(context: Context, moduleKey: String): Intent =
            Intent(context, MarketBoardActivity::class.java).apply {
                putExtra(MarketExtras.EXTRA_MODULE_KEY, moduleKey)
            }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Adapters
// ─────────────────────────────────────────────────────────────────────────────

/** 个股行 Adapter（列表页与板块成分共用）。 */
class QuoteRowAdapter(
    var palette: QuotePalette,
    private val onClick: (QuoteRow) -> Unit,
) : ListAdapter<QuoteRow, QuoteRowAdapter.Holder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(ItemMarketQuoteRowBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(getItem(position), palette, onClick)
    }

    class Holder(private val binding: ItemMarketQuoteRowBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(row: QuoteRow, palette: QuotePalette, onClick: (QuoteRow) -> Unit) {
            binding.tvQuoteName.text = row.name
            binding.tvQuoteCode.text = row.code
            binding.tvQuotePrice.text = MarketFormat.price(row.price)
            binding.tvQuotePrice.setTextColor(palette.forChange(row.changePct))
            binding.tvQuoteChange.text = MarketFormat.pctWithArrow(row.changePct)
            binding.tvQuoteChange.setTextColor(palette.forChange(row.changePct))
            binding.tvQuoteExtra.text = buildString {
                append(MarketFormat.amount(row.amountYuan))
                row.turnoverPct?.let { append("  ").append(MarketFormat.plainPct(it)) }
            }
            // 副行：量比 / 振幅（上游 f10 / f7，已解析进 QuoteRow，之前没展示）
            val context = binding.root.context
            val sub = buildList {
                row.volumeRatio?.let {
                    add(context.getString(DesignR.string.market_row_volume_ratio, formatRatio(it)))
                }
                row.amplitudePct?.let {
                    add(context.getString(DesignR.string.market_row_amplitude, MarketFormat.plainPct(it)))
                }
            }
            binding.tvQuoteExtraSub.isVisible = sub.isNotEmpty()
            binding.tvQuoteExtraSub.text = sub.joinToString("  ")
            val tag = row.tags.firstOrNull()
            binding.tvQuoteTag.isVisible = tag != null
            binding.tvQuoteTag.text = tag.orEmpty()
            binding.root.setOnClickListener { onClick(row) }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<QuoteRow>() {
            override fun areItemsTheSame(oldItem: QuoteRow, newItem: QuoteRow): Boolean =
                oldItem.secId == newItem.secId

            override fun areContentsTheSame(oldItem: QuoteRow, newItem: QuoteRow): Boolean = oldItem == newItem
        }
    }
}

/** 板块行 Adapter（行业/概念/地域）。 */
class SectorRowAdapter(
    var palette: QuotePalette,
    private val onClick: (SectorRow) -> Unit,
) : ListAdapter<SectorRow, SectorRowAdapter.Holder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(ItemMarketQuoteRowBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(getItem(position), palette, onClick)
    }

    class Holder(private val binding: ItemMarketQuoteRowBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(row: SectorRow, palette: QuotePalette, onClick: (SectorRow) -> Unit) {
            val context = binding.root.context
            binding.tvQuoteName.text = row.name
            binding.tvQuoteCode.text = buildString {
                append(row.code)
                row.leaderName?.let {
                    append("  ")
                    append(context.getString(DesignR.string.market_sector_leader))
                    append(" ")
                    append(it)
                }
            }
            binding.tvQuotePrice.text = MarketFormat.pct(row.changePct)
            binding.tvQuotePrice.setTextColor(palette.forChange(row.changePct))
            binding.tvQuoteChange.text = buildString {
                if (row.upCount != null && row.downCount != null) {
                    append("↑").append(row.upCount).append(" ↓").append(row.downCount)
                }
            }
            binding.tvQuoteChange.setTextColor(
                PlayHmThemeManager.resolveAttrColor(context, DesignR.attr.palTextSecondary),
            )
            binding.tvQuoteExtra.text = buildString {
                append(MarketFormat.amount(row.amountYuan))
                row.fundFlowYuan?.let {
                    append("  ")
                    append(context.getString(DesignR.string.market_sector_fund_flow))
                    append(" ")
                    append(MarketFormat.signedAmount(it))
                }
            }
            // 副行：换手率 + 涨跌家数（板块行有 f104/f105）
            val sectorSub = buildString {
                row.turnoverPct?.let { append(MarketFormat.plainPct(it)) }
                if (row.upCount != null && row.downCount != null) {
                    if (isNotEmpty()) append("  ")
                    append("↑").append(row.upCount).append(" ↓").append(row.downCount)
                }
            }
            binding.tvQuoteExtraSub.isVisible = sectorSub.isNotEmpty()
            binding.tvQuoteExtraSub.text = sectorSub
            binding.tvQuoteExtra.setTextColor(
                if ((row.fundFlowYuan ?: 0.0) >= 0) palette.up else palette.down,
            )
            binding.tvQuoteTag.isVisible = false
            binding.root.setOnClickListener { onClick(row) }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<SectorRow>() {
            override fun areItemsTheSame(oldItem: SectorRow, newItem: SectorRow): Boolean =
                oldItem.secId == newItem.secId

            override fun areContentsTheSame(oldItem: SectorRow, newItem: SectorRow): Boolean = oldItem == newItem
        }
    }
}

/** 量比保留 2 位小数（null 由调用方先行过滤）。 */
private fun formatRatio(value: Double): String =
    String.format(java.util.Locale.CHINA, "%.2f", value)
