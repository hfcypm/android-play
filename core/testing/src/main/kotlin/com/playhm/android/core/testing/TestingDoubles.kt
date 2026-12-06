package com.playhm.android.core.testing

import com.playhm.android.core.common.error.WanError
import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.common.url.UrlPolicy
import com.playhm.android.core.domain.repository.AuthRepository
import com.playhm.android.core.domain.repository.AuthSessionState
import com.playhm.android.core.domain.repository.HistoryRepository
import com.playhm.android.core.domain.repository.HomeRepository
import com.playhm.android.core.domain.repository.HttpBinRawEcho
import com.playhm.android.core.domain.repository.HttpBinTypedEcho
import com.playhm.android.core.domain.repository.MineRepository
import com.playhm.android.core.domain.repository.MarketRepository
import com.playhm.android.core.domain.repository.NetTestRepository
import com.playhm.android.core.domain.repository.OfficialRepository
import com.playhm.android.core.domain.repository.ProjectRepository
import com.playhm.android.core.domain.repository.SettingsRepository
import com.playhm.android.core.domain.repository.StockFlashRepository
import com.playhm.android.core.domain.repository.SystemRepository
import com.playhm.android.core.model.AppSkin
import com.playhm.android.core.model.Article
import com.playhm.android.core.model.Banner
import com.playhm.android.core.model.CoinRankEntry
import com.playhm.android.core.model.CoinRecord
import com.playhm.android.core.model.CollectArticle
import com.playhm.android.core.model.HistoryEntry
import com.playhm.android.core.model.LanguageMode
import com.playhm.android.core.model.PageData
import com.playhm.android.core.model.ProjectItem
import com.playhm.android.core.model.ProjectTab
import com.playhm.android.core.model.QuoteColorScheme
import com.playhm.android.core.model.ReaderFontRatio
import com.playhm.android.core.model.StockFlashItem
import com.playhm.android.core.model.StockFlashPage
import com.playhm.android.core.model.StockCandleBar
import com.playhm.android.core.model.StockChartPeriod
import com.playhm.android.core.model.StockIntradayPoint
import com.playhm.android.core.model.StockIntradaySeries
import com.playhm.android.core.model.StockKlineSeries
import com.playhm.android.core.model.StockMarketBoard
import com.playhm.android.core.model.StockQuoteDetail
import com.playhm.android.core.model.StockSearchCandidate
import com.playhm.android.core.model.ThemeMode
import com.playhm.android.core.model.TreeChapter
import com.playhm.android.core.model.TreeSection
import com.playhm.android.core.model.User
import com.playhm.android.core.model.market.Adjust
import com.playhm.android.core.model.market.BillboardEntry
import com.playhm.android.core.model.market.BlockTradeEntry
import com.playhm.android.core.model.market.BreadthBucket
import com.playhm.android.core.model.market.Candle
import com.playhm.android.core.model.market.CandleSeries
import com.playhm.android.core.model.market.FundFlow
import com.playhm.android.core.model.market.IndexQuote
import com.playhm.android.core.model.market.KPeriod
import com.playhm.android.core.model.market.LimitPools
import com.playhm.android.core.model.market.LimitUpItem
import com.playhm.android.core.model.market.MarginDay
import com.playhm.android.core.model.market.MarginSeries
import com.playhm.android.core.model.market.MarketBreadth
import com.playhm.android.core.model.market.MarketModule
import com.playhm.android.core.model.market.MarketSort
import com.playhm.android.core.model.market.MinutePoint
import com.playhm.android.core.model.market.MinuteSeries
import com.playhm.android.core.model.market.OrderBook
import com.playhm.android.core.model.market.OrderBookLevel
import com.playhm.android.core.model.market.QuotePage
import com.playhm.android.core.model.market.QuoteRow
import com.playhm.android.core.model.market.QuoteSnapshot
import com.playhm.android.core.model.market.SectorKind
import com.playhm.android.core.model.market.SectorRow
import com.playhm.android.core.model.market.StreakLadder
import com.playhm.android.core.model.market.Tick
import com.playhm.android.core.model.market.TickSide
import com.playhm.android.core.model.UserSettings
import com.playhm.android.core.model.WatchlistStockItem
import com.playhm.android.core.model.WatchlistStockPage
import com.playhm.android.core.model.WxChapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(
    val testDispatcher: TestDispatcher = UnconfinedTestDispatcher(),
) : TestWatcher() {
    override fun starting(description: Description) {
        Dispatchers.setMain(testDispatcher)
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }
}

