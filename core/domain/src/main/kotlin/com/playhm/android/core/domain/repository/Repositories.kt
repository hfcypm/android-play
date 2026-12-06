package com.playhm.android.core.domain.repository

import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.model.AppSkin
import com.playhm.android.core.model.Article
import com.playhm.android.core.model.Banner
import com.playhm.android.core.model.CoinRankEntry
import com.playhm.android.core.model.CoinRecord
import com.playhm.android.core.model.CollectArticle
import com.playhm.android.core.model.HistoryEntry
import com.playhm.android.core.model.LanguageMode
import com.playhm.android.core.model.market.Adjust
import com.playhm.android.core.model.market.BillboardEntry
import com.playhm.android.core.model.market.BlockTradeEntry
import com.playhm.android.core.model.market.CandleSeries
import com.playhm.android.core.model.market.FundFlow
import com.playhm.android.core.model.market.IndexQuote
import com.playhm.android.core.model.market.KPeriod
import com.playhm.android.core.model.market.LimitPools
import com.playhm.android.core.model.market.MarginSeries
import com.playhm.android.core.model.market.MarketBreadth
import com.playhm.android.core.model.market.MarketModule
import com.playhm.android.core.model.market.MarketSort
import com.playhm.android.core.model.market.MinuteSeries
import com.playhm.android.core.model.market.OrderBook
import com.playhm.android.core.model.market.QuotePage
import com.playhm.android.core.model.market.QuoteSnapshot
import com.playhm.android.core.model.market.SectorKind
import com.playhm.android.core.model.market.SectorRow
import com.playhm.android.core.model.market.Tick
import com.playhm.android.core.model.PageData
import com.playhm.android.core.model.ProjectItem
import com.playhm.android.core.model.ProjectTab
import com.playhm.android.core.model.QuoteColorScheme
import com.playhm.android.core.model.ReaderFontRatio
import com.playhm.android.core.model.StockFlashPage
import com.playhm.android.core.model.StockChartPeriod
import com.playhm.android.core.model.StockIntradaySeries
import com.playhm.android.core.model.StockKlineSeries
import com.playhm.android.core.model.StockMarketBoard
import com.playhm.android.core.model.StockQuoteDetail
import com.playhm.android.core.model.StockSearchCandidate
import com.playhm.android.core.model.ThemeMode
import com.playhm.android.core.model.TreeChapter
import com.playhm.android.core.model.User
import com.playhm.android.core.model.UserSettings
import com.playhm.android.core.model.WatchlistStockItem
import com.playhm.android.core.model.WatchlistStockPage
import com.playhm.android.core.model.WxChapter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Clean Architecture Domain Repository contracts.
 */

interface HomeRepository {
    suspend fun getBanners(forceRefresh: Boolean = false): AppResult<List<Banner>>
    suspend fun getHomeArticles(page: Int, forceRefresh: Boolean = false): AppResult<PageData<Article>>
}

interface ProjectRepository {
    suspend fun getProjectTabs(forceRefresh: Boolean = false): AppResult<List<ProjectTab>>
    suspend fun getProjectArticles(
        cid: Long,
        page: Int,
        forceRefresh: Boolean = false,
    ): AppResult<PageData<ProjectItem>>
}

interface OfficialRepository {
    suspend fun getWxChapters(forceRefresh: Boolean = false): AppResult<List<WxChapter>>
    suspend fun getWxArticles(
        chapterId: Long,
        page: Int,
        forceRefresh: Boolean = false,
    ): AppResult<PageData<Article>>
}

interface SystemRepository {
    suspend fun getTreeChapters(forceRefresh: Boolean = false): AppResult<List<TreeChapter>>
    suspend fun getChapterById(chapterId: Long, forceRefresh: Boolean = false): AppResult<TreeChapter?>
    suspend fun getTreeArticles(
        cid: Long,
        page: Int,
        forceRefresh: Boolean = false,
    ): AppResult<PageData<Article>>
}

sealed interface AuthSessionState {
    data object Loading : AuthSessionState
    data class Authenticated(val user: User) : AuthSessionState
    data object Unauthenticated : AuthSessionState
    data class Error(
        val error: com.playhm.android.core.common.error.WanError,
        val cachedUser: User? = null,
    ) : AuthSessionState
}

interface AuthRepository {
    val sessionState: StateFlow<AuthSessionState>
    val hasSessionCookie: Flow<Boolean>

    suspend fun refreshUserInfo(): AppResult<User?>
    suspend fun login(username: String, password: String): AppResult<User>
    suspend fun register(username: String, password: String, repassword: String): AppResult<User>
    suspend fun logout(): AppResult<Unit>
}

