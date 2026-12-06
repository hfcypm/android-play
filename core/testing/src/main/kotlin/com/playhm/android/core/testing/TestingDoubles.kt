package com.playhm.android.core.testing

import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.common.url.UrlPolicy
import com.playhm.android.core.domain.repository.AuthRepository
import com.playhm.android.core.domain.repository.AuthSessionState
import com.playhm.android.core.domain.repository.HistoryRepository
import com.playhm.android.core.domain.repository.HomeRepository
import com.playhm.android.core.domain.repository.HttpBinRawEcho
import com.playhm.android.core.domain.repository.HttpBinTypedEcho
import com.playhm.android.core.domain.repository.MineRepository
import com.playhm.android.core.domain.repository.NetTestRepository
import com.playhm.android.core.domain.repository.OfficialRepository
import com.playhm.android.core.domain.repository.ProjectRepository
import com.playhm.android.core.domain.repository.SettingsRepository
import com.playhm.android.core.domain.repository.StockFlashRepository
import com.playhm.android.core.domain.repository.StockMarketRepository
import com.playhm.android.core.domain.repository.SystemRepository
import com.playhm.android.core.model.AppSkin
import com.playhm.android.core.model.Article
import com.playhm.android.core.model.Banner
import com.playhm.android.core.model.CoinRankEntry
import com.playhm.android.core.model.CoinRecord
import com.playhm.android.core.model.CollectArticle
import com.playhm.android.core.model.HistoryEntry
import com.playhm.android.core.model.LanguageMode
import com.playhm.android.core.model.OrderBookLevel
import com.playhm.android.core.model.PageData
import com.playhm.android.core.model.ProjectItem
import com.playhm.android.core.model.ProjectTab
import com.playhm.android.core.model.ReaderFontRatio
import com.playhm.android.core.model.StockCandleBar
import com.playhm.android.core.model.StockChartPeriod
import com.playhm.android.core.model.StockFlashItem
import com.playhm.android.core.model.StockFlashPage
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

class FakeStockMarketRepository : StockMarketRepository {

    private val catalog = listOf(
        sampleQuote("sh600519", "600519", "贵州茅台", "GZMT", StockMarketBoard.SH_MAIN, 1528.00, 1495.00),
        sampleQuote("sz002594", "002594", "比亚迪", "BYD", StockMarketBoard.SZ_MAIN, 286.50, 278.20),
        sampleQuote("sz300750", "300750", "宁德时代", "NDSD", StockMarketBoard.SZ_CHINEXT, 245.80, 249.10),
        sampleQuote("sh688981", "688981", "中芯国际", "ZXGJ", StockMarketBoard.SH_STAR, 92.60, 89.40),
        sampleQuote("sz000001", "000001", "平安银行", "PAYH", StockMarketBoard.SZ_MAIN, 11.68, 11.52),
        sampleQuote("sh000001", "000001", "上证指数", "SZZS", StockMarketBoard.INDEX, 3426.18, 3398.50, isIndex = true),
        sampleQuote("sz399001", "399001", "深证成指", "SZCZ", StockMarketBoard.INDEX, 10892.45, 10780.10, isIndex = true),
        sampleQuote("sz399006", "399006", "创业板指", "CYBZ", StockMarketBoard.INDEX, 2285.30, 2248.00, isIndex = true),
    )

    override suspend fun searchStocks(keyword: String): AppResult<List<StockSearchCandidate>> {
        val q = keyword.trim().lowercase(java.util.Locale.ROOT)
        if (q.isEmpty()) return AppResult.Success(emptyList())
        val matched = catalog.filter { (pinyin, quote) ->
            quote.symbol.lowercase(java.util.Locale.ROOT).contains(q) ||
                quote.code.contains(q) ||
                quote.name.lowercase(java.util.Locale.ROOT).contains(q) ||
                pinyin.lowercase(java.util.Locale.ROOT).contains(q)
        }.map { (pinyin, quote) ->
            StockSearchCandidate(
                symbol = quote.symbol,
                code = quote.code,
                name = quote.name,
                pinyin = pinyin,
                board = quote.board,
                price = quote.price,
                change = quote.change,
                changePercent = quote.changePercent,
            )
        }
        return AppResult.Success(matched)
    }