class FakeAuthRepository(
    initialState: AuthSessionState = AuthSessionState.Unauthenticated,
) : AuthRepository {
    private val _session = MutableStateFlow(initialState)
    override val sessionState: StateFlow<AuthSessionState> = _session.asStateFlow()

    override val hasSessionCookie: Flow<Boolean> = _session.map { it is AuthSessionState.Authenticated }

    var nextRefreshResult: AppResult<User?>? = null
    var nextLoginResult: AppResult<User> = AppResult.Success(
        User(
            id = 1L,
            username = "playhm_tester",
            nickname = "PlayHM Tester",
            email = "",
            icon = "",
            coinCount = 120,
            level = 2,
            rank = 99,
        ),
    )
    var nextRegisterResult: AppResult<User> = nextLoginResult

    fun emitSession(state: AuthSessionState) {
        _session.value = state
    }

    override suspend fun refreshUserInfo(): AppResult<User?> {
        nextRefreshResult?.let { custom ->
            if (custom is AppResult.Error && custom.error.code == -1001) {
                _session.value = AuthSessionState.Unauthenticated
            }
            return custom
        }
        return when (val current = _session.value) {
            is AuthSessionState.Authenticated -> AppResult.Success(current.user)
            is AuthSessionState.Error -> AppResult.Success(current.cachedUser)
            else -> AppResult.Success(null)
        }
    }

    override suspend fun login(username: String, password: String): AppResult<User> {
        if (nextLoginResult is AppResult.Success) {
            _session.value = AuthSessionState.Authenticated((nextLoginResult as AppResult.Success).data)
        }
        return nextLoginResult
    }

    override suspend fun register(username: String, password: String, repassword: String): AppResult<User> {
        if (nextRegisterResult is AppResult.Success) {
            _session.value = AuthSessionState.Authenticated((nextRegisterResult as AppResult.Success).data)
        }
        return nextRegisterResult
    }

    override suspend fun logout(): AppResult<Unit> {
        _session.value = AuthSessionState.Unauthenticated
        return AppResult.Success(Unit)
    }
}

class FakeHistoryRepository : HistoryRepository {
    private val entries = MutableStateFlow<List<HistoryEntry>>(emptyList())

    override val historyEntries: Flow<List<HistoryEntry>> = entries.asStateFlow()

    override suspend fun recordVisit(link: String, title: String) {
        val clean = UrlPolicy.normalizeHttpLink(link) ?: return
        val normalizedTitle = title.trim().ifEmpty { clean }
        val next = listOf(
            HistoryEntry(
                link = clean,
                title = normalizedTitle,
                visitedAt = System.currentTimeMillis(),
            ),
        ) + entries.value.filterNot { it.link == clean }
        entries.value = next.take(100)
    }

    override suspend fun removeVisit(link: String) {
        val clean = UrlPolicy.normalizeHttpLink(link) ?: link
        entries.value = entries.value.filterNot { it.link == clean }
    }

    override suspend fun clearAllVisits() {
        entries.value = emptyList()
    }
}

class FakeMineRepository : MineRepository {
    val addedShares = mutableListOf<Pair<String, String>>()
    var collectArticleResult: AppResult<Unit> = AppResult.Success(Unit)
    var uncollectFeedResult: AppResult<Unit> = AppResult.Success(Unit)
    var coinRecordsResult: AppResult<PageData<CoinRecord>> = AppResult.Success(PageData(emptyList(), over = true))
    var collectedArticlesResult: AppResult<PageData<CollectArticle>> =
        AppResult.Success(PageData(emptyList(), over = true))

    override suspend fun getCoinRecords(page: Int): AppResult<PageData<CoinRecord>> = coinRecordsResult

    override suspend fun getCoinRank(page: Int, forceRefresh: Boolean): AppResult<PageData<CoinRankEntry>> =
        AppResult.Success(PageData(emptyList(), over = true))

    override suspend fun getCollectedArticles(page: Int): AppResult<PageData<CollectArticle>> =
        collectedArticlesResult

    override suspend fun collectArticle(articleId: Long): AppResult<Unit> = collectArticleResult

    override suspend fun uncollectFromFeed(articleId: Long): AppResult<Unit> = uncollectFeedResult

    override suspend fun uncollect(id: Long, originId: Long): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun getMyShares(page: Int): AppResult<PageData<Article>> =
        AppResult.Success(PageData(emptyList(), over = true))

    override suspend fun addShare(title: String, link: String): AppResult<Unit> {
        addedShares += title to link
        return AppResult.Success(Unit)
    }

    override suspend fun deleteShare(id: Long): AppResult<Unit> = AppResult.Success(Unit)
}

class FakeHomeRepository : HomeRepository {
    var bannersResult: AppResult<List<Banner>> = AppResult.Success(
        listOf(Banner(1L, "HarmonyOS Banner", "", "https://wanandroid.com")),
    )
    val pages = mutableMapOf<Int, AppResult<PageData<Article>>>()