interface MineRepository {
    suspend fun getCoinRecords(page: Int): AppResult<PageData<CoinRecord>>
    suspend fun getCoinRank(page: Int, forceRefresh: Boolean = false): AppResult<PageData<CoinRankEntry>>
    suspend fun getCollectedArticles(page: Int): AppResult<PageData<CollectArticle>>
    suspend fun collectArticle(articleId: Long): AppResult<Unit>
    suspend fun uncollectFromFeed(articleId: Long): AppResult<Unit>
    suspend fun uncollect(id: Long, originId: Long): AppResult<Unit>
    suspend fun getMyShares(page: Int): AppResult<PageData<Article>>
    suspend fun addShare(title: String, link: String): AppResult<Unit>
    suspend fun deleteShare(id: Long): AppResult<Unit>
}

interface HistoryRepository {
    val historyEntries: Flow<List<HistoryEntry>>
    suspend fun recordVisit(link: String, title: String)
    suspend fun removeVisit(link: String)
    suspend fun clearAllVisits()
}

interface SettingsRepository {
    val userSettings: Flow<UserSettings>
    suspend fun setThemeMode(mode: ThemeMode)
    suspend fun setLanguageMode(mode: LanguageMode)
    suspend fun setSkin(skin: AppSkin)
    suspend fun setReaderFontRatio(ratio: ReaderFontRatio)
    suspend fun setQuoteColorScheme(scheme: QuoteColorScheme)

    /**
     * 保存实验室列表拖拽后的顺序（`LabTool` 枚举名，按展示先后排列）。
     *
     * 写入后 [userSettings] 会立即发射带新顺序的 [UserSettings]，下次进入实验室时按此顺序渲染。
     */
    suspend fun setLabToolOrder(order: List<String>)
}

data class HttpBinRawEcho(
    val status: Int,
    val costMs: Long,
    val body: String,
)

data class HttpBinTypedEcho(
    val url: String,
    val origin: String,
)

interface NetTestRepository {
    suspend fun runGetRaw(): AppResult<HttpBinRawEcho>
    suspend fun runGetTyped(): AppResult<HttpBinTypedEcho>
    suspend fun runPostJson(name: String, framework: String): AppResult<HttpBinRawEcho>
}

interface StockFlashRepository {
    /**
     * Fetches a 30-item page of 7×24 A-Share flash dispatches with primary-to-fallback failover:
     * - [page]: 1-based page index (used by Sina 7×24 feed)
     * - [cursor]: opaque pagination cursor (`realSort` watermark used by EastMoney 7×24 fallback)
     * - [pageSize]: defaults to [StockFlashPage.PAGE_SIZE] (`30`)
     */
    suspend fun getFlashPage(
        page: Int = 1,
        cursor: String = "",
        pageSize: Int = StockFlashPage.PAGE_SIZE,
    ): AppResult<StockFlashPage>
}


// ─────────────────────────────────────────────────────────────────────────────
// 行情（A 股，见 docs/07-ashare-market-design.md）
// ─────────────────────────────────────────────────────────────────────────────

/**
 * A 股行情仓库。
 *
 * 一律返回 [AppResult]；分页接口的 `page` 从 **1** 开始（与上游一致）。
 * 缓存由实现层内部处理，调用方不需要关心 TTL。
 */
interface MarketRepository {

    /** 列表（个股）。[fs] 来自 [BoardSegment.fs] 或 [MarketModule.listFs]。 */
    suspend fun getQuoteList(
        fs: String,
        sort: MarketSort,
        desc: Boolean,
        page: Int,
        pageSize: Int = 100,
        forceRefresh: Boolean = false,
    ): AppResult<QuotePage>

    /** 指数横滑卡的批量快照。 */
    suspend fun getIndexQuotes(secIds: List<String>, forceRefresh: Boolean = false): AppResult<List<IndexQuote>>

    /** 个股/指数/板块快照。 */
    suspend fun getSnapshot(secId: String, forceRefresh: Boolean = false): AppResult<QuoteSnapshot>

    /** 五档盘口（不含缓存：盘口 1 秒就过期）。 */
    suspend fun getOrderBook(secId: String): AppResult<OrderBook>

    /** 分时（[days] = 1 或 5）。 */
    suspend fun getMinuteSeries(secId: String, days: Int = 1, forceRefresh: Boolean = false): AppResult<MinuteSeries>

    /** K 线。 */
    suspend fun getCandles(
        secId: String,
        period: KPeriod,
        adjust: Adjust = Adjust.PRE,
        limit: Int = 320,
        forceRefresh: Boolean = false,
    ): AppResult<CandleSeries>

    /** 逐笔成交（最近 [limit] 笔）。 */
    suspend fun getTicks(secId: String, limit: Int = 60): AppResult<List<Tick>>

    /** 个股资金流（今日 + 5/10 日）。 */
    suspend fun getFundFlow(secId: String, forceRefresh: Boolean = false): AppResult<FundFlow>

