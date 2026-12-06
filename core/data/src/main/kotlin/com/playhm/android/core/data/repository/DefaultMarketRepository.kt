package com.playhm.android.core.data.repository

import com.playhm.android.core.common.clock.Clock
import com.playhm.android.core.common.error.WanError
import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.common.result.map
import com.playhm.android.core.common.result.runWanCatching
import com.playhm.android.core.data.cache.PublicCacheCoordinator
import com.playhm.android.core.data.market.MarketCapability
import com.playhm.android.core.data.market.MarketSourceRouter
import com.playhm.android.core.data.market.source.EastMoneySource
import com.playhm.android.core.data.market.source.TencentSource
import com.playhm.android.core.database.dao.WatchlistStockDao
import com.playhm.android.core.database.entity.WatchlistStockEntity
import com.playhm.android.core.domain.repository.MarketRepository
import com.playhm.android.core.model.StockChartPeriod
import com.playhm.android.core.model.StockIntradaySeries
import com.playhm.android.core.model.StockKlineSeries
import com.playhm.android.core.model.StockMarketBoard
import com.playhm.android.core.model.StockQuoteDetail
import com.playhm.android.core.model.StockSearchCandidate
import com.playhm.android.core.model.WatchlistStockItem
import com.playhm.android.core.model.WatchlistStockPage
import com.playhm.android.core.model.market.Adjust
import com.playhm.android.core.model.market.BillboardEntry
import com.playhm.android.core.model.market.BlockTradeEntry
import com.playhm.android.core.model.market.BoardSegment
import com.playhm.android.core.model.market.BreadthBucket
import com.playhm.android.core.model.market.CandleSeries
import com.playhm.android.core.model.market.FundFlow
import com.playhm.android.core.model.market.IndexQuote
import com.playhm.android.core.model.market.KPeriod
import com.playhm.android.core.model.market.LimitPools
import com.playhm.android.core.model.market.MarginSeries
import com.playhm.android.core.model.market.MarketBreadth
import com.playhm.android.core.model.market.MarketFormat
import com.playhm.android.core.model.market.MarketModule
import com.playhm.android.core.model.market.MarketSort
import com.playhm.android.core.model.market.MinuteSeries
import com.playhm.android.core.model.market.OrderBook
import com.playhm.android.core.model.market.QuotePage
import com.playhm.android.core.model.market.QuoteRow
import com.playhm.android.core.model.market.QuoteSnapshot
import com.playhm.android.core.model.market.SectorKind
import com.playhm.android.core.model.market.SectorRow
import com.playhm.android.core.model.market.StreakLadder
import com.playhm.android.core.model.market.Tick
import com.playhm.android.core.model.market.TradingCalendar
import com.playhm.android.core.network.client.StockMarketNetworkDataSource
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer

/**
 * 行情仓库实现：**路由（主/备源）+ 分级缓存**。
 *
 * ## TTL 策略（`docs/07-ashare-market-design.md` §6.1）
 *
 * | 数据 | TTL | 理由 |
 * | :--- | :--- | :--- |
 * | 列表 | 10s（盘中）/ 5min（收盘后） | 榜单刷新最频繁；收盘后数据不变 |
 * | 指数快照 | 10s | 同上 |
 * | 分时 | 15s | 一个 tick 级别误差肉眼不可见 |
 * | K 线（日/周/月） | 5min | 日内只有最后一根会变 |
 * | 资金流 | 60s | 上游本身分钟级更新 |
 * | 板块列表 | 30s | —— |
 * | 涨跌分布 / 涨跌停池 | 30s | —— |
 * | 两融 / 龙虎榜 / 大宗 | 10min | T+1 数据 |
 *
 * **五档、逐笔直接不缓存**：1 秒就过期，缓存只会让用户看到错误的盘口。
 */