    override suspend fun getBanners(forceRefresh: Boolean): AppResult<List<Banner>> = bannersResult

    override suspend fun getHomeArticles(page: Int, forceRefresh: Boolean): AppResult<PageData<Article>> =
        pages[page] ?: AppResult.Success(
            PageData(
                items = listOf(PlayHmTestFixtures.sampleArticle(id = page * 10L + 1L)),
                over = page >= 1,
                total = 2,
            ),
        )
}

class FakeProjectRepository : ProjectRepository {
    var tabsResult: AppResult<List<ProjectTab>> = AppResult.Success(
        listOf(ProjectTab(294L, "完整项目"), ProjectTab(402L, "跨平台应用")),
    )
    val pagesByCid = mutableMapOf<Pair<Long, Int>, AppResult<PageData<ProjectItem>>>()

    override suspend fun getProjectTabs(forceRefresh: Boolean): AppResult<List<ProjectTab>> = tabsResult

    override suspend fun getProjectArticles(
        cid: Long,
        page: Int,
        forceRefresh: Boolean,
    ): AppResult<PageData<ProjectItem>> =
        pagesByCid[cid to page] ?: AppResult.Success(
            PageData(
                items = listOf(
                    ProjectItem(
                        id = cid * 100 + page,
                        title = "Project-$cid-$page",
                        desc = "Clean Architecture",
                        cover = "",
                        author = "playhm",
                        time = "2026-12-05",
                        link = "https://www.wanandroid.com/p/$cid/$page",
                    ),
                ),
                over = true,
                total = 1,
            ),
        )
}

class FakeSystemRepository : SystemRepository {
    var chapters: List<TreeChapter> = listOf(
        TreeChapter(
            id = 150L,
            name = "开发环境",
            sections = listOf(
                TreeSection(60L, "Android Studio相关"),
                TreeSection(169L, "gradle"),
            ),
        ),
    )
    var fetchCalls = 0
    val articlesByCidPage = mutableMapOf<Pair<Long, Int>, AppResult<PageData<Article>>>()

    override suspend fun getTreeChapters(forceRefresh: Boolean): AppResult<List<TreeChapter>> =
        AppResult.Success(chapters)

    override suspend fun getChapterById(chapterId: Long, forceRefresh: Boolean): AppResult<TreeChapter?> =
        AppResult.Success(chapters.firstOrNull { it.id == chapterId })

    override suspend fun getTreeArticles(
        cid: Long,
        page: Int,
        forceRefresh: Boolean,
    ): AppResult<PageData<Article>> {
        fetchCalls += 1
        return articlesByCidPage[cid to page] ?: AppResult.Success(
            PageData(
                items = listOf(PlayHmTestFixtures.sampleArticle(id = cid * 10 + page, title = "Sec-$cid-$page")),
                over = true,
                total = 1,
            ),
        )
    }
}

class FakeSettingsRepository : SettingsRepository {
    private val state = MutableStateFlow(UserSettings())
    override val userSettings: Flow<UserSettings> = state.asStateFlow()

    override suspend fun setThemeMode(mode: ThemeMode) {
        state.update { it.copy(themeMode = mode) }
    }

    override suspend fun setLanguageMode(mode: LanguageMode) {
        state.update { it.copy(languageMode = mode) }
    }

    override suspend fun setSkin(skin: AppSkin) {
        state.update { it.copy(skin = skin) }
    }

    override suspend fun setReaderFontRatio(ratio: ReaderFontRatio) {
        state.update { it.copy(readerFontRatio = ratio) }
    }

    override suspend fun setQuoteColorScheme(scheme: QuoteColorScheme) {
        state.update { it.copy(quoteColorScheme = scheme) }
    }

    override suspend fun setLabToolOrder(order: List<String>) {
        state.update { it.copy(labToolOrder = order) }
    }
}

class FakeOfficialRepository : OfficialRepository {
    var chapters: List<WxChapter> = listOf(
        WxChapter(408L, "鸿洋"),
        WxChapter(409L, "郭霖"),
    )

    override suspend fun getWxChapters(forceRefresh: Boolean): AppResult<List<WxChapter>> =
        AppResult.Success(chapters)

    override suspend fun getWxArticles(
        chapterId: Long,
        page: Int,
        forceRefresh: Boolean,
    ): AppResult<PageData<Article>> = AppResult.Success(
        PageData(
            items = listOf(PlayHmTestFixtures.sampleArticle(id = chapterId * 10 + page, title = "Wx-$chapterId-$page")),
            over = true,
            total = 1,
        ),
    )
}