    /** 全市场涨跌分布。京市等无全市场口径时由实现层降级为本地聚合（`local = true`）。 */
    suspend fun getBreadth(module: MarketModule?, forceRefresh: Boolean = false): AppResult<MarketBreadth>

    /** 涨停 / 跌停 / 炸板池。 */
    suspend fun getLimitPools(forceRefresh: Boolean = false): AppResult<LimitPools>

    /** 板块列表（行业 / 概念 / 地域）。 */
    suspend fun getSectors(
        kind: SectorKind,
        sort: MarketSort = MarketSort.CHANGE,
        desc: Boolean = true,
        forceRefresh: Boolean = false,
    ): AppResult<List<SectorRow>>

    /** 板块成分股（按涨幅降序的第一页）。 */
    suspend fun getSectorConstituents(
        sectorCode: String,
        sort: MarketSort = MarketSort.CHANGE,
        page: Int = 1,
        pageSize: Int = 100,
        forceRefresh: Boolean = false,
    ): AppResult<QuotePage>

    /** 两融（T+1，按日期倒序）。 */
    suspend fun getMargin(code: String, days: Int = 60, forceRefresh: Boolean = false): AppResult<MarginSeries>

    /** 龙虎榜（[date] 为 `yyyy-MM-dd`；传空串表示上游最新交易日）。 */
    suspend fun getBillboard(date: String, forceRefresh: Boolean = false): AppResult<List<BillboardEntry>>

    /** 大宗交易。[code] 为空表示全市场。 */
    suspend fun getBlockTrades(code: String? = null, forceRefresh: Boolean = false): AppResult<List<BlockTradeEntry>>

    /** 个股所属板块（行业/概念/地域 chips）。 */
    suspend fun getStockSectors(secId: String, forceRefresh: Boolean = false): AppResult<List<SectorRow>>

    // ── 搜索 ────────────────────────────────────────────────────────────────

    /**
     * 按 6 位代码 / 中文名 / 拼音首字母搜索 A 股、指数与 ETF。
     *
     * 上游：腾讯 `smartbox.gtimg.cn/s3/`（主）→ 东财 `searchapi.eastmoney.com`（备）。
     * 结果已带实时价格与涨跌幅，可直接渲染。
     */
    suspend fun searchStocks(keyword: String): AppResult<List<StockSearchCandidate>>

    /** 批量快照（自选股列表用；一次请求最多 60 个 symbol）。 */
    suspend fun getBatchQuotes(symbols: List<String>): AppResult<List<StockQuoteDetail>>

    /** 单只标的的实时报价 + 五档盘口（lab 详情页迁移后仍用它）。 */
    suspend fun getStockQuote(symbol: String): AppResult<StockQuoteDetail>

    /** 分时序列；[days] = 1 或 5。含均价线。 */
    suspend fun getIntradaySeries(symbol: String, days: Int = 1): AppResult<StockIntradaySeries>

    /** 前复权 K 线（日/周/月），带 MA5/10/20。 */
    suspend fun getKlineSeries(
        symbol: String,
        period: StockChartPeriod = StockChartPeriod.KLINE_DAY,
        count: Int = 120,
    ): AppResult<StockKlineSeries>

    // ── 自选股（本地 Room，符号形如 `sh600519`）────────────────────────────

    /** 反应式自选股符号集合（按加入时间倒序）。 */
    val watchlistSymbols: Flow<Set<String>>

    /** 反应式自选股数量。 */
    val watchlistCount: Flow<Int>

    /** 某只票是否已收藏。 */
    fun observeIsInWatchlist(symbol: String): Flow<Boolean>

    /** 分页读自选股；[refreshLiveQuotes] 为真时用批量快照回填并刷新本地缓存。 */
    suspend fun getWatchlistPage(
        page: Int = 1,
        pageSize: Int = WatchlistStockItem.PAGE_SIZE,
        refreshLiveQuotes: Boolean = true,
    ): AppResult<WatchlistStockPage>

    /** 收藏（已存在则置顶）。 */
    suspend fun addToWatchlist(
        symbol: String,
        code: String,
        name: String,
        board: StockMarketBoard = StockMarketBoard.SH_MAIN,
        price: Double? = null,
        change: Double? = null,
        changePercent: Double? = null,
    )

    /** 取消收藏。 */
    suspend fun removeFromWatchlist(symbol: String)

    /** 切换收藏；返回 `true` 表示现在已收藏。 */
    suspend fun toggleWatchlist(
        symbol: String,
        code: String,
        name: String,
        board: StockMarketBoard = StockMarketBoard.SH_MAIN,
        price: Double? = null,
        change: Double? = null,
        changePercent: Double? = null,
    ): Boolean
}
