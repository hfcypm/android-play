package com.playhm.android.feature.market.detail

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import com.playhm.android.core.designsystem.R as DesignR
import com.playhm.android.core.designsystem.theme.PlayHmThemeManager
import com.playhm.android.core.domain.repository.SettingsRepository
import com.playhm.android.core.model.QuoteColorScheme
import com.playhm.android.core.model.market.Adjust
import com.playhm.android.core.model.market.ChartMode
import com.playhm.android.core.model.market.KPeriod
import com.playhm.android.core.model.market.MarketFormat
import com.playhm.android.core.model.market.MarketModule
import com.playhm.android.core.model.market.OrderBook
import com.playhm.android.core.model.market.OrderBookLevel
import com.playhm.android.core.model.market.QuoteSnapshot
import com.playhm.android.core.model.market.Tick
import com.playhm.android.core.model.market.TickSide
import com.playhm.android.core.ui.ext.toFriendlyMessage
import com.playhm.android.core.ui.ext.dp
import com.playhm.android.core.ui.ext.launchOnStarted
import com.playhm.android.core.ui.view.PageStateController
import com.playhm.android.core.ui.view.SegmentedTabsView
import com.playhm.android.core.ui.view.market.QuoteColors
import com.playhm.android.core.ui.view.market.QuotePalette
import com.playhm.android.feature.market.MarketExtras
import com.playhm.android.feature.market.MarketStrings
import com.playhm.android.feature.market.board.MarketBoardActivity
import com.playhm.android.feature.market.databinding.ActivityQuoteDetailBinding
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * 个股 / 指数 / 板块详情。
 *
 * 布局分区（自上而下）：
 * 1. 报价头（大字价格 + 涨跌 + 12 项指标格）
 * 2. 图表（分时 / K线 切换，K 线再选周期与复权）
 * 3. 深度区（盘口 / 逐笔 / 资金流 / 龙虎榜大宗 / 两融），**懒加载**
 * 4. 所属板块 chips
 *
 * 注意：一期**没有双指缩放**（评审决策 ③）。图表仅在按住时出现十字光标，单指横向拖动移动光标。
 */
@AndroidEntryPoint
class StockQuoteDetailActivity : AppCompatActivity() {

    @Inject
    lateinit var settingsRepository: SettingsRepository

    private lateinit var binding: ActivityQuoteDetailBinding
    private val viewModel: QuoteDetailViewModel by viewModels()

    private lateinit var stateController: PageStateController
    private var palette: QuotePalette = QuotePalette.default()
    private var colorScheme: QuoteColorScheme = QuoteColorScheme.RED_UP

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val settings = runBlocking { settingsRepository.userSettings.first() }
        theme.applyStyle(PlayHmThemeManager.skinOverlayResId(settings.skin), true)
        colorScheme = settings.quoteColorScheme
        palette = QuoteColors.from(this, colorScheme)

        binding = ActivityQuoteDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.skinDecorQuoteDetail.skin = settings.skin