class FakeNetTestRepository : NetTestRepository {
    override suspend fun runGetRaw(): AppResult<HttpBinRawEcho> =
        AppResult.Success(HttpBinRawEcho(status = 200, costMs = 24L, body = """{"url":"https://httpbin.org/get"}"""))

    override suspend fun runGetTyped(): AppResult<HttpBinTypedEcho> =
        AppResult.Success(HttpBinTypedEcho(url = "https://httpbin.org/get", origin = "203.0.113.10"))

    override suspend fun runPostJson(name: String, framework: String): AppResult<HttpBinRawEcho> =
        AppResult.Success(HttpBinRawEcho(status = 200, costMs = 31L, body = """{"json":{"name":"$name"}}"""))
}

class FakeStockFlashRepository : StockFlashRepository {
    val pages = mutableMapOf<Int, AppResult<StockFlashPage>>()

    override suspend fun getFlashPage(
        page: Int,
        cursor: String,
        pageSize: Int,
    ): AppResult<StockFlashPage> {
        pages[page]?.let { return it }
        val start = (page - 1) * pageSize + 1
        val items = (start until (start + pageSize)).map { idx ->
            StockFlashItem(
                id = "sina_$idx",
                title = "沪深两市实时快讯 #$idx：硬科技板块持续活跃",
                content = "据市场实时监测数据显示，第 $idx 条 A 股快讯详情：半导体、算力基础设施与先进制造板块成交额显著放大，机构资金延续净流入态势。",
                publishTime = String.format(java.util.Locale.US, "2026-12-05 14:%02d:18", idx % 60),
                source = "新浪7×24",
                tags = listOf("A股", if (idx % 3 == 0) "焦点" else "市场"),
                docUrl = "https://finance.sina.com.cn/7x24/?id=$idx",
                important = idx % 4 == 1,
            )
        }
        return AppResult.Success(
            StockFlashPage(
                items = items,
                nextPage = page + 1,
                nextCursor = "",
                hasMore = page < 3,
                activeSource = "新浪7×24",
            ),
        )
    }
}


/**
 * 行情仓库的确定性假实现（供 smoke 与 feature 单测使用）。
 *
 * 数据刻意「有涨有跌有停牌」，让 UI 分支（红/绿/灰、分页、三页签）都能被覆盖。
 */
