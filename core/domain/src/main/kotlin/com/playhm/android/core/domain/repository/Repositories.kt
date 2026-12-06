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
import com.playhm.android.core.model.PageData
import com.playhm.android.core.model.ProjectItem
import com.playhm.android.core.model.ProjectTab
import com.playhm.android.core.model.ReaderFontRatio
import com.playhm.android.core.model.StockChartPeriod
import com.playhm.android.core.model.StockFlashPage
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

interface StockMarketRepository {
    /**
     * Searches A-Share equities, indices, and ETFs by 6-digit code, Chinese name, or pinyin initials,
     * enriched with live price and change percentage.
     */
    suspend fun searchStocks(keyword: String): AppResult<List<StockSearchCandidate>>

    /**
     * Fetches batch live quote snapshots for symbols (e.g. `sh000001`, `sz399001`, `sz399006`).
     */
    suspend fun getBatchQuotes(symbols: List<String>): AppResult<List<StockQuoteDetail>>

    /**
     * Fetches full real-time quote + 5-level bid/ask order book for a single stock/index.
     */
    suspend fun getStockQuote(symbol: String): AppResult<StockQuoteDetail>

    /**
     * Fetches 1-day (`days = 1`) or 5-day (`days = 5`) intraday minute series with VWAP average price.
     */
    suspend fun getIntradaySeries(symbol: String, days: Int = 1): AppResult<StockIntradaySeries>

    /**
     * Fetches forward-adjusted (`qfq`) K-line candle bars (`day`, `week`, or `month`) with MA5/10/20.
     */
    suspend fun getKlineSeries(
        symbol: String,
        period: StockChartPeriod = StockChartPeriod.KLINE_DAY,
        count: Int = 120,
    ): AppResult<StockKlineSeries>

    // --- Local Database Watchlist (`自选股`) ---

    /**
     * Reactive set of normalized stock symbols (`sh600519`, `sz300750`, ...) currently in the
     * local watchlist database, ordered by `added_at DESC` (newly added first).
     */
    val watchlistSymbols: Flow<Set<String>>

    /**
     * Reactive total count of saved watchlist stocks.
     */
    val watchlistCount: Flow<Int>

    /**
     * Reactive membership flag for a single [symbol].
     */
    fun observeIsInWatchlist(symbol: String): Flow<Boolean>

    /**
     * Loads a 1-based [page] of [pageSize] (`30` by default) watchlist stocks from local Room DB
     * ordered by `added_at DESC` (newest added at index 0), optionally enriched with real-time
     * batch quotes when [refreshLiveQuotes] is `true`.
     */
    suspend fun getWatchlistPage(
        page: Int = 1,
        pageSize: Int = WatchlistStockItem.PAGE_SIZE,
        refreshLiveQuotes: Boolean = true,
    ): AppResult<WatchlistStockPage>

    /**
     * Inserts or bumps a stock to the #1 position (`added_at = now`) in local watchlist DB.
     */
    suspend fun addToWatchlist(
        symbol: String,
        code: String,
        name: String,
        board: StockMarketBoard = StockMarketBoard.SH_MAIN,
        price: Double? = null,
        change: Double? = null,
        changePercent: Double? = null,
    )

    /**
     * Removes [symbol] from local watchlist DB.
     */
    suspend fun removeFromWatchlist(symbol: String)

    /**
     * Toggles watchlist membership for [symbol]. Returns `true` if the stock is now in the
     * watchlist (added at first position), or `false` if it was removed.
     */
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