        ViewCompat.setOnApplyWindowInsetsListener(binding.layoutQuoteDetailRoot) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(top = bars.top, bottom = bars.bottom)
            insets
        }

        binding.btnQuoteDetailBack.setOnClickListener { finish() }
        binding.btnQuoteDetailRefresh.setOnClickListener {
            viewModel.loadSnapshot(forceRefresh = true)
            viewModel.loadChart(forceRefresh = true)
        }
        binding.btnQuoteDetailColorScheme.setOnClickListener { toggleColorScheme() }
        // 自选股星标（板块时隐藏，见 render）
        binding.btnQuoteDetailWatchlist.setOnClickListener { viewModel.toggleWatchlist() }
        // 板块专属：从板块详情跳成分股榜单。个股时这个按钮一直是 gone。
        binding.btnQuoteDetailConstituents.setOnClickListener {
            val state = viewModel.uiState.value
            startActivity(
                MarketBoardActivity.createIntent(this, MarketModule.BOARD.key).apply {
                    putExtra(MarketExtras.EXTRA_SECTOR_CODE, state.code)
                    putExtra(MarketExtras.EXTRA_SECTOR_NAME, state.name)
                },
            )
        }

        stateController = PageStateController(binding.stateQuoteDetail)
        stateController.hide()

        setupChartTabs()
        setupDepthTabs()
        setupCursorLabel()

        launchOnStarted {
            viewModel.uiState.collect { state -> render(state) }
        }
        viewModel.loadStockSectors()
    }

    // ── 页签 ─────────────────────────────────────────────────────────────────

    private fun setupChartTabs() {
        binding.tabsQuoteChartMode.setSegments(
            segments = ChartMode.entries.map { SegmentedTabsView.Segment(it, MarketStrings.label(this, it)) },
            selectedKey = ChartMode.MINUTE,
        ) { mode -> viewModel.selectChartMode(mode) }
    }

    private fun setupDepthTabs() {
        // 板块指数没有盘口/逐笔 → 这两个页签直接不出现（不是禁用，是隐藏）
        val tabs = viewModel.availableTabs
        binding.tabsQuoteDetailDepth.isVisible = tabs.size > 1
        binding.tabsQuoteDetailDepth.setSegments(
            segments = tabs.map { SegmentedTabsView.Segment(it, getString(it.titleRes)) },
            selectedKey = DetailTab.CHART,
        ) { tab ->
            viewModel.selectTab(tab)
            binding.scrollQuoteDetail.smoothScrollTo(0, binding.cardQuoteChart.top)
        }
    }

    private fun setupCursorLabel() {
        binding.viewQuoteMinute.onCursorChanged = { point, index ->
            binding.tvQuoteChartCursor.text = if (point == null || index < 0) {
                ""
            } else {
                getString(
                    DesignR.string.market_cursor_minute,
                    point.time,
                    MarketFormat.price(point.price),
                    MarketFormat.price(point.avgPrice),
                    MarketFormat.hands(point.volumeHand),
                )
            }
        }
        binding.viewQuoteKline.onCursorChanged = { candle, index ->
            binding.tvQuoteChartCursor.text = if (candle == null || index < 0) {
                ""
            } else {
                getString(
                    DesignR.string.market_cursor_candle,
                    candle.date,
                    MarketFormat.price(candle.open),
                    MarketFormat.price(candle.high),
                    MarketFormat.price(candle.low),
                    MarketFormat.price(candle.close),
                    MarketFormat.hands(candle.volumeHand),
                )
            }
        }
    }

    // ── 渲染 ─────────────────────────────────────────────────────────────────

    private fun render(state: QuoteDetailUiState) {
        // 标题
        binding.tvQuoteDetailTitle.text = if (state.name.isBlank()) state.code else "${state.name} ${state.code}"
        binding.btnQuoteDetailConstituents.isVisible = state.isBoard

        // 星标：板块没有收藏概念 → 隐藏；个股按收藏状态换图标/描述
        binding.btnQuoteDetailWatchlist.isVisible = !state.isBoard
        if (!state.isBoard) {
            // 同一颗星，靠 tint 区分收藏与否（实心强调色 = 已收藏）
            binding.btnQuoteDetailWatchlist.contentDescription = getString(
                if (state.isInWatchlist) {
                    com.playhm.android.core.designsystem.R.string.stock_watchlist_added
                } else {
                    com.playhm.android.core.designsystem.R.string.stock_watchlist_add
                },
            )
            // 已收藏用强调色实心，未收藏用主题前景色
            val tint = if (state.isInWatchlist) {
                palette.accentLine
            } else {
                palette.textSecondary
            }
            binding.btnQuoteDetailWatchlist.setColorFilter(tint)
        }

        // 报价头
        val snapshot = state.snapshot
        if (state.snapshotError != null && snapshot == null) {
            stateController.showError(state.snapshotError) { viewModel.loadSnapshot(forceRefresh = true) }
            binding.scrollQuoteDetail.isVisible = false
        } else {
            stateController.hide()
            binding.scrollQuoteDetail.isVisible = true
        }
        if (snapshot != null) {
            renderSnapshot(snapshot)
        }

        // 图表
        // 分时 / 五日分时共用 MinuteLineView（同一接口，只是 ndays 不同）
        binding.viewQuoteMinute.isVisible = state.chartMode.isMinuteFamily
        binding.viewQuoteKline.isVisible = state.chartMode == ChartMode.KLINE
        binding.scrollQuotePeriods.isVisible = state.chartMode == ChartMode.KLINE
        binding.tabsQuoteChartMode.selectKey(state.chartMode)
        if (state.chartMode.isMinuteFamily) {
            val series = state.minute
            if (series != null) {
                val rangePct = computeMinuteRangePct(series.prevClose, series.points.mapNotNull { it.price })
                binding.viewQuoteMinute.setData(series, palette, rangePct)
            }
        } else {
            state.candles?.let { binding.viewQuoteKline.setData(it, palette) }
            buildPeriodChips(state.period, state.adjust)
        }
        if (state.chartError != null && (state.minute == null && state.candles == null)) {
            binding.tvQuoteChartCursor.text = state.chartError.toUserMessage()
        } else if (!binding.viewQuoteMinute.isCursorActive() && !binding.viewQuoteKline.isCursorActive()) {
            binding.tvQuoteChartCursor.text = ""
        }

        // 深度区
        val tabs = viewModel.availableTabs
        binding.cardQuoteOrderBook.isVisible = state.selectedTab == DetailTab.ORDER_BOOK && !state.isBoard
        binding.cardQuoteTicks.isVisible = state.selectedTab == DetailTab.TICKS && !state.isBoard
        binding.cardQuoteFundFlow.isVisible = state.selectedTab == DetailTab.FUND_FLOW && DetailTab.FUND_FLOW in tabs
        binding.cardQuoteBillboard.isVisible = state.selectedTab == DetailTab.DEPTH && DetailTab.DEPTH in tabs
        binding.cardQuoteMargin.isVisible = state.selectedTab == DetailTab.MARGIN && DetailTab.MARGIN in tabs
        binding.tabsQuoteDetailDepth.selectKey(state.selectedTab)
        binding.tvQuoteDepthLoading.isVisible = state.depthLoading

        state.orderBook?.let { renderOrderBook(it) }
        renderTicks(state.ticks)
        state.fundFlow?.let { flow ->
            binding.viewQuoteFundFlow.setData(flow, palette)
            binding.tvQuoteFundFlowSummary.text = getString(
                DesignR.string.market_fund_flow_summary,
                MarketFormat.signedAmount(flow.mainYuan),
                MarketFormat.signedAmount(flow.main5dYuan),
                MarketFormat.signedAmount(flow.main10dYuan),
            )
        }
        renderBillboards(state)
        renderMargin(state)

        // 板块 chips
        binding.tvQuoteSectorsTitle.isVisible = state.sectors.isNotEmpty() && !state.isBoard
        renderSectorChips(state)
    }

    private fun renderSnapshot(snapshot: QuoteSnapshot) {
        val color = palette.forChange(snapshot.changePct)
        binding.tvQuoteDetailPrice.text = MarketFormat.price(snapshot.price)
        binding.tvQuoteDetailPrice.setTextColor(color)
        binding.tvQuoteDetailChange.text = buildString {
            append(MarketFormat.delta(snapshot.changeAmount))
            append("   ")
            append(MarketFormat.pctWithArrow(snapshot.changePct))
        }
        binding.tvQuoteDetailChange.setTextColor(color)
        binding.tvQuoteDetailStatus.text = getString(
            DesignR.string.market_quote_status,
            formatUpdatedAt(snapshot.updatedAtMillis),
            if (snapshot.isSuspended) getString(DesignR.string.market_suspended) else getString(DesignR.string.market_trading),
        )
        renderMetrics(snapshot)
        // 分时图的 ± 幅度按当日涨跌幅自适应（10cm 股用 10%，20cm 用 20% 太宽，改用实际幅度 × 2）
        snapshot.changePct?.let { pct ->
            val range = (kotlin.math.abs(pct) * 2.2).coerceIn(0.5, 12.0)
            binding.viewQuoteMinute.rangePct = range
        }
    }

    private fun renderMetrics(snapshot: QuoteSnapshot) {
        val grid = binding.gridQuoteDetailMetrics
        grid.removeAllViews()
        val items = listOf(
            getString(DesignR.string.market_metric_open) to MarketFormat.price(snapshot.open),
            getString(DesignR.string.market_metric_high) to MarketFormat.price(snapshot.high),
            getString(DesignR.string.market_metric_low) to MarketFormat.price(snapshot.low),
            getString(DesignR.string.market_metric_prev_close) to MarketFormat.price(snapshot.prevClose),
            getString(DesignR.string.market_metric_volume) to MarketFormat.hands(snapshot.volumeHand),
            getString(DesignR.string.market_metric_amount) to MarketFormat.amount(snapshot.amountYuan),
            getString(DesignR.string.market_metric_turnover) to MarketFormat.plainPct(snapshot.turnoverPct),
            getString(DesignR.string.market_metric_amplitude) to MarketFormat.plainPct(snapshot.amplitudePct),
            getString(DesignR.string.market_metric_volume_ratio) to (snapshot.volumeRatio?.let { String.format(java.util.Locale.CHINA, "%.2f", it) } ?: "--"),
            getString(DesignR.string.market_metric_pe) to (snapshot.peTtm?.let { String.format(java.util.Locale.CHINA, "%.2f", it) } ?: "--"),
            getString(DesignR.string.market_metric_pb) to (snapshot.pb?.let { String.format(java.util.Locale.CHINA, "%.2f", it) } ?: "--"),
            getString(DesignR.string.market_metric_market_cap) to MarketFormat.amount(snapshot.totalMarketCapYuan),
            getString(DesignR.string.market_metric_float_cap) to MarketFormat.amount(snapshot.floatMarketCapYuan),
            // 涨跌停价：东财 stock/get 不返回，由仓库层用昨收 × 板块幅度本地算出（§4.4）。
            // 停牌 / 无昨收时为 null → 显示 "--"，不隐藏格子（保持 12 格网格对齐）。
            getString(DesignR.string.market_metric_limit_up) to MarketFormat.price(snapshot.limitUp),
            getString(DesignR.string.market_metric_limit_down) to MarketFormat.price(snapshot.limitDown),
        )
        items.forEach { (label, value) ->
            grid.addView(createMetricCell(label, value))
        }
    }

    private fun createMetricCell(label: String, value: String): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = GridLayout.LayoutParams().apply {
                width = 0
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(0, dp(4), 0, dp(4))
            }
            addView(
                TextView(context).apply {
                    text = label
                    textSize = 10.5f
                    setTextColor(PlayHmThemeManager.resolveAttrColor(this@StockQuoteDetailActivity, DesignR.attr.palTextTertiary))
                },
            )
            addView(
                TextView(context).apply {
                    text = value
                    textSize = 12.5f
                    setTextColor(PlayHmThemeManager.resolveAttrColor(this@StockQuoteDetailActivity, DesignR.attr.palTextPrimary))
                },
            )
        }

    private fun buildPeriodChips(period: KPeriod, adjust: Adjust) {
        val row = binding.rowQuotePeriods
        val signature = "${period.name}|${adjust.name}"
        if (row.tag == signature) return
        row.tag = signature
        row.removeAllViews()
        // K 线的「日K/周K/月K」「前复权/不复权」是行业标准术语，中英文环境下都用这一套写法
        KPeriod.entries.forEach { option ->
            row.addView(
                createChip(
                    text = MarketStrings.label(this@StockQuoteDetailActivity, option),
                    selected = option == period,
                    onClick = { viewModel.selectPeriod(option) },
                ),
            )
        }
        row.addView(createChip("|", selected = false, enabled = false, onClick = {}))
        Adjust.entries.forEach { option ->
            row.addView(
                createChip(
                    text = MarketStrings.label(this@StockQuoteDetailActivity, option),
                    selected = option == adjust,
                    onClick = { viewModel.selectAdjust(option) },
                ),
            )
        }
    }

    private fun createChip(
        text: String,
        selected: Boolean,
        enabled: Boolean = true,
        onClick: () -> Unit,
    ): TextView = TextView(this).apply {
        this.text = text
        textSize = 11f
        gravity = Gravity.CENTER
        setPadding(dp(10), dp(5), dp(10), dp(5))
        isSelected = selected
        isEnabled = enabled
        setTextColor(
            when {
                !enabled -> PlayHmThemeManager.resolveAttrColor(this@StockQuoteDetailActivity, DesignR.attr.palTextTertiary)
                selected -> 0xFFFFFFFF.toInt()
                else -> PlayHmThemeManager.resolveAttrColor(this@StockQuoteDetailActivity, DesignR.attr.palTextSecondary)
            },
        )
        if (enabled) setBackgroundResource(DesignR.drawable.bg_quote_chip)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { marginEnd = dp(6) }
        if (enabled) setOnClickListener { onClick() }
    }

    private fun renderOrderBook(book: OrderBook) {
        binding.listQuoteAsks.removeAllViews()
        binding.listQuoteBids.removeAllViews()
        val textSecondary = PlayHmThemeManager.resolveAttrColor(this, DesignR.attr.palTextSecondary)
        book.asks.forEach { level -> binding.listQuoteAsks.addView(createOrderBookRow(level, palette, textSecondary)) }
        book.bids.forEach { level -> binding.listQuoteBids.addView(createOrderBookRow(level, palette, textSecondary)) }
        val ratio = book.commissionRatioPct
        binding.tvQuoteOrderBookRatio.text = if (ratio == null) {
            "--"
        } else {
            getString(DesignR.string.market_commission_ratio, ratio)
        }
        binding.tvQuoteOrderBookRatio.setTextColor(palette.forChange(ratio))
    }

    private fun createOrderBookRow(level: OrderBookLevel, palette: QuotePalette, labelColor: Int): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(2), 0, dp(2))
            addView(
                TextView(context).apply {
                    text = level.label
                    textSize = 11.5f
                    setTextColor(labelColor)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                },
            )
            addView(
                TextView(context).apply {
                    text = MarketFormat.price(level.price)
                    textSize = 12.5f
                    setTextColor(palette.forChange(level.price?.let { p ->
                        val ref = binding.tvQuoteDetailPrice.text.toString().toDoubleOrNull()
                        if (ref != null && ref > 0) p - ref else 0.0
                    }))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                },
            )
            addView(
                TextView(context).apply {
                    text = MarketFormat.hands(level.volumeHand)
                    textSize = 12f
                    gravity = Gravity.END
                    setTextColor(PlayHmThemeManager.resolveAttrColor(this@StockQuoteDetailActivity, DesignR.attr.palTextPrimary))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                },
            )
        }

    private fun renderTicks(ticks: List<Tick>) {
        val container = binding.listQuoteTicks
        container.removeAllViews()
        ticks.take(20).forEach { tick ->
            container.addView(
                LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(2), 0, dp(2))
                    val color = when (tick.side) {
                        TickSide.BUY -> palette.up
                        TickSide.SELL -> palette.down
                        TickSide.NEUTRAL -> palette.flat
                    }
                    addView(
                        TextView(context).apply {
                            text = tick.time
                            textSize = 11f
                            setTextColor(PlayHmThemeManager.resolveAttrColor(this@StockQuoteDetailActivity, DesignR.attr.palTextTertiary))
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        },
                    )
                    addView(
                        TextView(context).apply {
                            text = MarketFormat.price(tick.price)
                            textSize = 12f
                            setTextColor(color)
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        },
                    )
                    addView(
                        TextView(context).apply {
                            text = when (tick.side) {
                                TickSide.BUY -> getString(DesignR.string.market_tick_buy) + " " +
                                    MarketFormat.hands(tick.volumeHand)
                                TickSide.SELL -> getString(DesignR.string.market_tick_sell) + " " +
                                    MarketFormat.hands(tick.volumeHand)
                                TickSide.NEUTRAL -> "— " + MarketFormat.hands(tick.volumeHand)
                            }
                            textSize = 11.5f
                            gravity = Gravity.END
                            setTextColor(color)
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        },
                    )
                },
            )
        }
    }

    private fun renderBillboards(state: QuoteDetailUiState) {
        val billboardContainer = binding.listQuoteBillboards
        val blockContainer = binding.listQuoteBlockTrades
        billboardContainer.removeAllViews()
        blockContainer.removeAllViews()
        state.billboards.take(5).forEach { entry ->
            billboardContainer.addView(
                createSimpleRow(
                    title = "${entry.name} ${entry.code}",
                    subtitle = entry.reason.orEmpty(),
                    value = MarketFormat.signedAmount(entry.netBuyYuan),
                    valueColor = palette.forChange(entry.netBuyYuan),
                ),
            )
        }
        state.blockTrades.take(5).forEach { entry ->
            blockContainer.addView(
                createSimpleRow(
                    title = "${entry.name} ${entry.code}",
                    subtitle = getString(
                        DesignR.string.market_block_trade_line,
                        entry.date,
                        MarketFormat.price(entry.dealPrice),
                        MarketFormat.pct(entry.premiumPct),
                    ),
                    value = MarketFormat.amount(entry.amountYuan),
                    valueColor = palette.forChange(entry.premiumPct),
                ),
            )
        }
    }

    private fun renderMargin(state: QuoteDetailUiState) {
        val container = binding.listQuoteMargin
        container.removeAllViews()
        val margin = state.margin ?: return
        val latest = margin.latest ?: return
        binding.tvQuoteMarginLatest.text = getString(
            DesignR.string.market_margin_latest,
            latest.date,
            MarketFormat.amount(latest.financingBalanceYuan),
            MarketFormat.amount(latest.securitiesBalanceYuan),
        )
        margin.days.take(6).forEach { day ->
            container.addView(
                createSimpleRow(
                    title = day.date,
                    subtitle = getString(
                        DesignR.string.market_margin_buy_repay,
                        MarketFormat.amount(day.financingBuyYuan),
                        MarketFormat.amount(day.financingRepayYuan),
                    ),
                    value = MarketFormat.amount(day.totalBalanceYuan),
                    valueColor = PlayHmThemeManager.resolveAttrColor(this, DesignR.attr.palTextPrimary),
                ),
            )
        }
    }

    private fun createSimpleRow(title: String, subtitle: String, value: String, valueColor: Int): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(4))
            val column = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                addView(
                    TextView(context).apply {
                        text = title
                        textSize = 12f
                        setTextColor(PlayHmThemeManager.resolveAttrColor(this@StockQuoteDetailActivity, DesignR.attr.palTextPrimary))
                    },
                )
                if (subtitle.isNotBlank()) {
                    addView(
                        TextView(context).apply {
                            text = subtitle
                            textSize = 10.5f
                            setTextColor(PlayHmThemeManager.resolveAttrColor(this@StockQuoteDetailActivity, DesignR.attr.palTextTertiary))
                        },
                    )
                }
            }
            addView(column)
            addView(
                TextView(context).apply {
                    text = value
                    textSize = 12f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(valueColor)
                },
            )
        }

    private fun renderSectorChips(state: QuoteDetailUiState) {
        val container = binding.listQuoteSectors
        container.removeAllViews()
        state.sectors.take(10).forEach { sector ->
            val chips = (container.getChildAt(container.childCount - 1) as? LinearLayout)
                ?.takeIf { it.childCount < 3 }
                ?: LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { bottomMargin = dp(4) }
                    container.addView(this)
                }
            chips.addView(
                TextView(this).apply {
                    text = "${sector.name} ${MarketFormat.pct(sector.changePct)}"
                    textSize = 10.5f
                    setPadding(dp(8), dp(3), dp(8), dp(3))
                    setTextColor(palette.forChange(sector.changePct))
                    setBackgroundResource(DesignR.drawable.bg_chip_neutral)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { marginEnd = dp(6) }
                    setOnClickListener {
                        startActivity(MarketBoardActivity.createIntent(this@StockQuoteDetailActivity, "board").apply {
                            putExtra(MarketExtras.EXTRA_SECTOR_CODE, sector.code)
                            putExtra(MarketExtras.EXTRA_SECTOR_NAME, sector.name)
                        })
                    }
                },
            )
        }
    }

    // ── 交互 ─────────────────────────────────────────────────────────────────

    private fun toggleColorScheme() {
        colorScheme = if (colorScheme == QuoteColorScheme.RED_UP) {
            QuoteColorScheme.GREEN_UP
        } else {
            QuoteColorScheme.RED_UP
        }
        palette = QuoteColors.from(this, colorScheme)
        lifecycleScope.launch { settingsRepository.setQuoteColorScheme(colorScheme) }
        val state = viewModel.uiState.value
        state.snapshot?.let { renderSnapshot(it) }
        state.minute?.let { binding.viewQuoteMinute.setData(it, palette) }
        state.candles?.let { binding.viewQuoteKline.setData(it, palette) }
        render(state)
    }

    override fun onStart() {
        super.onStart()
        // 行情轮询只在页面可见时跑（后台不刷，避免东财限流）。
        // binding 尚未建好（onCreate 前异常路径）时不启动，onResume 也不会有后续渲染。
        if (!::binding.isInitialized) return
        viewModel.startPolling()
    }

    override fun onStop() {
        viewModel.stopPolling()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (!::binding.isInitialized) return
        lifecycleScope.launch {
            val settings = settingsRepository.userSettings.first()
            if (settings.quoteColorScheme != colorScheme) {
                colorScheme = settings.quoteColorScheme
                palette = QuoteColors.from(this@StockQuoteDetailActivity, colorScheme)
                val state = viewModel.uiState.value
                state.minute?.let { binding.viewQuoteMinute.setData(it, palette) }
                state.candles?.let { binding.viewQuoteKline.setData(it, palette) }
                render(state)
            }
        }
    }

    // ── 工具 ─────────────────────────────────────────────────────────────────

    /** 分时的纵轴幅度：以当日实际振幅为准（指数 ±1%，个股按涨跌幅自适应）。 */
    private fun computeMinuteRangePct(prevClose: Double?, prices: List<Double>): Double {
        if (prevClose == null || prevClose <= 0.0 || prices.isEmpty()) return 1.0
        val maxDeviation = prices.maxOf { kotlin.math.abs(it - prevClose) } / prevClose * 100.0
        return (maxDeviation * 1.25).coerceIn(0.2, 12.0)
    }

    private fun formatUpdatedAt(millis: Long): String {
        if (millis <= 0L) return "--"
        val formatter = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.CHINA)
        return formatter.format(java.util.Date(millis))
    }

    private fun Throwable.toUserMessage(): String =
        // toFriendlyMessage 是 Throwable? 的扩展函数，必须用接收者语法调用
        this.toFriendlyMessage(this@StockQuoteDetailActivity)

    companion object {
        fun createIntent(context: Context, secId: String, name: String): Intent =
            Intent(context, StockQuoteDetailActivity::class.java).apply {
                putExtra(MarketExtras.EXTRA_SEC_ID, secId)
                putExtra(MarketExtras.EXTRA_SEC_NAME, name)
            }
    }
}