class FakeMarketRepository(
    private val totalPerSegment: Int = 240,
    private val failNext: () -> Boolean = { false },
) : MarketRepository {

    private val snapshotReads = mutableMapOf<String, Int>()

    var listCalls: Int = 0
        private set

    override suspend fun getQuoteList(
        fs: String,
        sort: MarketSort,
        desc: Boolean,
        page: Int,
        pageSize: Int,
        forceRefresh: Boolean,
    ): AppResult<QuotePage> {
        listCalls += 1
        if (failNext()) return AppResult.Error(WanError.network("fake failure"))
        val ordered = (1..totalPerSegment).map { index -> fakeRow(fs, index) }
            .let { rows -> if (desc) rows.sortedByDescending { it.changePct ?: 0.0 } else rows.sortedBy { it.changePct ?: 0.0 } }
        val from = (page - 1) * pageSize
        val slice = ordered.drop(from).take(pageSize)
        return AppResult.Success(
            QuotePage(
                rows = slice,
                total = totalPerSegment,
                page = page,
                pageSize = pageSize,
                hasMore = page * pageSize < totalPerSegment,
            ),
        )
    }

    override suspend fun getIndexQuotes(secIds: List<String>, forceRefresh: Boolean): AppResult<List<IndexQuote>> =
        AppResult.Success(
            secIds.mapIndexed { index, secId ->
                IndexQuote(
                    secId = secId,
                    name = listOf("上证指数", "深证成指", "创业板指", "科创50", "北证50").getOrElse(index) { "指数$index" },
                    price = 3300.0 + index * 120.0,
                    changePct = 0.85 - index * 0.42,
                    changeAmount = 28.1 - index * 6.0,
                    amountYuan = 5.2e11,
                )
            },
        )

    override suspend fun getSnapshot(secId: String, forceRefresh: Boolean): AppResult<QuoteSnapshot> =
        AppResult.Success(fakeSnapshot(secId))

    override suspend fun getOrderBook(secId: String): AppResult<OrderBook> {
        val base = 1682.0
        return AppResult.Success(
            OrderBook(
                asks = (1..5).map { level ->
                    OrderBookLevel("卖${listOf("一", "二", "三", "四", "五")[level - 1]}", base + level * 0.1, 120L * level)
                }.reversed(),
                bids = (1..5).map { level ->
                    OrderBookLevel("买${listOf("一", "二", "三", "四", "五")[level - 1]}", base - level * 0.1, 150L * level)
                },
                innerVolumeHand = 12_345L,
                outerVolumeHand = 23_456L,
            ),
        )
    }

    override suspend fun getMinuteSeries(secId: String, days: Int, forceRefresh: Boolean): AppResult<MinuteSeries> {
        val points = (0 until 240).map { index ->
            val minute = 9 * 60 + 30 + index + if (index >= 120) 90 else 0
            val label = "%02d:%02d".format(minute / 60, minute % 60)
            MinutePoint(
                time = label,
                price = 1682.0 + kotlin.math.sin(index / 18.0) * 9,
                avgPrice = 1682.0 + index * 0.01,
                volumeHand = 200L + (index % 40) * 37L,
            )
        }
        return AppResult.Success(MinuteSeries(secId, "贵州茅台", 1670.0, points, days))
    }

    override suspend fun getCandles(
        secId: String,
        period: KPeriod,
        adjust: Adjust,
        limit: Int,
        forceRefresh: Boolean,
    ): AppResult<CandleSeries> {
        val candles = (0 until limit.coerceAtMost(240)).map { index ->
            val close = 1600.0 + kotlin.math.sin(index / 12.0) * 90 + index
            Candle(
                date = "2024-%02d-%02d".format(1 + index / 28, 1 + index % 28),
                open = close - 6,
                close = close,
                high = close + 11,
                low = close - 13,
                volumeHand = 30_000L + (index % 17) * 2_100L,
                amountYuan = close * 3_000_000,
                changePct = 0.8 - (index % 5) * 0.4,
                turnoverPct = 1.2,
            )
        }
        return AppResult.Success(CandleSeries(secId, period, adjust, candles))
    }

    override suspend fun getTicks(secId: String, limit: Int): AppResult<List<Tick>> =
        AppResult.Success(
            (0 until limit.coerceAtMost(60)).map { index ->
                Tick(
                    time = "14:%02d:%02d".format(30 + index / 60, index % 60),
                    price = 1682.0 + (index % 7) * 0.05,
                    volumeHand = 12L + index % 30,
                    side = when (index % 3) {
                        0 -> TickSide.BUY
                        1 -> TickSide.SELL
                        else -> TickSide.NEUTRAL
                    },
                    amountYuan = 1682.0 * (12 + index % 30) * 100,
                )
            },
        )

    override suspend fun getFundFlow(secId: String, forceRefresh: Boolean): AppResult<FundFlow> =
        AppResult.Success(
            FundFlow(
                mainYuan = 3.42e8,
                superLargeYuan = 1.21e8,
                largeYuan = 2.21e8,
                mediumYuan = -0.86e8,
                smallYuan = -2.56e8,
                mainPct = 6.4,
                superLargePct = 2.3,
                largePct = 4.1,
                mediumPct = -1.6,
                smallPct = -4.8,
                main5dYuan = 9.8e8,
                main10dYuan = -2.1e8,
            ),
        )

    override suspend fun getBreadth(module: MarketModule?, forceRefresh: Boolean): AppResult<MarketBreadth> {
        val limit = module?.limitPct ?: 10
        val rows = (1..300).map { index -> fakeRow("fake", index) }
        return AppResult.Success(
            DefaultBreadthCalculator.aggregate(rows, limit),
        )
    }

    override suspend fun getLimitPools(forceRefresh: Boolean): AppResult<LimitPools> =
        AppResult.Success(
            LimitPools(
                limitUp = listOf(
                    LimitUpItem("600519", "贵州茅台", 1682.0, 10.0, 3, "白酒", "09:31", 0),
                    LimitUpItem("300750", "宁德时代", 218.4, 20.0, 2, "电池", "09:35", 1),
                ),
                limitDown = listOf(LimitUpItem("000001", "平安银行", 9.98, -10.0, 0, "银行", "10:12", 0)),
                broken = listOf(LimitUpItem("601318", "中国平安", 47.2, 6.2, 1, "保险", "10:20", 2)),
            ),
        )

    override suspend fun getSectors(
        kind: SectorKind,
        sort: MarketSort,
        desc: Boolean,
        forceRefresh: Boolean,
    ): AppResult<List<SectorRow>> =
        AppResult.Success(
            (1..20).map { index ->
                SectorRow(
                    secId = "90.BK%04d".format(1000 + index),
                    code = "BK%04d".format(1000 + index),
                    name = "${kind.titleZh}$index",
                    changePct = 3.2 - index * 0.35,
                    amountYuan = 1.2e10 - index * 3.4e8,
                    upCount = 40 - index,
                    downCount = 10 + index,
                    leaderName = "龙头$index",
                    leaderChangePct = 9.9 - index * 0.2,
                    fundFlowYuan = 3.4e8 - index * 1e7,
                    turnoverPct = 2.1,
                    laggardName = "落后$index",
                    laggardChangePct = -4.2 + index * 0.1,
                )
            },
        )

    override suspend fun getSectorConstituents(
        sectorCode: String,
        sort: MarketSort,
        page: Int,
        pageSize: Int,
        forceRefresh: Boolean,
    ): AppResult<QuotePage> = getQuoteList("b:$sectorCode", sort, true, page, pageSize, forceRefresh)

    override suspend fun getMargin(code: String, days: Int, forceRefresh: Boolean): AppResult<MarginSeries> =
        AppResult.Success(
            MarginSeries(
                code = code,
                days = (0 until days.coerceAtMost(30)).map { index ->
                    MarginDay(
                        date = "2024-11-%02d".format(30 - index),
                        financingBalanceYuan = 1.2e10 + index * 1e8,
                        financingBuyYuan = 3.4e9,
                        financingRepayYuan = 3.1e9,
                        securitiesBalanceYuan = 2.2e8,
                        totalBalanceYuan = 1.22e10 + index * 1e8,
                    )
                },
            ),
        )

    override suspend fun getBillboard(date: String, forceRefresh: Boolean): AppResult<List<BillboardEntry>> =
        AppResult.Success(
            (1..8).map { index ->
                BillboardEntry(
                    code = "60051$index",
                    name = "上榜股$index",
                    date = date.ifBlank { "2024-12-05" },
                    closePrice = 20.0 + index,
                    changePct = 10.0,
                    netBuyYuan = 8.2e7 - index * 6e6,
                    buyAmountYuan = 2.1e8,
                    sellAmountYuan = 1.3e8,
                    dealAmountYuan = 3.4e8,
                    reason = "日涨幅偏离值达 7%",
                )
            },
        )

    override suspend fun getBlockTrades(code: String?, forceRefresh: Boolean): AppResult<List<BlockTradeEntry>> =
        AppResult.Success(
            (1..5).map { index ->
                BlockTradeEntry(
                    code = code ?: "60051$index",
                    name = "大宗股$index",
                    date = "2024-12-05",
                    dealPrice = 18.2 - index * 0.1,
                    premiumPct = -3.2 + index * 0.4,
                    volumeHand = 12_000L * index,
                    amountYuan = 2.1e7 * index,
                )
            },
        )

    override suspend fun getStockSectors(secId: String, forceRefresh: Boolean): AppResult<List<SectorRow>> =
        getSectors(SectorKind.INDUSTRY, MarketSort.CHANGE, true, forceRefresh)

    private fun fakeRow(fs: String, index: Int): QuoteRow {
        val suspended = index % 41 == 0
        val change = if (suspended) null else ((index * 37) % 210 - 105) / 10.0
        return QuoteRow(
            secId = "1.6005%02d".format(index % 100),
            code = "6005%02d".format(index % 100),
            name = "示例股份$index",
            price = if (suspended) null else 10.0 + index * 0.13,
            changePct = change,
            changeAmount = change?.let { it * 0.1 },
            amountYuan = 3.2e8 - index * 1.1e5,
            turnoverPct = 1.1 + index % 9 * 0.3,
            volumeRatio = 0.8 + index % 5 * 0.2,
            amplitudePct = 3.2,
            fundFlowYuan = 1.2e7 - index * 3e4,
            limitUp = null,
            limitDown = null,
            tags = if (index % 13 == 0) listOf("ST") else emptyList(),
        )
    }

    private fun fakeSnapshot(secId: String): QuoteSnapshot {
        val reads = snapshotReads.merge(secId, 1, Int::plus) ?: 1
        val code = secId.substringAfter('.')
        val basePrice = 1682.0 + reads * 0.5
        return QuoteSnapshot(
            secId = secId,
            code = code,
            name = "贵州茅台",
            price = basePrice,
            prevClose = 1670.0,
            open = 1675.0,
            high = basePrice + 6,
            low = basePrice - 8,
            changeAmount = basePrice - 1670.0,
            changePct = (basePrice - 1670.0) / 1670.0 * 100,
            volumeHand = 28_000L,
            amountYuan = 4.7e9,
            turnoverPct = 0.36,
            amplitudePct = 1.2,
            volumeRatio = 1.05,
            peTtm = 31.4,
            pb = 9.8,
            totalMarketCapYuan = 2.1e12,
            floatMarketCapYuan = 2.1e12,
            limitUp = 1837.0,
            limitDown = 1503.0,
            updatedAtMillis = 1_700_000_000_000L + reads * 1000L,
        )
    }
    // ── 搜索 / 自选股（内存态，供 feature 单测使用）──────────────────────────

    /** 搜索结果内置几只常见标的，按代码/名称/拼音前缀匹配。 */
    private val searchableCatalog = listOf(
        StockSearchCandidate("sh600519", "600519", "贵州茅台", "GZMT", StockMarketBoard.SH_MAIN, 1528.00, 33.00, 2.21),
        StockSearchCandidate("sz002594", "002594", "比亚迪", "BYD", StockMarketBoard.SZ_MAIN, 286.50, 8.30, 2.98),
        StockSearchCandidate("sz300750", "300750", "宁德时代", "NDSD", StockMarketBoard.SZ_CHINEXT, 245.80, -3.30, -1.33),
        StockSearchCandidate("sh688981", "688981", "中芯国际", "ZXGJ", StockMarketBoard.SH_STAR, 92.60, 3.20, 3.58),
        StockSearchCandidate("sz000001", "000001", "平安银行", "PAYH", StockMarketBoard.SZ_MAIN, 11.68, 0.16, 1.39),
    )

    /** 内存自选股（symbol → 记录），测试里可直接断言。 */
    private val watchlist = linkedMapOf<String, WatchlistStockItem>()

    private val watchlistFlow = MutableStateFlow<Set<String>>(emptySet())

    override suspend fun searchStocks(keyword: String): AppResult<List<StockSearchCandidate>> {
        if (failNext()) return AppResult.Error(WanError.network("fake failure"))
        val q = keyword.trim().lowercase()
        if (q.isEmpty()) return AppResult.Success(emptyList())
        return AppResult.Success(
            searchableCatalog.filter { item ->
                item.code.contains(q) ||
                    item.symbol.contains(q) ||
                    item.name.contains(keyword.trim()) ||
                    item.pinyin.lowercase().startsWith(q)
            },
        )
    }

    override suspend fun getBatchQuotes(symbols: List<String>): AppResult<List<StockQuoteDetail>> {
        if (failNext()) return AppResult.Error(WanError.network("fake failure"))
        return AppResult.Success(
            symbols.mapNotNull { symbol ->
                fakeStockQuote(symbol)
            },
        )
    }

    override suspend fun getStockQuote(symbol: String): AppResult<StockQuoteDetail> {
        if (failNext()) return AppResult.Error(WanError.network("fake failure"))
        val quote = fakeStockQuote(symbol.lowercase())
            ?: return AppResult.Error(WanError.network("fake failure"))
        return AppResult.Success(quote)
    }

    override suspend fun getIntradaySeries(symbol: String, days: Int): AppResult<StockIntradaySeries> {
        if (failNext()) return AppResult.Error(WanError.network("fake failure"))
        // 简易匀速上行的分时；分时页只要有点可画即可。
        val points = (0 until 60).map { i ->
            StockIntradayPoint(
                time = "09:%02d".format(30 + i % 30),
                price = 10.0 + i * 0.01,
                avgPrice = 10.0 + i * 0.008,
                volumeHands = 1200L,
            )
        }
        return AppResult.Success(
            StockIntradaySeries(
                symbol = symbol,
                days = days,
                prevClose = 10.0,
                points = points,
            ),
        )
    }

    override suspend fun getKlineSeries(
        symbol: String,
        period: StockChartPeriod,
        count: Int,
    ): AppResult<StockKlineSeries> {
        if (failNext()) return AppResult.Error(WanError.network("fake failure"))
        val bars = (0 until count).map { i ->
            val open = 10.0 + i * 0.05
            val close = open + if (i % 2 == 0) 0.08 else -0.06
            StockCandleBar(
                date = "2025-01-%02d".format((i % 28) + 1),
                open = open,
                close = close,
                high = maxOf(open, close) + 0.05,
                low = minOf(open, close) - 0.05,
                volumeHands = 5200L,
                amountYuan = 5.2e6,
                changePercent = (close - open) / open * 100.0,
                turnoverRate = 1.1,
                ma5 = close - 0.02,
                ma10 = close - 0.04,
                ma20 = close - 0.06,
            )
        }
        return AppResult.Success(StockKlineSeries(symbol = symbol, period = period, bars = bars))
    }

    override val watchlistSymbols: Flow<Set<String>> = watchlistFlow.asStateFlow()

    override val watchlistCount: Flow<Int> = watchlistFlow.map { it.size }

    override fun observeIsInWatchlist(symbol: String): Flow<Boolean> =
        watchlistFlow.map { it.contains(symbol.trim().lowercase()) }

    override suspend fun getWatchlistPage(
        page: Int,
        pageSize: Int,
        refreshLiveQuotes: Boolean,
    ): AppResult<WatchlistStockPage> {
        if (failNext()) return AppResult.Error(WanError.network("fake failure"))
        val all = watchlist.values.toList()
        val safePage = page.coerceAtLeast(1)
        val offset = (safePage - 1) * pageSize
        val slice = all.drop(offset).take(pageSize)
        return AppResult.Success(
            WatchlistStockPage(
                items = slice,
                page = safePage,
                pageSize = pageSize,
                totalCount = all.size,
                hasMore = offset + slice.size < all.size,
            ),
        )
    }

    override suspend fun addToWatchlist(
        symbol: String,
        code: String,
        name: String,
        board: StockMarketBoard,
        price: Double?,
        change: Double?,
        changePercent: Double?,
    ) {
        val norm = symbol.trim().lowercase()
        if (norm.isBlank()) return
        // 重新收藏要置顶：先删后插
        watchlist.remove(norm)
        watchlist[norm] = WatchlistStockItem(
            symbol = norm,
            code = code.ifBlank { norm.drop(2) },
            name = name.ifBlank { code },
            board = board,
            price = price,
            change = change,
            changePercent = changePercent,
            addedAt = System.currentTimeMillis(),
        )
        watchlistFlow.value = watchlist.keys.reversed().toSet()
    }

    override suspend fun removeFromWatchlist(symbol: String) {
        val norm = symbol.trim().lowercase()
        watchlist.remove(norm)
        watchlistFlow.value = watchlist.keys.reversed().toSet()
    }

    override suspend fun toggleWatchlist(
        symbol: String,
        code: String,
        name: String,
        board: StockMarketBoard,
        price: Double?,
        change: Double?,
        changePercent: Double?,
    ): Boolean {
        val norm = symbol.trim().lowercase()
        if (norm.isBlank()) return false
        return if (watchlist.containsKey(norm)) {
            removeFromWatchlist(norm)
            false
        } else {
            addToWatchlist(norm, code, name, board, price, change, changePercent)
            true
        }
    }

    /** 构造一只最小的 `StockQuoteDetail`（自选股/搜索发现区只需要报价字段）。 */
    private fun fakeStockQuote(symbol: String): StockQuoteDetail? {
        val candidate = searchableCatalog.firstOrNull { it.symbol == symbol } ?: return null
        val diff = candidate.change ?: 0.0
        val pct = candidate.changePercent ?: 0.0
        val prevClose = candidate.price?.minus(diff) ?: 0.0
        return StockQuoteDetail(
            symbol = candidate.symbol,
            code = candidate.code,
            name = candidate.name,
            board = candidate.board,
            price = candidate.price ?: 0.0,
            prevClose = prevClose,
            open = prevClose,
            high = candidate.price ?: 0.0,
            low = candidate.price ?: 0.0,
            change = diff,
            changePercent = pct,
            volumeHands = 100_000L,
            amountYuan = 2_000_000_000.0,
            turnoverRate = 1.2,
            amplitude = 2.4,
            volumeRatio = 1.0,
            peTtm = 20.0,
            pb = 5.0,
            totalMarketCapYi = 1000.0,
            floatMarketCapYi = 900.0,
            limitUp = prevClose * 1.1,
            limitDown = prevClose * 0.9,
            isIndex = candidate.board == StockMarketBoard.INDEX,
        )
    }
}

