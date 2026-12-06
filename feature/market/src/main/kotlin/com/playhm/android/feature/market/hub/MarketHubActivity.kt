package com.playhm.android.feature.market.hub

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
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
import com.playhm.android.core.model.market.Exchange
import com.playhm.android.core.model.market.IndexQuote
import com.playhm.android.core.model.market.LimitPools
import com.playhm.android.core.model.market.MarketBreadth
import com.playhm.android.core.model.market.MarketFormat
import com.playhm.android.core.model.market.MarketModule
import com.playhm.android.core.model.market.SectorRow
import com.playhm.android.core.model.market.StreakLadder
import com.playhm.android.core.ui.ext.dp
import com.playhm.android.core.ui.ext.launchOnStarted
import com.playhm.android.core.ui.view.PageStateController
import com.playhm.android.core.ui.view.market.QuoteColors
import com.playhm.android.core.ui.view.market.QuotePalette
import com.playhm.android.feature.market.MarketExtras
import com.playhm.android.feature.market.MarketStrings
import com.playhm.android.feature.market.board.MarketBoardActivity
import com.playhm.android.feature.market.databinding.ActivityMarketHubBinding
import com.playhm.android.feature.market.detail.StockDetailActivity
import com.playhm.android.feature.market.detail.StockQuoteDetailActivity
import com.playhm.android.feature.market.search.MarketSearchActivity
import com.playhm.android.feature.market.watchlist.MarketWatchlistViewModel
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import timber.log.Timber

/**
 * 行情 Hub：指数横滑条 + 涨跌分布 + 涨停池 + 六张模块卡。
 *
 * 布局是 XML（`activity_market_hub.xml`），但**模块卡是动态生成的**：
 * 六张卡的徽标颜色/描述都来自 [MarketModule]，写死在 XML 里会重复六遍。
 * 指数的走势小图也是动态加的自绘 View —— 见 [addIndexCard]。
 */
@AndroidEntryPoint
class MarketHubActivity : AppCompatActivity() {

    @Inject
    lateinit var settingsRepository: SettingsRepository

    private lateinit var binding: ActivityMarketHubBinding
    private val viewModel: MarketHubViewModel by viewModels()

    /** 自选页签的 ViewModel：与行情 VM 并列，同一 Activity 作用域。 */
    private val watchlistViewModel: MarketWatchlistViewModel by viewModels()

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

        binding = ActivityMarketHubBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.skinDecorMarketHub.skin = settings.skin