    override suspend fun getBatchQuotes(symbols: List<String>): AppResult<List<StockQuoteDetail>> {
        val map = catalog.associate { it.second.symbol to it.second }
        val resolved = symbols.mapNotNull { sym ->
            map[sym.lowercase(java.util.Locale.ROOT)]
        }
        return AppResult.Success(resolved)
    }

    override suspend fun getStockQuote(symbol: String): AppResult<StockQuoteDetail> {
        val norm = symbol.lowercase(java.util.Locale.ROOT)
        val found = catalog.firstOrNull { it.second.symbol == norm }?.second
            ?: sampleQuote(norm, norm.drop(2).ifBlank { "600519" }, "测试A股", "CSAG", StockMarketBoard.SH_MAIN, 38.60, 37.20).second
        return AppResult.Success(found)
    }

    override suspend fun getIntradaySeries(symbol: String, days: Int): AppResult<StockIntradaySeries> {
        val quote = (getStockQuote(symbol) as AppResult.Success).data
        val base = quote.prevClose
        val totalPts = if (days >= 5) 120 else 60
        val points = (0 until totalPts).map { i ->
            val wave = kotlin.math.sin(i * 0.14) * (base * 0.015) + (i.toDouble() / totalPts) * (quote.price - base)
            val p = base + wave
            val avg = base + wave * 0.58
            val hh = 9 + ((30 + i) / 60)
            val mm = (30 + i) % 60
            StockIntradayPoint(
                time = String.format(java.util.Locale.US, "%02d:%02d", hh.coerceAtMost(15), mm),
                price = p,
                avgPrice = avg,
                volumeHands = 1200L + (i % 9) * 380L,
                amountYuan = p * (1200L + (i % 9) * 380L) * 100.0,
            )
        }
        return AppResult.Success(
            StockIntradaySeries(
                symbol = quote.symbol,
                prevClose = base,
                points = points,
                days = days,
                source = "腾讯行情",
            ),
        )
    }

    override suspend fun getKlineSeries(
        symbol: String,
        period: StockChartPeriod,
        count: Int,
    ): AppResult<StockKlineSeries> {
        val quote = (getStockQuote(symbol) as AppResult.Success).data
        val raw = mutableListOf<StockCandleBar>()
        var cursor = quote.prevClose * 0.92
        val total = count.coerceIn(30, 80)
        for (i in 0 until total) {
            val open = cursor
            val step = ((i % 5) - 1.8) * (quote.prevClose * 0.008)
            val close = if (i == total - 1) quote.price else (open + step)
            val high = maxOf(open, close) * 1.009
            val low = minOf(open, close) * 0.991
            val pct = if (open > 0) ((close - open) / open) * 100.0 else 0.0
            cursor = close
            raw += StockCandleBar(
                date = String.format(java.util.Locale.US, "2026-11-%02d", (i % 28) + 1),
                open = open,
                close = close,
                high = high,
                low = low,
                volumeHands = 35_000L + (i % 7) * 6_200L,
                amountYuan = close * (35_000L + (i % 7) * 6_200L) * 100.0,
                changePercent = pct,
            )
        }
        val withMa = raw.mapIndexed { idx, bar ->
            fun avg(n: Int): Double? = if (idx >= n - 1) {
                raw.subList(idx - n + 1, idx + 1).sumOf { it.close } / n.toDouble()
            } else {
                null
            }
            bar.copy(ma5 = avg(5), ma10 = avg(10), ma20 = avg(20))
        }
        return AppResult.Success(
            StockKlineSeries(
                symbol = quote.symbol,
                period = period,
                bars = withMa,
                source = "腾讯行情",
            ),
        )
    }

    private val watchlistFlow = MutableStateFlow<List<WatchlistStockItem>>(emptyList())
    private var watchlistClock: Long = 1_700_000_000_000L

    override val watchlistSymbols: Flow<Set<String>> =
        watchlistFlow.map { items -> LinkedHashSet(items.map { it.symbol }) }

    override val watchlistCount: Flow<Int> =
        watchlistFlow.map { it.size }

    override fun observeIsInWatchlist(symbol: String): Flow<Boolean> {
        val norm = symbol.trim().lowercase(java.util.Locale.ROOT)
        return watchlistFlow.map { list -> list.any { it.symbol == norm } }
    }