object PlayHmTestFixtures {
    fun sampleArticle(id: Long = 100L, title: String = "Kotlin Coroutines Deep Dive") = Article(
        id = id,
        title = title,
        author = "hongyang",
        chapter = "Kotlin/Coroutines",
        time = "2026-12-05",
        desc = "",
        link = "https://www.wanandroid.com/blog/show/$id",
        collect = false,
    )
}

/** 与 `DefaultMarketRepository.aggregateBreadth` 等价的纯函数（fake 不能直接依赖 Android 模块外的实现类）。 */
internal object DefaultBreadthCalculator {
    fun aggregate(rows: List<QuoteRow>, limitPct: Int): MarketBreadth {
        val priced = rows.filter { it.changePct != null }
        val up = priced.count { (it.changePct ?: 0.0) > 0 }
        val down = priced.count { (it.changePct ?: 0.0) < 0 }
        return MarketBreadth(
            buckets = (-limitPct..limitPct).map { pct ->
                BreadthBucket(pct, priced.count { kotlin.math.round(it.changePct ?: 0.0).toInt() == pct })
            },
            upCount = up,
            downCount = down,
            flatCount = priced.size - up - down,
            limitUpCount = priced.count { (it.changePct ?: 0.0) >= limitPct - 0.5 },
            limitDownCount = priced.count { (it.changePct ?: 0.0) <= -limitPct + 0.5 },
            brokenLimitCount = 0,
            maxStreakBoards = 0,
            maxStreakName = null,
            local = true,
            limitLadder = StreakLadder(),
        )
    }

}