@Singleton
class DefaultMarketRepository @Inject constructor(
    private val eastMoney: EastMoneySource,
    private val tencent: TencentSource,
    private val router: MarketSourceRouter,
    private val cache: PublicCacheCoordinator,
    /** 自选股本地库（Room）。 */
    private val watchlistStockDao: WatchlistStockDao,
    /** 搜索 + 批量快照（腾讯 smartbox / 东财 searchapi，独立于行情双源路由）。 */
    private val searchSource: StockMarketNetworkDataSource,
    private val clock: Clock,
) : MarketRepository {

    // ── 列表 ──────────────────────────────────────────────────────────────────

    override suspend fun getQuoteList(
        fs: String,
        sort: MarketSort,
        desc: Boolean,
        page: Int,
        pageSize: Int,
        forceRefresh: Boolean,
    ): AppResult<QuotePage> {
        val key = "market:list:$fs:${sort.fid}:${if (desc) 1 else 0}:$page:$pageSize"
        return cache.fetchCached(
            cacheKey = key,
            tag = "market:list",
            ttlMillis = listTtl(),
            forceRefresh = forceRefresh,
            serializer = QuotePage.serializer(),
            networkFetch = {
                route(MarketCapability.QUOTE_LIST, primary = { eastMoney.quoteList(fs, sort, desc, page, pageSize) })
            },
            mapper = { it },
        )
    }

    override suspend fun getIndexQuotes(secIds: List<String>, forceRefresh: Boolean): AppResult<List<IndexQuote>> {
        if (secIds.isEmpty()) return AppResult.Success(emptyList())
        val key = "market:index:${secIds.joinToString("|")}"
        return cache.fetchCached(
            cacheKey = key,
            tag = "market:index",
            ttlMillis = listTtl(),
            forceRefresh = forceRefresh,
            serializer = ListSerializer(IndexQuote.serializer()),
            networkFetch = {
                route(MarketCapability.INDEX_SNAPSHOT, primary = { eastMoney.indexSnapshots(secIds) }) {
                    // 腾讯备源：只覆盖它支持的指数（北证50 不支持 → 那条缺失由 UI 显示占位）
                    tencent.snapshots(secIds.map { it.substringAfter('.') }).map { snapshot ->
                        IndexQuote(
                            secId = secIds.firstOrNull { it.endsWith(".${snapshot.code}") } ?: snapshot.secId,
                            name = snapshot.name,
                            price = snapshot.price,
                            changePct = snapshot.changePct,
                            changeAmount = snapshot.changeAmount,
                            amountYuan = snapshot.amountYuan,
                        )
                    }
                }
            },
            mapper = { it },
        )
    }

    override suspend fun getSnapshot(secId: String, forceRefresh: Boolean): AppResult<QuoteSnapshot> {
        val code = secId.substringAfter('.')
        val cached = cache.fetchCached(
            cacheKey = "market:snapshot:$secId",
            tag = "market:snapshot",
            ttlMillis = SNAPSHOT_TTL_MS,
            forceRefresh = forceRefresh,
            serializer = QuoteSnapshot.serializer(),
            networkFetch = {
                // 板块指数必须走 fltt=1 的取法（价格/涨跌幅是放大 100 倍的整数），
                // 用个股路径会得到 168200 这种假价格。
                val isBoard = isBoardSecId(secId)
                route(
                    MarketCapability.QUOTE_SNAPSHOT,
                    primary = {
                        if (isBoard) eastMoney.sectorSnapshot(secId) else eastMoney.stockSnapshot(secId)
                    },
                ) {
                    // 腾讯快照对北交所是僵尸报价（直接抛错更诚实，别让用户看到 0.00）；
                    // 板块指数腾讯也不支持
                    if (isBoard) throw WanError.parse("腾讯无板块快照") else tencent.snapshot(code)
                }
            },
            mapper = { it },
        )
        return cached.map { snapshot ->
            if (snapshot.limitUp != null && snapshot.limitDown != null) {
                snapshot
            } else if (isBoardSecId(secId)) {
                // 板块指数（90.BKxxxx）没有涨跌停概念，别按股票口径硬算一个假涨停价
                snapshot
            } else {
                // 东财 stock/get 不返回涨跌停价 → 用昨收 + 板块幅度本地算（§4.4）
                val limitPct = limitPctOf(code)
                snapshot.copy(
                    limitUp = snapshot.limitUp
                        ?: MarketFormat.limitPrice(snapshot.prevClose, limitPct, up = true),
                    limitDown = snapshot.limitDown
                        ?: MarketFormat.limitPrice(snapshot.prevClose, limitPct, up = false),
                )
            }
        }
    }

    // ── 盘口 / 逐笔（不缓存）─────────────────────────────────────────────────

    override suspend fun getOrderBook(secId: String): AppResult<OrderBook> =
        // route 返回裸 T（失败时 throw），此处无缓存层，需自己包成 AppResult
        runWanCatching {
            route(MarketCapability.ORDER_BOOK, primary = { eastMoney.orderBook(secId) })
        }

    override suspend fun getTicks(secId: String, limit: Int): AppResult<List<Tick>> {
        val code = secId.substringAfter('.')
        // 逐笔无缓存层，route 返回裸 List<Tick>（失败 throw）→ 自己包 AppResult
        return runWanCatching {
            route(MarketCapability.TICKS, primary = { eastMoney.ticks(secId, limit) }) {
                tencent.ticks(code, limit)
            }
        }
    }

    // ── 图表 ──────────────────────────────────────────────────────────────────

    override suspend fun getMinuteSeries(secId: String, days: Int, forceRefresh: Boolean): AppResult<MinuteSeries> =
        cache.fetchCached(
            cacheKey = "market:minute:$secId:$days",
            tag = "market:minute",
            ttlMillis = MINUTE_TTL_MS,
            forceRefresh = forceRefresh,
            serializer = MinuteSeries.serializer(),
            networkFetch = {
                // 腾讯分时不认板块代码（90.BKxxxx）→ 板块只走东财。
                // 必须显式标注 suspend 函数类型：else 后面是「带花括号的代码块」，
                // 裸 lambda 拿不到预期类型，会被推断成非 suspend 的 () -> X。
                val fallback: (suspend () -> MinuteSeries)? = if (isBoardSecId(secId)) {
                    null
                } else {
                    { tencent.minute(secId.substringAfter('.')) }
                }
                route(MarketCapability.MINUTE, primary = { eastMoney.minuteSeries(secId, days) }, fallback = fallback)
            },
            mapper = { it },
        )

    override suspend fun getCandles(
        secId: String,
        period: KPeriod,
        adjust: Adjust,
        limit: Int,
        forceRefresh: Boolean,
    ): AppResult<CandleSeries> =
        cache.fetchCached(
            cacheKey = "market:kline:$secId:${period.klt}:${adjust.fqt}:$limit",
            tag = "market:kline",
            ttlMillis = if (period.isMinute) KLINE_MINUTE_TTL_MS else KLINE_TTL_MS,
            forceRefresh = forceRefresh,
            serializer = CandleSeries.serializer(),
            networkFetch = {
                // 腾讯 fqkline 对北交所（8x / 92x / 4x）不覆盖 → 这类标的只能走东财
                val code = secId.substringAfter('.')
                // 同 MINUTE：显式 suspend 函数类型，否则 lambda 推断成非 suspend
                val fallback: (suspend () -> CandleSeries)? = if (TencentSource.supports(code)) {
                    { tencent.candles(code, period, adjust, limit) }
                } else {
                    null
                }
                route(MarketCapability.KLINE, primary = { eastMoney.candles(secId, period, adjust, limit) }, fallback = fallback)
            },
            mapper = { it },
        )

    // ── 资金流 / 广度 / 涨停池 ────────────────────────────────────────────────

    override suspend fun getFundFlow(secId: String, forceRefresh: Boolean): AppResult<FundFlow> =
        cache.fetchCached(
            cacheKey = "market:fflow:$secId",
            tag = "market:fflow",
            ttlMillis = FUND_FLOW_TTL_MS,
            forceRefresh = forceRefresh,
            serializer = FundFlow.serializer(),
            networkFetch = { route(MarketCapability.FUND_FLOW, primary = { eastMoney.fundFlow(secId) }) },
            mapper = { it },
        )

    override suspend fun getBreadth(module: MarketModule?, forceRefresh: Boolean): AppResult<MarketBreadth> {
        val key = "market:breadth"
        val result = cache.fetchCached(
            cacheKey = key,
            tag = "market:breadth",
            ttlMillis = BREADTH_TTL_MS,
            forceRefresh = forceRefresh,
            serializer = MarketBreadth.serializer(),
            networkFetch = {
                route(
                    MarketCapability.BREADTH,
                    primary = { eastMoney.breadth() },
                    fallback = { localBreadth(module ?: MarketModule.CSI_ALL) },
                )
            },
            mapper = { it },
        )
        // 涨跌分布接口只给分桶，涨跌停/炸板/连板都在「涨停池」里 → 合并一次。
        // 涨停池自己有缓存（同 TTL），所以这不会带来额外请求。
        return result.map { breadth -> breadth.mergedWith(getLimitPools(forceRefresh = false)) }
    }

    /**
     * 把涨停池统计合并进涨跌分布。
     *
     * `getTopicZDFenBu` 只返回 `fenbu`（涨跌幅分桶），**没有**涨停家数 / 炸板数 / 连板数，
     * 而这三项在 `getTopicZTPool` / `getTopicDTPool` / `getTopicZBPool` 里。
     * 因此 UI 之前显示「涨停 0 家」是取数口径问题，不是渲染问题。
     */
    private fun MarketBreadth.mergedWith(pools: AppResult<LimitPools>): MarketBreadth {
        val data = (pools as? AppResult.Success)?.data ?: return this
        val ladder = StreakLadder.of(data.limitUp)
        return copy(
            limitUpCount = data.limitUp.size,
            limitDownCount = data.limitDown.size,
            brokenLimitCount = data.broken.size,
            maxStreakBoards = ladder.maxBoards,
            maxStreakName = ladder.maxBoardsName,
            // 分桶口径是「全市场」，涨停池也是全市场，两边口径一致，可直接覆盖
            limitLadder = ladder,
        )
    }

    /**
     * 本地聚合兜底：`getTopicZDFenBu` 拿不到/解析失败时，翻个股列表自己算一遍分布。
     *
     * ⚠️ `MarketModule.CSI_ALL.listFs` 是 **null**（沪深京的列表由三页签决定），
     * 所以不能直接用模块的 fs —— 早期实现 `module.listFs ?: CSI_ALL.listFs` 恒为 null，
     * 走到这里必定抛「无可用 fs」，兜底等于没有。现在按 **沪 / 深 / 京** 三段分别翻页。
     *
     * 每段取 [LOCAL_BREADTH_PAGES] 页 × 100 只：全市场约 5400 只，5 页/段基本能覆盖
     * 涨跌幅两端（按涨跌幅降序翻页，两端是分布里最稀疏也最影响观感的部分）。
     * 这不是精确全市场口径，所以结果标记 `local = true`，UI 会加「本地口径」后缀。
     */
    private suspend fun localBreadth(module: MarketModule): MarketBreadth {
        // 涨跌分布本身是「全市场」口径，模块参数只影响分桶上限（limitPct），
        // 所以无论调用方传哪个模块，都聚合沪深京三段。
        val segments = BoardSegment.entries.toList()
        val rows = segments.flatMap { segment ->
            (1..LOCAL_BREADTH_PAGES).flatMap { page ->
                runCatching {
                    eastMoney.quoteList(segment.fs, MarketSort.CHANGE, true, page, 100).rows
                }.getOrDefault(emptyList())
            }
        }
        if (rows.isEmpty()) throw WanError.network("涨跌分布本地聚合无数据")
        return aggregateBreadth(rows, module.limitPct).copy(local = true)
    }

    override suspend fun getLimitPools(forceRefresh: Boolean): AppResult<LimitPools> =
        cache.fetchCached(
            cacheKey = "market:limitpools",
            tag = "market:limitpool",
            ttlMillis = BREADTH_TTL_MS,
            forceRefresh = forceRefresh,
            serializer = LimitPools.serializer(),
            networkFetch = { route(MarketCapability.LIMIT_POOL, primary = { eastMoney.limitPools() }) },
            mapper = { it },
        )

    // ── 板块 ──────────────────────────────────────────────────────────────────

    override suspend fun getSectors(
        kind: SectorKind,
        sort: MarketSort,
        desc: Boolean,
        forceRefresh: Boolean,
    ): AppResult<List<SectorRow>> =
        cache.fetchCached(
            cacheKey = "market:sectors:${kind.name}:${sort.fid}:${if (desc) 1 else 0}",
            tag = "market:sector",
            ttlMillis = SECTOR_TTL_MS,
            forceRefresh = forceRefresh,
            serializer = ListSerializer(SectorRow.serializer()),
            networkFetch = {
                // 腾讯没有板块列表，本接口无备源；路由层会直接返回主源错误
                route(MarketCapability.SECTOR_LIST, primary = { eastMoney.sectors(kind.fs, sort, desc) })
            },
            mapper = { it },
        )

    override suspend fun getSectorConstituents(
        sectorCode: String,
        sort: MarketSort,
        page: Int,
        pageSize: Int,
        forceRefresh: Boolean,
    ): AppResult<QuotePage> =
        cache.fetchCached(
            cacheKey = "market:sector-stocks:$sectorCode:${sort.fid}:$page",
            tag = "market:sector-stocks:$sectorCode",
            ttlMillis = listTtl(),
            forceRefresh = forceRefresh,
            serializer = QuotePage.serializer(),
            networkFetch = {
                route(
                    MarketCapability.SECTOR_DETAIL,
                    primary = { eastMoney.quoteList("b:$sectorCode f:!50", sort, true, page, pageSize) },
                )
            },
            mapper = { it },
        )

    override suspend fun getStockSectors(secId: String, forceRefresh: Boolean): AppResult<List<SectorRow>> =
        cache.fetchCached(
            cacheKey = "market:stock-sectors:$secId",
            tag = "market:stock-sectors",
            ttlMillis = SECTOR_TTL_MS,
            forceRefresh = forceRefresh,
            serializer = ListSerializer(SectorRow.serializer()),
            networkFetch = {
                route(MarketCapability.SECTOR_DETAIL, primary = { eastMoney.stockSectors(secId) })
            },
            mapper = { it },
        )

    // ── 两融 / 龙虎榜 / 大宗 ─────────────────────────────────────────────────

    override suspend fun getMargin(code: String, days: Int, forceRefresh: Boolean): AppResult<MarginSeries> =
        cache.fetchCached(
            cacheKey = "market:margin:$code:$days",
            tag = "market:margin",
            ttlMillis = T1_TTL_MS,
            forceRefresh = forceRefresh,
            serializer = MarginSeries.serializer(),
            networkFetch = { route(MarketCapability.MARGIN, primary = { eastMoney.marginSeries(code, days) }) },
            mapper = { it },
        )

    override suspend fun getBillboard(date: String, forceRefresh: Boolean): AppResult<List<BillboardEntry>> =
        cache.fetchCached(
            cacheKey = "market:billboard:$date",
            tag = "market:billboard",
            ttlMillis = T1_TTL_MS,
            forceRefresh = forceRefresh,
            serializer = ListSerializer(BillboardEntry.serializer()),
            networkFetch = { route(MarketCapability.BILLBOARD, primary = { eastMoney.billboards(date) }) },
            mapper = { it },
        )

    override suspend fun getBlockTrades(code: String?, forceRefresh: Boolean): AppResult<List<BlockTradeEntry>> =
        cache.fetchCached(
            cacheKey = "market:blocktrade:${code ?: "all"}",
            tag = "market:blocktrade",
            ttlMillis = T1_TTL_MS,
            forceRefresh = forceRefresh,
            serializer = ListSerializer(BlockTradeEntry.serializer()),
            networkFetch = { route(MarketCapability.BILLBOARD, primary = { eastMoney.blockTrades(code) }) },
            mapper = { it },
        )

    // ── 工具 ─────────────────────────────────────────────────────────────────

    /** 走路由并剥掉 [SourceCall] 外壳（缓存层只关心值）。 */
    private suspend fun <T> route(
        capability: MarketCapability,
        primary: suspend () -> T,
        fallback: (suspend () -> T)? = null,
    ): T =
        when (val result = router.route(capability, primary, fallback)) {
            is AppResult.Success -> result.data.value
            is AppResult.Error -> throw result.error
        }

    /** 盘中用短 TTL，收盘后用长 TTL（收盘后榜单 5 分钟不变）。 */
    private fun listTtl(): Long = if (isTradingNow()) LIST_TTL_MS else LIST_CLOSED_TTL_MS

    private fun isTradingNow(): Boolean = TradingCalendar.isContinuousTrading()

    /** 涨跌幅上限：科创板/创业板 20、北交所 30、其余 10（ST 特殊，忽略）。 */
    /** 板块指数 `secid`（`90.BK1036` 这类）—— 没有涨跌停限制。 */
    private fun isBoardSecId(secId: String): Boolean =
        secId.startsWith("90.") || secId.substringAfter('.').startsWith("BK")

    private fun limitPctOf(code: String): Int = when {
        code.startsWith("688") || code.startsWith("689") -> 20
        code.startsWith("300") || code.startsWith("301") -> 20
        code.startsWith("8") || code.startsWith("92") || code.startsWith("4") -> 30
        else -> 10
    }


    // ── 搜索 ──────────────────────────────────────────────────────────────────

    override suspend fun searchStocks(keyword: String): AppResult<List<StockSearchCandidate>> =
        runWanCatching { searchSource.searchStocks(keyword) }

    override suspend fun getBatchQuotes(symbols: List<String>): AppResult<List<StockQuoteDetail>> =
        runWanCatching { searchSource.fetchBatchQuotes(symbols) }

    override suspend fun getStockQuote(symbol: String): AppResult<StockQuoteDetail> =
        runWanCatching { searchSource.fetchStockQuote(symbol) }

    override suspend fun getIntradaySeries(symbol: String, days: Int): AppResult<StockIntradaySeries> =
        runWanCatching { searchSource.fetchIntradaySeries(symbol, days) }

    override suspend fun getKlineSeries(
        symbol: String,
        period: StockChartPeriod,
        count: Int,
    ): AppResult<StockKlineSeries> =
        runWanCatching { searchSource.fetchKlineSeries(symbol, period, count) }

    // ── 自选股（本地 Room）────────────────────────────────────────────────────
    //
    // 移植自 main 的 `DefaultStockMarketRepository`，逻辑未改：符号统一小写归一化，
    // 新增的票置顶（`addedAt` 单调递增，避免同一毫秒内两次收藏顺序错乱）。

    override val watchlistSymbols: Flow<Set<String>> =
        watchlistStockDao.observeWatchlistSymbols()
            .map { list -> LinkedHashSet(list) }
            .distinctUntilChanged()

    override val watchlistCount: Flow<Int> =
        watchlistStockDao.observeCount().distinctUntilChanged()

    override fun observeIsInWatchlist(symbol: String): Flow<Boolean> =
        watchlistStockDao.observeIsInWatchlist(normalizeSymbolKey(symbol)).distinctUntilChanged()

    override suspend fun getWatchlistPage(
        page: Int,
        pageSize: Int,
        refreshLiveQuotes: Boolean,
    ): AppResult<WatchlistStockPage> = runWanCatching {
        val safePage = page.coerceAtLeast(1)
        val safeSize = pageSize.coerceIn(1, 100)
        val offset = (safePage - 1) * safeSize
        val totalCount = watchlistStockDao.getCount()
        val entities = watchlistStockDao.getWatchlistPage(limit = safeSize, offset = offset)
        if (entities.isEmpty()) {
            return@runWanCatching WatchlistStockPage(
                items = emptyList(),
                page = safePage,
                pageSize = safeSize,
                totalCount = totalCount,
                hasMore = false,
            )
        }

        val liveQuotesMap = if (refreshLiveQuotes) {
            runCatching {
                searchSource.fetchBatchQuotes(entities.map { it.symbol })
                    .associateBy { it.symbol.lowercase(Locale.ROOT) }
            }.getOrDefault(emptyMap())
        } else {
            emptyMap()
        }

        val enriched = entities.map { entity ->
            val base = entity.asExternalModel()
            val live = liveQuotesMap[entity.symbol.lowercase(Locale.ROOT)]
            if (live != null) {
                watchlistStockDao.updateQuoteSnapshot(
                    symbol = entity.symbol,
                    name = live.name,
                    board = live.board.name,
                    price = live.price,
                    change = live.change,
                    changePercent = live.changePercent,
                )
                base.copy(
                    name = live.name.ifBlank { base.name },
                    board = live.board,
                    price = live.price,
                    change = live.change,
                    changePercent = live.changePercent,
                )
            } else {
                base
            }
        }

        WatchlistStockPage(
            items = enriched,
            page = safePage,
            pageSize = safeSize,
            totalCount = totalCount,
            hasMore = offset + enriched.size < totalCount,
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
        val normSymbol = normalizeSymbolKey(symbol)
        if (normSymbol.isBlank()) return
        val cleanCode = code.trim().ifBlank { normSymbol.drop(2) }
        val existing = watchlistStockDao.getBySymbol(normSymbol)
        watchlistStockDao.upsert(
            WatchlistStockEntity(
                symbol = normSymbol,
                code = cleanCode,
                name = name.trim().ifBlank { existing?.name ?: cleanCode },
                board = board.name,
                lastPrice = price ?: existing?.lastPrice,
                lastChange = change ?: existing?.lastChange,
                lastChangePercent = changePercent ?: existing?.lastChangePercent,
                addedAt = nextMonotonicTimestamp(),
            ),
        )
    }

    override suspend fun removeFromWatchlist(symbol: String) {
        val normSymbol = normalizeSymbolKey(symbol)
        if (normSymbol.isBlank()) return
        watchlistStockDao.deleteBySymbol(normSymbol)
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
        val normSymbol = normalizeSymbolKey(symbol)
        if (normSymbol.isBlank()) return false
        return if (watchlistStockDao.isInWatchlist(normSymbol)) {
            watchlistStockDao.deleteBySymbol(normSymbol)
            false
        } else {
            addToWatchlist(
                symbol = normSymbol,
                code = code,
                name = name,
                board = board,
                price = price,
                change = change,
                changePercent = changePercent,
            )
            true
        }
    }

    @Volatile
    private var lastAssignedTimestamp: Long = 0L

    /** 保证连续两次收藏在同一毫秒内也有严格递增的 `addedAt`，避免排序抖动。 */
    @Synchronized
    private fun nextMonotonicTimestamp(): Long {
        val now = clock.nowMillis()
        val assigned = if (now <= lastAssignedTimestamp) lastAssignedTimestamp + 1L else now
        lastAssignedTimestamp = assigned
        return assigned
    }

    private fun normalizeSymbolKey(raw: String): String = raw.trim().lowercase(Locale.ROOT)

    companion object {
        const val LIST_TTL_MS = 10_000L
        const val LIST_CLOSED_TTL_MS = 5 * 60_000L
        const val SNAPSHOT_TTL_MS = 5_000L
        const val MINUTE_TTL_MS = 15_000L
        const val KLINE_TTL_MS = 5 * 60_000L
        const val KLINE_MINUTE_TTL_MS = 60_000L
        const val FUND_FLOW_TTL_MS = 60_000L
        const val BREADTH_TTL_MS = 30_000L
        const val SECTOR_TTL_MS = 30_000L
        const val T1_TTL_MS = 10 * 60_000L

        /** 本地聚合兜底时每段翻多少页（每页 100 只）。 */
        const val LOCAL_BREADTH_PAGES = 5

        /**
         * 本地聚合涨跌分布（用于单元测试与京市兜底）。
         * [limitPct] 是涨跌停阈值：沪深主板 10 / 创业科创 20 / 北交所 30。
         */
        fun aggregateBreadth(rows: List<QuoteRow>, limitPct: Int): MarketBreadth {
            val priced = rows.filter { it.price != null && it.changePct != null }
            val buckets = (-limitPct..limitPct).map { pct ->
                BreadthBucket(pct, priced.count { row -> row.changePct!!.let { p -> bucketOf(p) == pct } })
            }
            val up = priced.count { (it.changePct ?: 0.0) > 0.0 }
            val down = priced.count { (it.changePct ?: 0.0) < 0.0 }
            val flat = priced.size - up - down
            // 涨停/跌停只认「落在 ±limitPct 这一档」的票。
            //
            // 不能用 `>= limitPct - 0.5` 这种不等式：在 20% 涨停的模块里，
            // 一只涨 30% 的票（理论上不会出现，但脏数据/新股上市首日会有）
            // 会被算成涨停，与画在 20 档的柱子对不上，UI 上就是
            // 「涨停家数 2，但 20 档只有 1 根柱」。
            // 复用 bucketOf 的最近整数桶判定，自带 9.98% → 10 的容差。
            val limitUpCount = priced.count { bucketOf(it.changePct ?: 0.0) == limitPct }
            val limitDownCount = priced.count { bucketOf(it.changePct ?: 0.0) == -limitPct }
            return MarketBreadth(
                buckets = buckets,
                upCount = up,
                downCount = down,
                flatCount = flat,
                limitUpCount = limitUpCount,
                limitDownCount = limitDownCount,
                brokenLimitCount = 0,
                maxStreakBoards = 0,
                maxStreakName = null,
                local = true,
                // 本地聚合只有「涨跌幅」，没有连板数 → 梯队留空，UI 整块隐藏
                limitLadder = StreakLadder(),
            )
        }

        /** 涨跌幅 → 整数桶（四舍五入到最近整数），用于画分布柱。 */
        fun bucketOf(pct: Double): Int = kotlin.math.round(pct).toInt().coerceIn(-30, 30)
    }
}