    override suspend fun getWatchlistPage(
        page: Int,
        pageSize: Int,
        refreshLiveQuotes: Boolean,
    ): AppResult<WatchlistStockPage> {
        val safePage = page.coerceAtLeast(1)
        val safeSize = pageSize.coerceAtLeast(1)
        val all = watchlistFlow.value.sortedByDescending { it.addedAt }
        val offset = (safePage - 1) * safeSize
        val slice = if (offset >= all.size) {
            emptyList()
        } else {
            all.subList(offset, minOf(offset + safeSize, all.size))
        }
        val quoteMap = catalog.associate { it.second.symbol to it.second }
        val enriched = if (refreshLiveQuotes) {
            slice.map { item ->
                val live = quoteMap[item.symbol]
                if (live != null) {
                    item.copy(
                        name = live.name.ifBlank { item.name },
                        board = live.board,
                        price = live.price,
                        change = live.change,
                        changePercent = live.changePercent,
                    )
                } else {
                    item
                }
            }
        } else {
            slice
        }
        return AppResult.Success(
            WatchlistStockPage(
                items = enriched,
                page = safePage,
                pageSize = safeSize,
                totalCount = all.size,
                hasMore = offset + enriched.size < all.size,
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
        val norm = symbol.trim().lowercase(java.util.Locale.ROOT)
        if (norm.isBlank()) return
        watchlistClock += 1L
        val cleanCode = code.trim().ifBlank { norm.drop(2) }
        watchlistFlow.update { current ->
            val existing = current.firstOrNull { it.symbol == norm }
            val newItem = WatchlistStockItem(
                symbol = norm,
                code = cleanCode,
                name = name.trim().ifBlank { existing?.name ?: cleanCode },
                board = board,
                price = price ?: existing?.price,
                change = change ?: existing?.change,
                changePercent = changePercent ?: existing?.changePercent,
                addedAt = watchlistClock,
            )
            listOf(newItem) + current.filterNot { it.symbol == norm }
        }
    }

    override suspend fun removeFromWatchlist(symbol: String) {
        val norm = symbol.trim().lowercase(java.util.Locale.ROOT)
        watchlistFlow.update { current -> current.filterNot { it.symbol == norm } }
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
        val norm = symbol.trim().lowercase(java.util.Locale.ROOT)
        if (norm.isBlank()) return false
        val exists = watchlistFlow.value.any { it.symbol == norm }
        return if (exists) {
            removeFromWatchlist(norm)
            false
        } else {
            addToWatchlist(norm, code, name, board, price, change, changePercent)
            true
        }
    }

    private fun sampleQuote(
        symbol: String,
        code: String,
        name: String,
        pinyin: String,
        board: StockMarketBoard,
        price: Double,
        prevClose: Double,
        isIndex: Boolean = false,
    ): Pair<String, StockQuoteDetail> {
        val diff = price - prevClose
        val pct = if (prevClose > 0) (diff / prevClose) * 100.0 else 0.0
        val bids = if (isIndex) {
            emptyList()
        } else {
            (1..5).map { lvl -> OrderBookLevel(lvl, price - lvl * 0.02, 180L * lvl) }
        }
        val asks = if (isIndex) {
            emptyList()
        } else {
            (1..5).map { lvl -> OrderBookLevel(lvl, price + lvl * 0.02, 150L * lvl) }
        }
        return pinyin to StockQuoteDetail(
            symbol = symbol,
            code = code,
            name = name,
            board = board,
            price = price,
            prevClose = prevClose,
            open = prevClose * 1.002,
            high = maxOf(price, prevClose) * 1.012,
            low = minOf(price, prevClose) * 0.992,
            change = diff,
            changePercent = pct,
            volumeHands = 286_400L,
            amountYuan = 4_680_000_000.0,
            turnoverRate = if (isIndex) null else 1.86,
            amplitude = 2.15,
            volumeRatio = 1.24,
            peTtm = if (isIndex) null else 24.8,
            pb = if (isIndex) null else 6.32,
            totalMarketCapYi = if (isIndex) null else 19_180.0,
            floatMarketCapYi = if (isIndex) null else 19_180.0,
            limitUp = if (isIndex) null else prevClose * 1.10,
            limitDown = if (isIndex) null else prevClose * 0.90,
            outerVolumeHands = 158_000L,
            innerVolumeHands = 128_400L,
            bidLevels = bids,
            askLevels = asks,
            updateTime = "12-05 15:00:00",
            source = "腾讯行情",
            isIndex = isIndex,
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