        ViewCompat.setOnApplyWindowInsetsListener(binding.layoutMarketHubRoot) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(top = bars.top, bottom = bars.bottom)
            insets
        }

        binding.btnMarketHubBack.setOnClickListener { finish() }
        binding.btnMarketHubRefresh.setOnClickListener { refreshActiveTab() }
        binding.btnMarketHubColorScheme.setOnClickListener { toggleColorScheme() }
        setupTabBar(savedInstanceState)
        binding.swipeMarketHub.setColorSchemeColors(
            PlayHmThemeManager.resolveAttrColor(this, DesignR.attr.palAccent),
        )
        binding.swipeMarketHub.setOnRefreshListener { viewModel.refresh() }

        stateController = PageStateController(binding.stateMarketHub)
        stateController.hide()

        buildModuleCards()

        launchOnStarted {
            viewModel.uiState.collect { state ->
                binding.swipeMarketHub.isRefreshing = state.isRefreshing
                renderIndexes(state.indexes)
                renderAmount(state.indexAmountYuan)
                renderBreadth(state.breadth)
                renderLimitPools(state.limitPools)
                renderStreakLadder(state.streakLadder)
                renderTopSectors(state.topSectors)
                binding.tvMarketHubUpdatedAt.text = if (state.updatedAtMillis > 0) {
                    getString(DesignR.string.market_updated_at, formatClock(state.updatedAtMillis))
                } else {
                    ""
                }

                // 状态面板（loading/error）只服务于「行情」页签：
                // 自选页有自己的 loading / 空态，不能被行情页的错误盖住。
                when {
                    activeTab == TAB_WATCHLIST -> {
                        stateController.hide()
                    }
                    state.isLoading && state.indexes.isEmpty() && state.breadth == null -> {
                        binding.swipeMarketHub.visibility = View.INVISIBLE
                        stateController.showLoading()
                    }
                    state.error != null && state.indexes.isEmpty() -> {
                        binding.swipeMarketHub.visibility = View.INVISIBLE
                        stateController.showError(state.error) { viewModel.retry() }
                    }
                    else -> {
                        // 用 VISIBLE 而非 isVisible=true：后者会无视当前页签强行显示
                        binding.swipeMarketHub.visibility = View.VISIBLE
                        stateController.hide()
                    }
                }
            }
        }
    }

    // ── 顶部页签（行情 / 自选） ───────────────────────────────────────────────

    private var activeTab = TAB_MARKET

    /** 用于淡出结束后隐藏旧面板；Fragment/Activity 重建时要能取消。 */
    private val hideHandler = android.os.Handler(android.os.Looper.getMainLooper())

    /**
     * 页签初始化。
     *
     * 已做容错：页签本身是「锦上添花」，任何一步失败都不该让整页闪退 ——
     * 失败时降级为「只有行情页、没有自选页签」，并把异常打进 logcat。
     */
    private fun setupTabBar(savedInstanceState: Bundle?) {
        // 自选页签是可选能力：ViewModel 取不到就算了，不能让整页挂掉。
        val watchlistReady = runCatching {
            // 触发 ViewModel 创建（Hilt 注入链有问题会在这里抛）
            watchlistViewModel
            true
        }.onFailure {
            Timber.e(it, "market hub: 自选 ViewModel 创建失败，降级为单页签")
        }.getOrDefault(false)

        runCatching {
            binding.tabBarMarketHub.addTab(getString(DesignR.string.market_hub_tab_market))
            if (watchlistReady) {
                binding.tabBarMarketHub.addTab(getString(DesignR.string.market_hub_tab_watchlist))
            }
            binding.tabBarMarketHub.onTabSelected = { index -> switchTab(index, animate = true) }
        }.onFailure {
            Timber.e(it, "market hub: 页签栏构建失败")
        }

        if (watchlistReady) {
            runCatching {
                binding.watchlistPaneMarketHub.setPalette(palette)
                binding.watchlistPaneMarketHub.bind(
                    viewModel = watchlistViewModel,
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
            }.onFailure {
                Timber.e(it, "market hub: 自选面板绑定失败")
            }
        }

        val initial = savedInstanceState?.getInt(KEY_ACTIVE_TAB, TAB_MARKET) ?: TAB_MARKET
        runCatching { switchTab(initial, animate = false) }
            .onFailure { Timber.e(it, "market hub: 初始页签切换失败") }
    }

    /**
     * 切换页签。
     *
     * 过渡：文字放大动画由 [MarketTabBar] 自己完成；页面内容在这里做
     * 「淡入 + 轻微上移」，两者时长一致（[TAB_SWITCH_MS]），观感才是一个动作。
     */
    private fun switchTab(index: Int, animate: Boolean) {
        activeTab = index
        val showWatchlist = index == TAB_WATCHLIST
        binding.tabBarMarketHub.select(index, animate = animate)

        val incoming: View = if (showWatchlist) binding.watchlistPaneMarketHub else binding.swipeMarketHub
        val outgoing: View = if (showWatchlist) binding.swipeMarketHub else binding.watchlistPaneMarketHub

        // 刷新按钮的语义随页签变化 → 顶部工具栏只在行情页可用
        binding.btnMarketHubColorScheme.isEnabled = !showWatchlist
        binding.btnMarketHubColorScheme.alpha = if (showWatchlist) 0.4f else 1f

        if (!animate) {
            outgoing.visibility = View.GONE
            incoming.visibility = View.VISIBLE
            incoming.alpha = 1f
            incoming.translationY = 0f
            return
        }

        outgoing.animate().cancel()
        incoming.animate().cancel()
        hideHandler.removeCallbacksAndMessages(null)

        // 旧页面：快速淡出（不位移，避免两层同时移动显得"跳"）
        outgoing.animate()
            .alpha(0f)
            .setDuration(TAB_SWITCH_MS / FADE_OUT_DIVISOR)
            .start()

        // 新页面：淡入 + 8dp 上浮归位
        incoming.visibility = View.VISIBLE
        incoming.alpha = 0f
        incoming.translationY = dp(8).toFloat()
        incoming.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(TAB_SWITCH_MS)
            .setInterpolator(DecelerateInterpolator())
            .start()

        // 用 Handler 兜底而不是 `withEndAction`：后者只在动画**正常走完**时触发，
        // 视图不可见 / 未 attach / 动画被打断时会被静默跳过，导致旧页面永远不 GONE
        //（两个面板叠在一起，看着像"页面没切过去"）。
        hideHandler.postDelayed({
            if (activeTab != index) return@postDelayed
            outgoing.visibility = View.GONE
            outgoing.alpha = 1f
            outgoing.translationY = 0f
        }, TAB_SWITCH_MS / FADE_OUT_DIVISOR + HIDE_GRACE_MS)
    }

    /** 顶部刷新按钮：作用于当前页签。 */
    private fun refreshActiveTab() {
        when (activeTab) {
            TAB_WATCHLIST -> watchlistViewModel.refresh()
            else -> viewModel.refresh()
        }
    }

    // ── 卡片 ─────────────────────────────────────────────────────────────────

    /** 六张模块卡（沪深京 / 板块 / 创业板 / 科创板 / 北交所）。 */
    private fun buildModuleCards() {
        val container = binding.listMarketModules
        container.removeAllViews()
        MarketModule.entries.forEach { module ->
            container.addView(createModuleCard(module))
        }
    }

    private fun createModuleCard(module: MarketModule): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(DesignR.drawable.bg_glass_card)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(9) }
            isClickable = true
            isFocusable = true
            setOnClickListener { openModule(module) }
        }
        val badge = TextView(this).apply {
            text = module.badge
            gravity = Gravity.CENTER
            textSize = 12f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundResource(DesignR.drawable.bg_accent_pill_button)
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46))
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(12)
            }
        }
        column.addView(
            TextView(this).apply {
                text = MarketStrings.label(this@MarketHubActivity, module)
                textSize = 15f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(PlayHmThemeManager.resolveAttrColor(this@MarketHubActivity, DesignR.attr.palTextPrimary))
            },
        )
        column.addView(
            TextView(this).apply {
                text = MarketStrings.description(this@MarketHubActivity, module)
                textSize = 11.5f
                setTextColor(PlayHmThemeManager.resolveAttrColor(this@MarketHubActivity, DesignR.attr.palTextSecondary))
                setPadding(0, dp(2), 0, 0)
            },
        )
        // 模块内页签提示（沪/深/京 三页签）
        if (module.segments().isNotEmpty()) {
            val chips = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(6), 0, 0)
            }
            module.segments().forEach { segment ->
                chips.addView(
                    TextView(this).apply {
                        text = MarketStrings.label(this@MarketHubActivity, segment)
                        textSize = 10f
                        setTextColor(PlayHmThemeManager.resolveAttrColor(this@MarketHubActivity, DesignR.attr.palTextSecondary))
                        setBackgroundResource(DesignR.drawable.bg_chip_neutral)
                        setPadding(dp(7), dp(2), dp(7), dp(2))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { marginEnd = dp(5) }
                    },
                )
            }
            column.addView(chips)
        }
        card.addView(badge)
        card.addView(column)
        card.addView(
            TextView(this).apply {
                text = "›"
                textSize = 20f
                setTextColor(PlayHmThemeManager.resolveAttrColor(this@MarketHubActivity, DesignR.attr.palTextTertiary))
            },
        )
        return card
    }

    private fun openModule(module: MarketModule) {
        startActivity(MarketBoardActivity.createIntent(this, module.key))
    }

    // ── 指数横滑 ──────────────────────────────────────────────────────────────

    private fun renderIndexes(indexes: List<IndexQuote>) {
        val row = binding.rowMarketIndexes
        val signature = indexes.joinToString("|") { "${it.secId}:${it.price}:${it.changePct}" }
        if (row.tag == signature) return
        row.tag = signature
        row.removeAllViews()
        if (indexes.isEmpty()) {
            row.addView(
                TextView(this).apply {
                    text = "—"
                    textSize = 12f
                    setTextColor(PlayHmThemeManager.resolveAttrColor(this@MarketHubActivity, DesignR.attr.palTextTertiary))
                    setPadding(dp(4), dp(8), dp(4), dp(8))
                },
            )
            return
        }
        indexes.forEach { quote -> row.addView(addIndexCard(quote)) }
    }

    private fun addIndexCard(quote: IndexQuote): View {
        val color = palette.forChange(quote.changePct)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(DesignR.drawable.bg_glass_card)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(dp(140), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(9)
            }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                startActivity(StockQuoteDetailActivity.createIntent(this@MarketHubActivity, quote.secId, quote.name))
            }
        }
        card.addView(
            TextView(this).apply {
                text = quote.name
                textSize = 12f
                setTextColor(PlayHmThemeManager.resolveAttrColor(this@MarketHubActivity, DesignR.attr.palTextSecondary))
            },
        )
        card.addView(
            TextView(this).apply {
                text = MarketFormat.index(quote.price)
                textSize = 19f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(color)
                setPadding(0, dp(2), 0, 0)
            },
        )
        card.addView(
            TextView(this).apply {
                text = "${MarketFormat.delta(quote.changeAmount)}  ${MarketFormat.pct(quote.changePct)}"
                textSize = 11.5f
                setTextColor(color)
            },
        )
        return card
    }

    // ── 分布 / 涨停池 ─────────────────────────────────────────────────────────

    private fun renderBreadth(breadth: MarketBreadth?) {
        binding.breadthMarketHub.setData(breadth, palette)
        if (breadth == null) {
            binding.tvMarketBreadthSummary.text = "--"
            binding.tvMarketBreadthUp.text = "--"
            binding.tvMarketBreadthFlat.text = "--"
            binding.tvMarketBreadthDown.text = "--"
            return
        }
        binding.tvMarketBreadthSummary.text = getString(
            DesignR.string.market_breadth_summary,
            breadth.totalCount,
            breadth.upRatioPct,
        )
        binding.tvMarketBreadthUp.text = getString(DesignR.string.market_breadth_up, breadth.upCount, breadth.limitUpCount)
        binding.tvMarketBreadthUp.setTextColor(palette.up)
        binding.tvMarketBreadthFlat.text = getString(DesignR.string.market_breadth_flat, breadth.flatCount)
        binding.tvMarketBreadthDown.text = getString(DesignR.string.market_breadth_down, breadth.downCount, breadth.limitDownCount)
        binding.tvMarketBreadthDown.setTextColor(palette.down)
        // 本地聚合口径要标明，避免用户以为是全市场
        if (breadth.local) {
            binding.tvMarketBreadthSummary.append(getString(DesignR.string.market_breadth_local_suffix))
        }
    }

    private fun renderLimitPools(pools: LimitPools?) {
        // 三个池全空 = 上游没取到（或今天真的没有）→ 整块隐藏，不显示「涨停 0 家」
        val hasAny = pools != null &&
            (pools.limitUp.isNotEmpty() || pools.limitDown.isNotEmpty() || pools.broken.isNotEmpty())
        binding.cardMarketLimitPool.isVisible = hasAny
        if (pools == null) return
        binding.tvMarketLimitPoolSummary.text = getString(
            DesignR.string.market_limit_pool_summary,
            pools.limitUp.size,
            pools.limitDown.size,
            pools.broken.size,
        )
        val row = binding.rowMarketLimitUpChips
        row.removeAllViews()
        pools.limitUp.take(6).forEach { item ->
            row.addView(
                TextView(this).apply {
                    text = if (item.streak > 1) {
                        getString(DesignR.string.market_streak_boards, item.name, item.streak)
                    } else {
                        item.name
                    }
                    textSize = 11f
                    setTextColor(palette.up)
                    setBackgroundResource(DesignR.drawable.bg_chip_neutral)
                    setPadding(dp(8), dp(4), dp(8), dp(4))
                    isClickable = true
                    isFocusable = true
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { marginEnd = dp(6) }
                    // 池里只有 code，没有 secid → 用交易所规则补市场号
                    setOnClickListener {
                        val secId = "${Exchange.marketPrefixOf(item.code)}.${item.code}"
                        startActivity(
                            StockQuoteDetailActivity
                                .createIntent(this@MarketHubActivity, secId, item.name),
                        )
                    }
                },
            )
        }
    }

    /** 两市成交额；拿不到就整行隐藏（不留「--」占位）。 */
    private fun renderAmount(amountYuan: Double?) {
        binding.cardMarketAmount.isVisible = amountYuan != null && amountYuan > 0
        if (amountYuan == null) return
        binding.tvMarketHubAmount.text = MarketFormat.amount(amountYuan)
    }

    /**
     * 连板梯队。
     *
     * 数据来自涨停池的 `lbc` 聚合（[com.playhm.android.core.model.market.StreakLadder]）。
     * **没有 2 板以上的股票时整块隐藏**——显示「最高 0 板」比不显示更糟。
     */
    private fun renderStreakLadder(ladder: StreakLadder) {
        binding.cardMarketStreak.isVisible = !ladder.isEmpty
        if (ladder.isEmpty) return
        binding.tvMarketStreakSummary.text = getString(
            DesignR.string.market_streak_summary,
            ladder.streakingCount,
            ladder.maxBoards,
        )
        val row = binding.rowMarketStreakTiers
        row.removeAllViews()
        // 最高板那只单独做一个强调 chip，后面跟各档分布
        ladder.maxBoardsName?.let { name ->
            row.addView(
                TextView(this).apply {
                    text = getString(DesignR.string.market_streak_boards, name, ladder.maxBoards)
                    textSize = 11f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(0xFFFFFFFF.toInt())
                    setBackgroundResource(DesignR.drawable.bg_accent_pill_button)
                    setPadding(dp(9), dp(4), dp(9), dp(4))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { marginEnd = dp(6) }
                },
            )
        }
        ladder.tiers.forEach { tier ->
            row.addView(
                TextView(this).apply {
                    text = getString(DesignR.string.market_streak_tier, tier.boards, tier.count)
                    textSize = 10.5f
                    setTextColor(PlayHmThemeManager.resolveAttrColor(this@MarketHubActivity, DesignR.attr.palTextSecondary))
                    setBackgroundResource(DesignR.drawable.bg_chip_neutral)
                    setPadding(dp(7), dp(3), dp(7), dp(3))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { marginEnd = dp(5) }
                },
            )
        }
    }

    /** 领涨板块 Top 5；拿不到就整块隐藏。点击进该板块的成分股榜单。 */
    private fun renderTopSectors(sectors: List<SectorRow>) {
        binding.cardMarketSectorRank.isVisible = sectors.isNotEmpty()
        val row = binding.rowMarketSectorRank
        row.removeAllViews()
        if (sectors.isEmpty()) return
        sectors.forEach { sector ->
            row.addView(
                TextView(this).apply {
                    text = buildString {
                        append(sector.name)
                        append("  ")
                        append(MarketFormat.pct(sector.changePct))
                    }
                    textSize = 11f
                    setTextColor(palette.forChange(sector.changePct))
                    setBackgroundResource(DesignR.drawable.bg_quote_chip)
                    setPadding(dp(9), dp(5), dp(9), dp(5))
                    isClickable = true
                    isFocusable = true
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { marginEnd = dp(6) }
                    setOnClickListener {
                        startActivity(
                            MarketBoardActivity.createIntent(this@MarketHubActivity, MarketModule.BOARD.key).apply {
                                putExtra(MarketExtras.EXTRA_SECTOR_CODE, sector.code)
                                putExtra(MarketExtras.EXTRA_SECTOR_NAME, sector.name)
                            },
                        )
                    }
                },
            )
        }
    }

    // ── 配色切换 ──────────────────────────────────────────────────────────────

    /** 一键切换 红涨绿跌 ↔ 绿涨红跌（同时持久化到 DataStore，全 App 生效）。 */
    private fun toggleColorScheme() {
        colorScheme = if (colorScheme == QuoteColorScheme.RED_UP) {
            QuoteColorScheme.GREEN_UP
        } else {
            QuoteColorScheme.RED_UP
        }
        palette = QuoteColors.from(this, colorScheme)
        lifecycleScope.launch {
            settingsRepository.setQuoteColorScheme(colorScheme)
        }
        // 立即重绘（对应数据未变，强制走一次 render）
        binding.rowMarketIndexes.tag = null
        renderIndexes(viewModel.uiState.value.indexes)
        renderBreadth(viewModel.uiState.value.breadth)
        renderLimitPools(viewModel.uiState.value.limitPools)
        renderStreakLadder(viewModel.uiState.value.streakLadder)
        renderTopSectors(viewModel.uiState.value.topSectors)
        binding.watchlistPaneMarketHub.setPalette(palette)
        buildModuleCards()
        // 配色是「立即生效但无视觉焦点变化」的操作 → 用 Toast 明确反馈当前方案
        android.widget.Toast.makeText(
            this,
            getString(
                if (colorScheme == QuoteColorScheme.RED_UP) {
                    DesignR.string.market_color_scheme_red_up
                } else {
                    DesignR.string.market_color_scheme_green_up
                },
            ),
            android.widget.Toast.LENGTH_SHORT,
        ).show()
    }

    private fun formatClock(millis: Long): String {
        val formatter = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.CHINA)
        return formatter.format(java.util.Date(millis))
    }

    override fun onDestroy() {
        hideHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_ACTIVE_TAB, activeTab)
    }

    override fun onResume() {
        super.onResume()
        if (!::binding.isInitialized) return
        // 从详情页返回时配色可能已被修改
        lifecycleScope.launch {
            val settings = settingsRepository.userSettings.first()
            if (settings.quoteColorScheme != colorScheme) {
                colorScheme = settings.quoteColorScheme
                palette = QuoteColors.from(this@MarketHubActivity, colorScheme)
                binding.rowMarketIndexes.tag = null
                renderIndexes(viewModel.uiState.value.indexes)
                renderBreadth(viewModel.uiState.value.breadth)
                renderLimitPools(viewModel.uiState.value.limitPools)
                // 自选面板的涨跌配色也要跟着切
                binding.watchlistPaneMarketHub.setPalette(palette)
            }
        }
    }

    companion object {
        private const val TAB_MARKET = 0
        private const val TAB_WATCHLIST = 1
        private const val KEY_ACTIVE_TAB = "market_hub_active_tab"
        private const val TAB_SWITCH_MS = 260L
        private const val FADE_OUT_DIVISOR = 3L
        private const val HIDE_GRACE_MS = 24L

        fun createIntent(context: Context): Intent = Intent(context, MarketHubActivity::class.java)
    }
}

