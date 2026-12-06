package com.playhm.android.core.data.market.source

import com.playhm.android.core.common.error.WanError
import com.playhm.android.core.data.market.EMFields
import com.playhm.android.core.data.market.MarketJson
import com.playhm.android.core.data.market.MarketRateLimiter
import com.playhm.android.core.data.market.asBool
import com.playhm.android.core.data.market.asDoubleOrNull
import com.playhm.android.core.data.market.asTextOrEmpty
import com.playhm.android.core.data.market.asTextOrNull
import com.playhm.android.core.data.market.long
import com.playhm.android.core.data.market.num
import com.playhm.android.core.data.market.str
import com.playhm.android.core.data.market.text
import com.playhm.android.core.model.market.Adjust
import com.playhm.android.core.model.market.BillboardEntry
import com.playhm.android.core.model.market.BlockTradeEntry
import com.playhm.android.core.model.market.BreadthBucket
import com.playhm.android.core.model.market.CandleSeries
import com.playhm.android.core.model.market.Exchange
import com.playhm.android.core.model.market.FundFlow
import com.playhm.android.core.model.market.IndexQuote
import com.playhm.android.core.model.market.KPeriod
import com.playhm.android.core.model.market.LimitPools
import com.playhm.android.core.model.market.LimitUpItem
import com.playhm.android.core.model.market.MarginDay
import com.playhm.android.core.model.market.MarginSeries
import com.playhm.android.core.model.market.MarketBreadth
import com.playhm.android.core.model.market.MarketSort
import com.playhm.android.core.model.market.MinuteSeries
import com.playhm.android.core.model.market.OrderBook
import com.playhm.android.core.model.market.OrderBookLevel
import com.playhm.android.core.model.market.QuotePage
import com.playhm.android.core.model.market.QuoteRow
import com.playhm.android.core.model.market.QuoteSnapshot
import com.playhm.android.core.model.market.SectorRow
import com.playhm.android.core.model.market.Tick
import com.playhm.android.core.network.client.WanHttpClient
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * 东方财富行情主源。
 *
 * 设计要点（对应 `docs/07-ashare-market-design.md` §1.2）：
 * - 全部走 [WanHttpClient.fetchRaw]（`customBaseUrl` + `enforceUpstreamAllowlist=false`），
 *   因为东财的信封是 `{rc, rt, data}` 而不是 WanAndroid 的 `{errorCode, errorMsg, data}`。
 * - `fltt=2` 拿真小数；**板块 `stock/get` 例外要 `fltt=1` 再 ÷100**（见 [sectorSnapshot]）。
 * - `data: null` 不是错误（空板块/停牌池），返回空集合。
 * - 所有输出都映射成 `:core:model` 的领域模型，UI 层不接触 JSON。
 */
@Singleton
class EastMoneySource @Inject constructor(
    private val http: WanHttpClient,
    private val rateLimiter: MarketRateLimiter,
    private val json: Json,
) {

    // ─────────────────────────────────────────────────────────────────────────
    // 通用请求
    // ─────────────────────────────────────────────────────────────────────────

    private suspend fun getJson(
        host: String,
        path: String,
        referer: String = REFERER_QUOTE,
    ): JsonElement {
        rateLimiter.acquire()
        val raw = http.fetchRaw(
            path = path,
            customBaseUrl = host,
            enforceUpstreamAllowlist = false,
            retriesOverride = 1,
            timeoutMsOverride = REQUEST_TIMEOUT_MS,
            headers = mapOf(
                "Referer" to referer,
                "User-Agent" to UA,
                "Accept" to "*/*",
            ),
        )
        if (!raw.ok) throw WanError.fromStatus(raw.status)
        val trimmed = raw.text.trim()
        if (trimmed.isEmpty()) throw WanError.parse("空响应: ${path.substringBefore('?')}")
        return try {
            json.parseToJsonElement(trimmed)
        } catch (e: Exception) {
            throw WanError.parse("JSON 解析失败: ${trimmed.take(120)}", e)
        }
    }

    private suspend fun getJsonObject(host: String, path: String, referer: String = REFERER_QUOTE): JsonObject = when (val element = getJson(host, path, referer)) {
        is JsonObject -> element
        else -> throw WanError.parse("顶层不是 JSON 对象")
    }

    private fun rcOk(root: JsonObject) {
        val rc = root["rc"].asDoubleOrNull()?.toInt()
        if (rc != null && rc != 0) {
            throw WanError.business(rc, "东财返回 rc=$rc")
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // ① 列表（clist）
    // ─────────────────────────────────────────────────────────────────────────

    suspend fun quoteList(
        fs: String,
        sort: MarketSort,
        desc: Boolean,
        page: Int,
        pageSize: Int = 100,
    ): QuotePage {
        val (fid, po) = sort.withOrder(desc)
        val path = "/api/qt/clist/get?pn=$page&pz=$pageSize&po=$po&np=1&fltt=2&invt=2" +
            "&ut=$UT&fid=$fid&fs=${encodeFs(fs)}&fields=${EMFields.QUOTE_LIST}"
        val root = getJsonObject(HOST_PUSH2, path)
        rcOk(root)
        val data = MarketJson.data(root)
        val total = MarketJson.total(data)
        val rows = MarketJson.diffList(data).map { it.toQuoteRow() }
        return QuotePage(
            rows = rows,
            total = total,
            page = page,
            pageSize = pageSize,
            hasMore = page * pageSize < total && rows.isNotEmpty(),
        )
    }

    suspend fun sectorList(
        fs: String,
        sort: MarketSort = MarketSort.CHANGE,
        desc: Boolean = true,
        page: Int = 1,
        pageSize: Int = 100,
    ): QuotePage = quoteListSectors(fs, sort, desc, page, pageSize)

    private suspend fun quoteListSectors(
        fs: String,
        sort: MarketSort,
        desc: Boolean,
        page: Int,
        pageSize: Int,
    ): QuotePage {
        val (fid, po) = sort.withOrder(desc)
        val path = "/api/qt/clist/get?pn=$page&pz=$pageSize&po=$po&np=1&fltt=2&invt=2" +
            "&ut=$UT&fid=$fid&fs=${encodeFs(fs)}&fields=${EMFields.SECTOR_LIST}"
        val root = getJsonObject(HOST_PUSH2, path)
        rcOk(root)
        val data = MarketJson.data(root)
        val total = MarketJson.total(data)
        val rows = MarketJson.diffList(data).map { obj ->
            // 板块列表复用 QuoteRow（f2/f3/f6 语义相同），额外字段由 sectorRows 提供
            obj.toQuoteRow()
        }
        return QuotePage(rows, total, page, pageSize, page * pageSize < total && rows.isNotEmpty())
    }

    /** 板块列表（领域模型版，带上涨/下跌家数与领涨领跌股）。 */
    suspend fun sectors(
        fs: String,
        sort: MarketSort = MarketSort.CHANGE,
        desc: Boolean = true,
        pageSize: Int = 200,
    ): List<SectorRow> {
        val (fid, po) = sort.withOrder(desc)
        val path = "/api/qt/clist/get?pn=1&pz=$pageSize&po=$po&np=1&fltt=2&invt=2" +
            "&ut=$UT&fid=$fid&fs=${encodeFs(fs)}&fields=${EMFields.SECTOR_LIST}"
        val root = getJsonObject(HOST_PUSH2, path)
        rcOk(root)
        return MarketJson.diffList(MarketJson.data(root)).map { it.toSectorRow() }
    }

    /** 指数批量快照（`ulist.np`，一次拿全 ≤100 个 secid）。 */
    suspend fun indexSnapshots(secIds: List<String>): List<IndexQuote> {
        if (secIds.isEmpty()) return emptyList()
        val path = "/api/qt/ulist.np/get?fltt=2&invt=2&ut=$UT" +
            "&secids=${secIds.joinToString(",")}&fields=${EMFields.INDEX_LIST}"
        val root = getJsonObject(HOST_PUSH2, path)
        rcOk(root)
        return MarketJson.diffList(MarketJson.data(root)).map { obj ->
            val code = obj.text("f12")
            val market = obj.num("f13")?.toInt()
            IndexQuote(
                secId = secIdOf(market, code, secIds),
                name = obj.text("f14"),
                price = obj.num("f2"),
                changePct = obj.num("f3"),
                changeAmount = obj.num("f4"),
                amountYuan = obj.num("f6"),
            )
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // ② 个股 / 板块快照（stock/get）
    // ─────────────────────────────────────────────────────────────────────────

    suspend fun stockSnapshot(secId: String, name: String = ""): QuoteSnapshot {
        val path = "/api/qt/stock/get?secid=$secId&fltt=2&invt=2&ut=$UT" +
            "&fields=${EMFields.STOCK_DETAIL}"
        val root = getJsonObject(HOST_PUSH2, path)
        rcOk(root)
        val data = MarketJson.data(root) ?: throw WanError.parse("stock/get data 为空: $secId")
        return data.toSnapshot(secId, name)
    }

    /**
     * 板块快照。⚠️ 板块的 `stock/get` 用 **`fltt=1`**（整数化），价格/涨跌幅要 ÷100。
     */
    suspend fun sectorSnapshot(secId: String, name: String = ""): QuoteSnapshot {
        val path = "/api/qt/stock/get?secid=$secId&fltt=1&invt=2&ut=$UT" +
            "&fields=${EMFields.STOCK_DETAIL}"
        val root = getJsonObject(HOST_PUSH2, path)
        rcOk(root)
        val data = MarketJson.data(root) ?: throw WanError.parse("sector stock/get data 为空: $secId")
        return data.toSnapshot(secId, name, scale = 0.01)
    }

    /** 五档盘口。 */
    suspend fun orderBook(secId: String): OrderBook {
        val path = "/api/qt/stock/get?secid=$secId&fltt=2&invt=2&ut=$UT&fields=${EMFields.ORDER_BOOK}"
        val root = getJsonObject(HOST_PUSH2, path)
        rcOk(root)
        val data = MarketJson.data(root) ?: return OrderBook()
        return OrderBook(
            asks = listOf(
                OrderBookLevel("卖五", data.num("f31"), data.long("f32")),
                OrderBookLevel("卖四", data.num("f33"), data.long("f34")),
                OrderBookLevel("卖三", data.num("f35"), data.long("f36")),
                OrderBookLevel("卖二", data.num("f37"), data.long("f38")),
                OrderBookLevel("卖一", data.num("f39"), data.long("f40")),
            ).filter { level -> level.price?.let { it > 0.0 } ?: false },
            bids = listOf(
                OrderBookLevel("买一", data.num("f19"), data.long("f20")),
                OrderBookLevel("买二", data.num("f17"), data.long("f18")),
                OrderBookLevel("买三", data.num("f15"), data.long("f16")),
                OrderBookLevel("买四", data.num("f13"), data.long("f14")),
                OrderBookLevel("买五", data.num("f11"), data.long("f12")),
            ).filter { level -> level.price?.let { it > 0.0 } ?: false },
            innerVolumeHand = data.long("f49"),
            outerVolumeHand = data.long("f50"),
        )
    }

    /** 个股资金流（今日四档 + 5/10 日主力）。 */
    suspend fun fundFlow(secId: String): FundFlow {
        val path = "/api/qt/stock/get?secid=$secId&fltt=2&invt=2&ut=$UT" +
            "&fields=f62,f66,f69,f72,f75,f78,f81,f84,f164,f174,f184"
        val root = getJsonObject(HOST_PUSH2, path)
        rcOk(root)
        // 无 data 节点 → 返回全空资金流（所有字段可空，UI 侧按「无数据」展示）
        val data = MarketJson.data(root) ?: return FundFlow(
            mainYuan = null, superLargeYuan = null, largeYuan = null,
            mediumYuan = null, smallYuan = null, mainPct = null,
            superLargePct = null, largePct = null, mediumPct = null, smallPct = null,
        )
        return FundFlow(
            mainYuan = data.num("f62"),
            superLargeYuan = data.num("f66"),
            largeYuan = data.num("f72"),
            mediumYuan = data.num("f78"),
            smallYuan = data.num("f84"),
            mainPct = data.num("f184"),
            superLargePct = data.num("f69"),
            largePct = data.num("f75"),
            mediumPct = data.num("f81"),
            smallPct = data.num("f87"),
            main5dYuan = data.num("f164"),
            main10dYuan = data.num("f174"),
        )
    }

    // ─────────────────────────────────────────────────────────────────────────
    // ③ 分时 / K 线（push2his）
    // ─────────────────────────────────────────────────────────────────────────

    suspend fun minuteSeries(secId: String, days: Int = 1, name: String = ""): MinuteSeries {
        val path = "/api/qt/stock/trends2/get?secid=$secId&ut=$UT&ndays=$days&iscr=0&iscca=0" +
            "&fields1=f1,f2,f3,f4,f5,f6,f7,f8&fields2=f51,f52,f53,f54,f55,f56,f57,f58"
        val root = getJsonObject(HOST_PUSH2_HIS, path)
        rcOk(root)
        val data = MarketJson.data(root) ?: return MinuteSeries(secId, name, null, emptyList(), days)
        val prevClose = data.num("preClose")
        val trends = (data["trends"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { it.asTextOrNull() }
            ?: emptyList()
        val points = trends.mapNotNull { line -> MarketParsers.parseTrendLine(line) }
        return MinuteSeries(secId = secId, name = name.ifBlank { data.text("name") }, prevClose = prevClose, points = points, days = days)
    }

    /** 分时行解析（实现见 [MarketParsers.parseTrendLine]，抽出去便于单测）。 */
    internal fun parseTrendLine(line: String) = MarketParsers.parseTrendLine(line)

    suspend fun candles(
        secId: String,
        period: KPeriod,
        adjust: Adjust,
        limit: Int = 320,
    ): CandleSeries {
        val path = "/api/qt/stock/kline/get?secid=$secId&ut=$UT&klt=${period.klt}&fqt=${adjust.fqt}" +
            "&beg=0&end=20500101&lmt=$limit&fields1=f1,f2,f3,f4,f5,f6&fields2=f51,f52,f53,f54,f55,f56,f57,f58,f59,f60,f61&_=1"
        val root = getJsonObject(HOST_PUSH2_HIS, path)
        rcOk(root)
        val data = MarketJson.data(root) ?: return CandleSeries(secId, period, adjust, emptyList())
        val klines = (data["klines"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { it.asTextOrNull() }
            ?: emptyList()
        val candles = klines.mapNotNull { MarketParsers.parseKlineLine(it) }
        return CandleSeries(secId = secId, period = period, adjust = adjust, candles = candles)
    }

    /** K 线行解析（实现见 [MarketParsers.parseKlineLine]）。 */
    internal fun parseKlineLine(line: String) = MarketParsers.parseKlineLine(line)

    // ─────────────────────────────────────────────────────────────────────────
    // ④ 逐笔（details/get，非 SSE）
    // ─────────────────────────────────────────────────────────────────────────

    suspend fun ticks(secId: String, limit: Int = 60): List<Tick> {
        val path = "/api/qt/stock/details/get?secid=$secId&ut=$UT&pos=0&iscca=0&fields1=f4&fields2=f51,f52,f53,f54,f55"
        val root = getJsonObject(HOST_PUSH2, path)
        rcOk(root)
        val data = MarketJson.data(root) ?: return emptyList()
        val details = (data["details"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { it.asTextOrNull() }
            ?: emptyList()
        return details.take(limit).mapNotNull { MarketParsers.parseDetailLine(it) }
    }

    /** 逐笔行解析（实现见 [MarketParsers.parseDetailLine]）。 */
    internal fun parseDetailLine(line: String) = MarketParsers.parseDetailLine(line)

    // ─────────────────────────────────────────────────────────────────────────
    // ⑤ 涨跌分布 / 涨停池（push2ex）
    // ─────────────────────────────────────────────────────────────────────────

    suspend fun breadth(): MarketBreadth {
        val path = "/getTopicZDFenBu?ut=$UT&dpt=wz.ztzt&_=1"
        val root = getJsonObject(HOST_PUSH2EX, path, referer = REFERER_ZT)
        val data = root["data"] as? JsonObject ?: throw WanError.parse("涨跌分布 data 为空")
        // fenbu 是 {"-11": 12, "-10": 48, ...}（键为涨跌幅整数）
        val fenbu = data["fenbu"] as? JsonObject
        val buckets = fenbu?.entries
            ?.mapNotNull { entry ->
                val pct = entry.key.toIntOrNull() ?: return@mapNotNull null
                val count = entry.value.asDoubleOrNull()?.toInt() ?: return@mapNotNull null
                BreadthBucket(pct, count)
            }
            ?.sortedBy { it.pct }
            ?: emptyList()
        val up = buckets.filter { it.pct > 0 }.sumOf { it.count }
        val down = buckets.filter { it.pct < 0 }.sumOf { it.count }
        val flat = buckets.firstOrNull { it.pct == 0 }?.count ?: 0
        return MarketBreadth(
            buckets = buckets,
            upCount = up,
            downCount = down,
            flatCount = flat,
            // 涨跌停数 / 炸板数 / 连板梯队都不在 getTopicZDFenBu 里（它只给分桶），
            // 由仓库层用涨停池补齐 —— 见 DefaultMarketRepository.getBreadth。
            limitUpCount = 0,
            limitDownCount = 0,
            brokenLimitCount = 0,
            maxStreakBoards = 0,
            maxStreakName = null,
        )
    }

    suspend fun limitPools(): LimitPools {
        val up = fetchPool("getTopicZTPool", HOST_PUSH2EX)
        val down = fetchPool("getTopicDTPool", HOST_PUSH2EX)
        val broken = fetchPool("getTopicZBPool", HOST_PUSH2EX)
        return LimitPools(limitUp = up, limitDown = down, broken = broken)
    }

    private suspend fun fetchPool(endpoint: String, host: String): List<LimitUpItem> {
        val path = "/$endpoint?ut=$UT&dpt=wz.ztzt&Pageindex=0&pagesize=10000&sort=fbt%3Aasc&_=1"
        return try {
            val root = getJsonObject(host, path, referer = REFERER_ZT)
            val data = root["data"] as? JsonObject ?: return emptyList()
            val pool = data["pool"] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
            pool.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                LimitUpItem(
                    code = obj.text("c"),
                    name = obj.text("n"),
                    price = obj.num("p")?.let { if (it > 1000) it / 1000.0 else it },
                    changePct = obj.num("zdp"),
                    streak = obj.num("lbc")?.toInt() ?: 1,
                    industry = obj.str("hybk"),
                    firstLimitTime = obj.long("fbt")?.let { millis ->
                        java.time.format.DateTimeFormatter.ofPattern("HH:mm")
                            .withZone(java.time.ZoneId.of("Asia/Shanghai"))
                            .format(java.time.Instant.ofEpochMilli(millis))
                    },
                    breakCount = obj.num("zbc")?.toInt() ?: 0,
                )
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            emptyList()
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // ⑥ 两融 / 龙虎榜 / 大宗（datacenter-web）
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * 个股所属板块（行业 / 概念 / 地域）。
     *
     * 东财没有「给一个 secid 返回其所有板块」的 push2 接口，走 datacenter 的
     * `RPT_F10_CORETHEME_BOARDTYPE`（F10 核心题材-所属板块）。返回体与两融一样是
     * datacenter 信封，`result.data` 里每行含 `BOARD_NAME` / `BOARD_CODE` / `BOARD_TYPE`。
     *
     * 这是**辅助信息**：接口失败时上层应静默降级（chips 不显示），不影响详情页主流程。
     */
    suspend fun stockSectors(secId: String): List<SectorRow> {
        val code = secId.substringAfter('.')
        val filter = java.net.URLEncoder.encode("(SECUCODE=\"$code.${exchangeSuffixOf(code)}\")", "UTF-8")
        val path = "/api/data/v1/get?reportName=RPT_F10_CORETHEME_BOARDTYPE&columns=ALL&source=WEB" +
            "&client=WEB&filter=$filter&pageNumber=1&pageSize=50"
        val root = getJsonObject(HOST_DATACENTER, path, referer = REFERER_DATACENTER)
        val result = root["result"] as? JsonObject ?: return emptyList()
        val list = result["data"] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
        return list.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val boardCode = obj.text("BOARD_CODE")
            val boardName = obj.text("BOARD_NAME")
            if (boardCode.isBlank() || boardName.isBlank()) return@mapNotNull null
            SectorRow(
                // F10 板块码是 BKxxxx，push2 里统一是 90.BKxxxx
                secId = "90.$boardCode",
                code = boardCode,
                name = boardName,
                changePct = null,
                amountYuan = null,
                upCount = null,
                downCount = null,
                leaderName = null,
                leaderChangePct = null,
                fundFlowYuan = null,
                turnoverPct = null,
            )
        }
    }

    /** secid 的交易所后缀（datacenter 的 SECUCODE 需要 `600519.SH` 这种形式）。 */
    private fun exchangeSuffixOf(code: String): String = when {
        code.startsWith("6") -> "SH"
        code.startsWith("0") || code.startsWith("3") -> "SZ"
        code.startsWith("8") || code.startsWith("4") || code.startsWith("92") -> "BJ"
        else -> "SH"
    }

    suspend fun marginSeries(code: String, days: Int = 60): MarginSeries {
        val filter = java.net.URLEncoder.encode("(SCODE=\"$code\")", "UTF-8")
        val path = "/api/data/v1/get?reportName=RPTA_WEB_RZRQ_GGMX&columns=ALL&source=WEB" +
            "&client=WEB&filter=$filter&sortColumns=DATE&sortTypes=-1&pageNumber=1&pageSize=$days"
        val root = getJsonObject(HOST_DATACENTER, path, referer = REFERER_DATACENTER)
        // datacenter 信封：{version, result: {data: [...], pages, count, success}, success, message, code}
        val result = root["result"] as? JsonObject
        if (root["success"].asBool().not() && result == null) {
            throw WanError.parse("两融返回异常: ${root["message"].asTextOrEmpty()}")
        }
        val list = result?.get("data") as? kotlinx.serialization.json.JsonArray ?: return MarginSeries(code, emptyList())
        val rows = list.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            MarginDay(
                date = obj.text("DATE").take(10),
                financingBalanceYuan = obj.num("RZYE"),
                financingBuyYuan = obj.num("RZMRE"),
                financingRepayYuan = obj.num("RZCHE"),
                securitiesBalanceYuan = obj.num("RQYE"),
                totalBalanceYuan = obj.num("RZRQYE"),
            )
        }
        return MarginSeries(code = code, days = rows)
    }

    suspend fun billboards(date: String): List<BillboardEntry> {
        val filter = java.net.URLEncoder.encode("(TRADE_DATE='$date')", "UTF-8")
        val path = "/api/data/v1/get?reportName=RPT_DAILYBILLBOARD_DETAILSNEW&columns=ALL&source=WEB" +
            "&client=WEB&filter=$filter&sortColumns=BILLBOARD_NET_AMT&sortTypes=-1&pageNumber=1&pageSize=80"
        val root = getJsonObject(HOST_DATACENTER, path, referer = REFERER_DATACENTER)
        val list = ((root["result"] as? JsonObject)?.get("data") as? kotlinx.serialization.json.JsonArray)
            ?: return emptyList()
        return list.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            BillboardEntry(
                code = obj.text("SECURITY_CODE"),
                name = obj.text("SECURITY_NAME_ABBR"),
                date = obj.text("TRADE_DATE").take(10),
                closePrice = obj.num("CLOSE_PRICE"),
                changePct = obj.num("CHANGE_RATE"),
                netBuyYuan = obj.num("BILLBOARD_NET_AMT"),
                buyAmountYuan = obj.num("BILLBOARD_BUY_AMT"),
                sellAmountYuan = obj.num("BILLBOARD_SELL_AMT"),
                dealAmountYuan = obj.num("BILLBOARD_DEAL_AMT"),
                reason = obj.str("EXPLANATION"),
            )
        }
    }

    suspend fun blockTrades(code: String? = null, days: Int = 30): List<BlockTradeEntry> {
        val filter = if (code.isNullOrBlank()) {
            java.net.URLEncoder.encode("(SECURITY_TYPE_WEB=1)", "UTF-8")
        } else {
            java.net.URLEncoder.encode("(SECURITY_CODE=\"$code\")", "UTF-8")
        }
        val path = "/api/data/v1/get?reportName=RPT_DATA_BLOCKTRADE&columns=ALL&source=WEB" +
            "&client=WEB&filter=$filter&sortColumns=TRADE_DATE&sortTypes=-1&pageNumber=1&pageSize=$days"
        val root = getJsonObject(HOST_DATACENTER, path, referer = REFERER_DATACENTER)
        val list = ((root["result"] as? JsonObject)?.get("data") as? kotlinx.serialization.json.JsonArray)
            ?: return emptyList()
        return list.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            BlockTradeEntry(
                code = obj.text("SECURITY_CODE"),
                name = obj.text("SECURITY_NAME_ABBR"),
                date = obj.text("TRADE_DATE").take(10),
                dealPrice = obj.num("DEAL_PRICE"),
                premiumPct = obj.num("PREMIUM_RATIO"),
                volumeHand = obj.num("DEAL_VOLUME")?.toLong(),
                amountYuan = obj.num("DEAL_AMT"),
            )
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 映射
    // ─────────────────────────────────────────────────────────────────────────

    private fun JsonObject.toQuoteRow(): QuoteRow {
        val code = text("f12")
        val market = num("f13")?.toInt()
        val name = text("f14")
        return QuoteRow(
            secId = secIdOf(market, code),
            code = code,
            name = name,
            price = num("f2"),
            changePct = num("f3"),
            changeAmount = num("f4"),
            amountYuan = num("f6"),
            turnoverPct = num("f8"),
            volumeRatio = num("f10"),
            amplitudePct = num("f7"),
            fundFlowYuan = num("f62"),
            limitUp = null,
            limitDown = null,
            tags = tagsOf(name),
        )
    }

    private fun tagsOf(name: String): List<String> = buildList {
        if (name.contains("ST") || name.startsWith("*")) add("ST")
        if (name.contains("N") && name.length <= 4) add("次新")
    }

    private fun JsonObject.toSectorRow(): SectorRow {
        val code = text("f12")
        return SectorRow(
            secId = "90.$code",
            code = code,
            name = text("f14"),
            changePct = num("f3"),
            amountYuan = num("f6"),
            upCount = num("f104")?.toInt(),
            downCount = num("f105")?.toInt(),
            leaderName = str("f128"),
            leaderChangePct = num("f136"),
            fundFlowYuan = num("f62"),
            turnoverPct = num("f8"),
            laggardName = str("f207"),
            laggardChangePct = num("f222"),
        )
    }

    /**
     * 个股 / 板块快照。板块用 `fltt=1` → [scale] = 0.01（价格类字段要 ÷100，量额不缩放）。
     * 解析实现见 [MarketParsers.parseEmSnapshot]。
     */
    private fun JsonObject.toSnapshot(secId: String, fallbackName: String, scale: Double = 1.0): QuoteSnapshot =
        MarketParsers.parseEmSnapshot(this, secId, fallbackName, scale)

    /** `ulist` 的返回里没有 secid，用「市场号 + 代码」反查时保留请求前缀（北交所是 0.x 而不是 1.x）。 */
    private fun secIdOf(market: Int?, code: String, requested: List<String> = emptyList()): String {
        requested.firstOrNull { it.endsWith(".$code") }?.let { return it }
        val prefix = market ?: (if (code.startsWith("6")) 1 else 0)
        return "$prefix.$code"
    }

    /** `fs` 里的空格/`:`/`!` 都要 URL 编码，否则东财会当成空条件返回全市场。 */
    internal fun encodeFs(fs: String): String = MarketParsers.encodeFs(fs)

    companion object {
        const val HOST_PUSH2 = "https://push2.eastmoney.com"
        const val HOST_PUSH2_HIS = "https://push2his.eastmoney.com"
        const val HOST_PUSH2EX = "https://push2ex.eastmoney.com"
        const val HOST_DATACENTER = "https://datacenter-web.eastmoney.com"
        const val HOST_SEARCH = "https://searchapi.eastmoney.com"

        /** 东财公开 token（所有网页端都用它，不是账号凭据） */
        const val UT = "fa5fd1943c7b386f172d6893dbfba10b"
        const val REFERER_QUOTE = "https://quote.eastmoney.com/"
        const val REFERER_ZT = "https://quote.eastmoney.com/ztb/detail"
        const val REFERER_DATACENTER = "https://data.eastmoney.com/"
        const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/120.0.0.0 Mobile Safari/537.36"
        const val REQUEST_TIMEOUT_MS = 8_000L

        fun secIdOf(code: String): String = "${Exchange.marketPrefixOf(code)}.$code"
        fun sectorSecId(code: String): String = "90.$code"
    }
}
