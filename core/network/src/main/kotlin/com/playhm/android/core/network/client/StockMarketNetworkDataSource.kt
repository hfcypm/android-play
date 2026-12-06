package com.playhm.android.core.network.client

import com.playhm.android.core.common.dispatcher.Dispatcher
import com.playhm.android.core.common.dispatcher.PlayHmDispatchers
import com.playhm.android.core.common.error.WanError
import com.playhm.android.core.common.error.WanErrorKind
import com.playhm.android.core.model.OrderBookLevel
import com.playhm.android.core.model.StockCandleBar
import com.playhm.android.core.model.StockChartPeriod
import com.playhm.android.core.model.StockIntradayPoint
import com.playhm.android.core.model.StockIntradaySeries
import com.playhm.android.core.model.StockKlineSeries
import com.playhm.android.core.model.StockMarketBoard
import com.playhm.android.core.model.StockQuoteDetail
import com.playhm.android.core.model.StockSearchCandidate
import com.playhm.android.core.network.di.PlainExternalOkHttp
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * Multi-source A-Share Stock Search, Real-Time Order Book Quote, Intraday Trend, and QFQ K-Line
 * network client (zero API key, session-isolated via `@PlainExternalOkHttp`):
 *
 * - **Stock Search**: Tencent `smartbox.gtimg.cn/s3/` (Primary) -> EastMoney `searchapi.eastmoney.com` (Fallback)
 *   + automatic batch quote enrichment (`price`, `change`, `changePercent`).
 * - **Real-Time Quote & 5-Level Order Book**: Tencent `qt.gtimg.cn/q=` (Primary) -> EastMoney `push2.eastmoney.com` (Fallback).
 * - **Intraday 1D / 5D Series**: Tencent `web.ifzq.gtimg.cn/appstock/app/day/query` (Primary) ->
 *   EastMoney `push2his.eastmoney.com/api/qt/stock/trends2/get` (Fallback).
 * - **QFQ Day / Week / Month K-Line**: Tencent `newfqkline/get` across dual mirror hosts (Primary) ->
 *   EastMoney `push2his.eastmoney.com/api/qt/stock/kline/get` (Fallback), with local MA5/MA10/MA20 computation.
 */
@Singleton
class StockMarketNetworkDataSource internal constructor(
    private val httpClient: OkHttpClient,
    private val json: Json,
    private val ioDispatcher: CoroutineDispatcher,
    private val tencentSmartboxBaseUrl: String,
    private val tencentQuoteBaseUrl: String,
    private val tencentIfzqBaseUrls: List<String>,
    private val eastMoneySearchBaseUrl: String,
    private val eastMoneyPushBaseUrl: String,
    private val eastMoneyHisBaseUrl: String,
) {

    @Inject
    constructor(
        @PlainExternalOkHttp plainHttpClient: OkHttpClient,
        json: Json,
        @Dispatcher(PlayHmDispatchers.IO) ioDispatcher: CoroutineDispatcher,
    ) : this(
        httpClient = plainHttpClient.newBuilder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(10_000L, TimeUnit.MILLISECONDS)
            .readTimeout(12_000L, TimeUnit.MILLISECONDS)
            .build(),
        json = json,
        ioDispatcher = ioDispatcher,
        tencentSmartboxBaseUrl = TENCENT_SMARTBOX_BASE_URL,
        tencentQuoteBaseUrl = TENCENT_QUOTE_BASE_URL,
        tencentIfzqBaseUrls = listOf(TENCENT_IFZQ_BASE_URL, TENCENT_PROXY_IFZQ_BASE_URL),
        eastMoneySearchBaseUrl = EAST_MONEY_SEARCH_BASE_URL,
        eastMoneyPushBaseUrl = EAST_MONEY_PUSH_BASE_URL,
        eastMoneyHisBaseUrl = EAST_MONEY_HIS_BASE_URL,
    )

    suspend fun searchStocks(keyword: String): List<StockSearchCandidate> = withContext(ioDispatcher) {
        val cleanQuery = keyword.trim()
        if (cleanQuery.isEmpty()) return@withContext emptyList()

        val candidates = LinkedHashMap<String, StockSearchCandidate>()

        val primaryAttempt = runCatching { searchViaTencentSmartbox(cleanQuery) }
        primaryAttempt.getOrNull()?.forEach { item ->
            candidates.putIfAbsent(item.symbol, item)
        }

        if (candidates.isEmpty()) {
            val fallbackAttempt = runCatching { searchViaEastMoney(cleanQuery) }
            if (fallbackAttempt.isSuccess) {
                fallbackAttempt.getOrThrow().forEach { item ->
                    candidates.putIfAbsent(item.symbol, item)
                }
            } else if (primaryAttempt.isFailure) {
                val inferred = inferDirectCodeCandidate(cleanQuery)
                if (inferred == null) {
                    val cause = fallbackAttempt.exceptionOrNull() ?: primaryAttempt.exceptionOrNull()
                    if (cause is CancellationException) throw cause
                    throw cause ?: WanError(WanErrorKind.NETWORK, message = "股票搜索暂不可用")
                }
            }
        }

        // If user typed a clean 6-digit code or prefixed symbol, ensure direct code verification
        inferDirectCodeCandidate(cleanQuery)?.let { direct ->
            candidates.putIfAbsent(direct.symbol, direct)
        }

        val rawList = candidates.values.take(MAX_SEARCH_RESULTS)
        if (rawList.isEmpty()) return@withContext emptyList()

        // Batch enrich live prices & change % in a single round-trip (best-effort)
        val quotesBySymbol = runCatching {
            fetchBatchQuotes(rawList.map { it.symbol }).associateBy { it.symbol }
        }.getOrDefault(emptyMap())

        rawList.mapNotNull { candidate ->
            val live = quotesBySymbol[candidate.symbol]
            if (live != null) {
                candidate.copy(
                    name = live.name.ifBlank { candidate.name },
                    board = live.board,
                    price = live.price,
                    change = live.change,
                    changePercent = live.changePercent,
                )
            } else if (candidate.name.isBlank()) {
                // Unverified synthetic 6-digit guess that returned no quote -> drop
                null
            } else {
                candidate
            }
        }
    }

    suspend fun fetchBatchQuotes(symbols: List<String>): List<StockQuoteDetail> = withContext(ioDispatcher) {
        val normalized = symbols.mapNotNull(::normalizeSymbol).distinct()
        if (normalized.isEmpty()) return@withContext emptyList()

        val primaryAttempt = runCatching { fetchQuotesViaTencent(normalized) }
        if (primaryAttempt.isSuccess && primaryAttempt.getOrThrow().isNotEmpty()) {
            return@withContext primaryAttempt.getOrThrow()
        }

        val fallbackList = mutableListOf<StockQuoteDetail>()
        var lastError: Throwable? = primaryAttempt.exceptionOrNull()
        for (sym in normalized.take(12)) {
            runCatching { fetchSingleQuoteViaEastMoney(sym) }
                .onSuccess { fallbackList += it }
                .onFailure {
                    if (it is CancellationException) throw it
                    lastError = it
                }
        }
        if (fallbackList.isNotEmpty()) return@withContext fallbackList

        if (lastError is CancellationException) throw lastError as CancellationException
        throw (lastError as? WanError)
            ?: WanError(
                kind = WanErrorKind.NETWORK,
                message = lastError?.message ?: "实时行情获取失败",
                cause = lastError,
            )
    }

    suspend fun fetchStockQuote(symbol: String): StockQuoteDetail = withContext(ioDispatcher) {
        val norm = normalizeSymbol(symbol)
            ?: throw WanError(WanErrorKind.CLIENT, message = "无效的股票代码: $symbol")

        val primaryAttempt = runCatching {
            fetchQuotesViaTencent(listOf(norm)).firstOrNull()
                ?: throw WanError(WanErrorKind.CLIENT, message = "腾讯未返回该标的行情: $norm")
        }
        if (primaryAttempt.isSuccess) return@withContext primaryAttempt.getOrThrow()

        val primaryError = primaryAttempt.exceptionOrNull()
        if (primaryError is CancellationException) throw primaryError

        runCatching { fetchSingleQuoteViaEastMoney(norm) }.getOrElse { fallbackError ->
            if (fallbackError is CancellationException) throw fallbackError
            throw (fallbackError as? WanError)
                ?: WanError(
                    kind = WanErrorKind.NETWORK,
                    message = fallbackError.message ?: primaryError?.message ?: "个股盘口获取失败",
                    cause = fallbackError,
                )
        }
    }

    suspend fun fetchIntradaySeries(symbol: String, days: Int = 1): StockIntradaySeries =
        withContext(ioDispatcher) {
            val norm = normalizeSymbol(symbol)
                ?: throw WanError(WanErrorKind.CLIENT, message = "无效的股票代码: $symbol")
            val targetDays = if (days >= 5) 5 else 1

            var lastError: Throwable? = null
            for (baseUrl in tencentIfzqBaseUrls) {
                val attempt = runCatching {
                    fetchIntradayViaTencentDayQuery(baseUrl, norm, targetDays)
                }
                if (attempt.isSuccess) return@withContext attempt.getOrThrow()
                val err = attempt.exceptionOrNull()
                if (err is CancellationException) throw err
                lastError = err
            }

            runCatching { fetchIntradayViaEastMoney(norm, targetDays) }.getOrElse { fallbackError ->
                if (fallbackError is CancellationException) throw fallbackError
                throw (fallbackError as? WanError)
                    ?: WanError(
                        kind = WanErrorKind.NETWORK,
                        message = fallbackError.message ?: lastError?.message ?: "分时走势获取失败",
                        cause = fallbackError,
                    )
            }
        }

    suspend fun fetchKlineSeries(
        symbol: String,
        period: StockChartPeriod = StockChartPeriod.KLINE_DAY,
        count: Int = 120,
    ): StockKlineSeries = withContext(ioDispatcher) {
        val norm = normalizeSymbol(symbol)
            ?: throw WanError(WanErrorKind.CLIENT, message = "无效的股票代码: $symbol")
        val safeCount = count.coerceIn(30, 320)
        val tencentPeriod = when (period) {
            StockChartPeriod.KLINE_WEEK -> "week"
            StockChartPeriod.KLINE_MONTH -> "month"
            else -> "day"
        }

        var lastError: Throwable? = null
        for (baseUrl in tencentIfzqBaseUrls) {
            val attempt = runCatching {
                fetchKlineViaTencent(baseUrl, norm, period, tencentPeriod, safeCount)
            }
            if (attempt.isSuccess) return@withContext attempt.getOrThrow()
            val err = attempt.exceptionOrNull()
            if (err is CancellationException) throw err
            lastError = err
        }

        runCatching { fetchKlineViaEastMoney(norm, period, safeCount) }.getOrElse { fallbackError ->
            if (fallbackError is CancellationException) throw fallbackError
            throw (fallbackError as? WanError)
                ?: WanError(
                    kind = WanErrorKind.NETWORK,
                    message = fallbackError.message ?: lastError?.message ?: "K线行情获取失败",
                    cause = fallbackError,
                )
        }
    }

    // =========================================================================
    // 1. Search Providers (Tencent Smartbox + EastMoney Suggest)
    // =========================================================================

    private suspend fun searchViaTencentSmartbox(keyword: String): List<StockSearchCandidate> {
        val url = "$tencentSmartboxBaseUrl/s3/".toHttpUrl().newBuilder()
            .addQueryParameter("v", "2")
            .addQueryParameter("t", "all")
            .addQueryParameter("c", "1")
            .addQueryParameter("q", keyword)
            .build()

        val request = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", DESKTOP_UA)
            .header("Referer", "https://gu.qq.com/")
            .build()

        val rawText = executeSmartText(request)
        val inner = extractQuotedPayload(rawText, "v_hint") ?: rawText.trim()
        val unescaped = decodeUnicodeEscapes(inner)
        if (unescaped.isBlank() || unescaped == "N") return emptyList()

        val results = mutableListOf<StockSearchCandidate>()
        for (record in unescaped.split('^')) {
            val parts = record.split('~')
            if (parts.size < 4) continue
            val market = parts[0].trim().lowercase(Locale.ROOT)
            val code = parts[1].trim()
            val name = parts[2].trim()
            val pinyin = parts[3].trim().uppercase(Locale.ROOT)
            val secType = parts.getOrNull(4)?.trim()?.uppercase(Locale.ROOT).orEmpty()

            if (market !in SUPPORTED_MARKETS || code.length != 6 || !code.all(Char::isDigit)) {
                continue
            }
            if (!isSupportedTencentSecType(secType)) continue

            val symbol = "$market$code"
            val board = classifyBoard(market, code, secType)
            results += StockSearchCandidate(
                symbol = symbol,
                code = code,
                name = name,
                pinyin = pinyin,
                board = board,
            )
        }
        return results
    }

    private suspend fun searchViaEastMoney(keyword: String): List<StockSearchCandidate> {
        val url = "$eastMoneySearchBaseUrl/api/suggest/get".toHttpUrl().newBuilder()
            .addQueryParameter("input", keyword)
            .addQueryParameter("type", "14")
            .addQueryParameter("token", EAST_MONEY_SUGGEST_TOKEN)
            .addQueryParameter("count", "20")
            .build()

        val request = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", DESKTOP_UA)
            .header("Referer", "https://quote.eastmoney.com/")
            .build()

        val bodyText = unwrapJsonPayload(executeSmartText(request))
        val root = json.parseToJsonElement(bodyText) as? JsonObject ?: return emptyList()
        val dataArr = (root["QuotationCodeTable"] as? JsonObject)?.get("Data") as? JsonArray
            ?: return emptyList()

        val results = mutableListOf<StockSearchCandidate>()
        for (elem in dataArr) {
            val obj = elem as? JsonObject ?: continue
            val code = obj.str("Code")?.trim().orEmpty()
            val name = obj.str("Name")?.trim().orEmpty()
            val pinyin = obj.str("PinYin")?.trim()?.uppercase(Locale.ROOT).orEmpty()
            val secTypeName = obj.str("SecurityTypeName")?.trim().orEmpty()
            val mktNum = obj.str("MktNum")?.trim().orEmpty()
            val quoteId = obj.str("QuoteID")?.trim().orEmpty()

            if (code.length != 6 || !code.all(Char::isDigit) || name.isBlank()) continue
            val market = resolveEastMoneyMarketPrefix(code, secTypeName, mktNum, quoteId) ?: continue
            val board = classifyBoardFromEastMoney(market, code, secTypeName)
            results += StockSearchCandidate(
                symbol = "$market$code",
                code = code,
                name = name,
                pinyin = pinyin,
                board = board,
            )
        }
        return results
    }

    // =========================================================================
    // 2. Real-Time Quote & 5-Level Order Book (Tencent QT + EastMoney Push2)
    // =========================================================================

    private suspend fun fetchQuotesViaTencent(symbols: List<String>): List<StockQuoteDetail> {
        val joined = symbols.joinToString(",")
        val base = tencentQuoteBaseUrl.trimEnd('/')
        val url = "$base/q=$joined".toHttpUrl()
        val request = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", DESKTOP_UA)
            .header("Referer", "https://gu.qq.com/")
            .build()

        val rawText = executeSmartText(request)
        val quotes = mutableListOf<StockQuoteDetail>()
        for (line in rawText.split(';', '\n')) {
            val trimmed = line.trim()
            if (!trimmed.startsWith("v_") || trimmed.startsWith("v_pv_none_match")) continue
            val eqIdx = trimmed.indexOf('=')
            if (eqIdx <= 2) continue
            val rawSym = trimmed.substring(2, eqIdx).trim().lowercase(Locale.ROOT)
            val payload = trimmed.substring(eqIdx + 1).trim().removeSurrounding("\"")
            val fields = payload.split('~')
            parseTencentQuoteFields(rawSym, fields)?.let { quotes += it }
        }
        return quotes
    }

    internal fun parseTencentQuoteFields(symbol: String, f: List<String>): StockQuoteDetail? {
        if (f.size < 35) return null
        val name = f.getOrNull(1)?.trim().orEmpty()
        val code = f.getOrNull(2)?.trim().orEmpty().ifBlank { symbol.drop(2) }
        val price = f.doubleAt(3) ?: return null
        if (name.isBlank() && price <= 0.0) return null

        val prevClose = f.doubleAt(4) ?: price
        val open = f.doubleAt(5) ?: prevClose
        val volumeHands = f.longAt(6) ?: 0L
        val outerHands = f.longAt(7) ?: 0L
        val innerHands = f.longAt(8) ?: 0L

        val change = f.doubleAt(31) ?: (if (prevClose > 0) price - prevClose else 0.0)
        val changePct = f.doubleAt(32)
            ?: (if (prevClose > 0) ((price - prevClose) / prevClose) * 100.0 else 0.0)
        val high = f.doubleAt(33)?.takeIf { it > 0 } ?: maxOf(price, open)
        val low = f.doubleAt(34)?.takeIf { it > 0 } ?: minOf(price, open)

        val amountWan = f.doubleAt(37) ?: 0.0
        val amountYuan = if (amountWan > 0.0) {
            amountWan * 10_000.0
        } else {
            // Composite slot 35: "price/vol/amountYuan"
            f.getOrNull(35)?.split('/')?.getOrNull(2)?.toDoubleOrNull() ?: 0.0
        }

        val isIndex = isIndexSymbol(symbol, code)
        val board = classifyBoard(symbol.take(2), code, if (isIndex) "ZS" else "")

        val bids = mutableListOf<OrderBookLevel>()
        val asks = mutableListOf<OrderBookLevel>()
        if (!isIndex && f.size >= 29) {
            for (lvl in 1..5) {
                val bidPrice = f.doubleAt(9 + (lvl - 1) * 2) ?: 0.0
                val bidVol = f.longAt(10 + (lvl - 1) * 2) ?: 0L
                if (bidPrice > 0.0 || bidVol > 0L) {
                    bids += OrderBookLevel(level = lvl, price = bidPrice, volumeHands = bidVol)
                }
                val askPrice = f.doubleAt(19 + (lvl - 1) * 2) ?: 0.0
                val askVol = f.longAt(20 + (lvl - 1) * 2) ?: 0L
                if (askPrice > 0.0 || askVol > 0L) {
                    asks += OrderBookLevel(level = lvl, price = askPrice, volumeHands = askVol)
                }
            }
        }

        return StockQuoteDetail(
            symbol = symbol,
            code = code,
            name = name,
            board = board,
            price = price,
            prevClose = prevClose,
            open = open,
            high = high,
            low = low,
            change = change,
            changePercent = changePct,
            volumeHands = volumeHands,
            amountYuan = amountYuan,
            turnoverRate = f.doubleAt(38),
            amplitude = f.doubleAt(43),
            volumeRatio = f.doubleAt(49),
            peTtm = f.doubleAt(39),
            pb = if (isIndex) null else f.doubleAt(46),
            floatMarketCapYi = if (isIndex) null else f.doubleAt(44),
            totalMarketCapYi = if (isIndex) null else f.doubleAt(45),
            limitUp = if (isIndex) null else f.doubleAt(47)?.takeIf { it > 0 },
            limitDown = if (isIndex) null else f.doubleAt(48)?.takeIf { it > 0 },
            outerVolumeHands = outerHands,
            innerVolumeHands = innerHands,
            bidLevels = bids,
            askLevels = asks,
            updateTime = formatTencentQuoteTimestamp(f.getOrNull(30).orEmpty()),
            source = SOURCE_TENCENT,
            isIndex = isIndex,
        )
    }

    private suspend fun fetchSingleQuoteViaEastMoney(symbol: String): StockQuoteDetail {
        val secid = toEastMoneySecId(symbol)
        val url = "$eastMoneyPushBaseUrl/api/qt/stock/get".toHttpUrl().newBuilder()
            .addQueryParameter("secid", secid)
            .addQueryParameter("fltt", "2")
            .addQueryParameter("invt", "2")
            .addQueryParameter("ut", EAST_MONEY_UT_TOKEN)
            .addQueryParameter(
                "fields",
                "f43,f44,f45,f46,f47,f48,f49,f50,f51,f52,f57,f58,f60,f86," +
                    "f116,f117,f161,f162,f167,f168,f169,f170,f171," +
                    "f19,f20,f17,f18,f15,f16,f13,f14,f11,f12," +
                    "f39,f40,f37,f38,f35,f36,f33,f34,f31,f32",
            )
            .build()

        val request = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", DESKTOP_UA)
            .header("Referer", "https://quote.eastmoney.com/")
            .build()

        val bodyText = unwrapJsonPayload(executeSmartText(request))
        val root = json.parseToJsonElement(bodyText) as? JsonObject
            ?: throw WanError(WanErrorKind.PARSE, message = "东方财富盘口 JSON 格式错误")
        val data = root["data"] as? JsonObject
            ?: throw WanError(WanErrorKind.SERVER, message = "东方财富盘口数据为空")

        val code = data.str("f57")?.ifBlank { symbol.drop(2) } ?: symbol.drop(2)
        val name = data.str("f58").orEmpty()
        val prevClose = data.num("f60") ?: 0.0
        val price = data.num("f43") ?: prevClose
        val open = data.num("f46") ?: prevClose
        val high = data.num("f44") ?: maxOf(price, open)
        val low = data.num("f45") ?: minOf(price, open)
        val isIndex = isIndexSymbol(symbol, code)
        val board = classifyBoard(symbol.take(2), code, if (isIndex) "ZS" else "")

        val bidPairs = listOf("f19" to "f20", "f17" to "f18", "f15" to "f16", "f13" to "f14", "f11" to "f12")
        val askPairs = listOf("f39" to "f40", "f37" to "f38", "f35" to "f36", "f33" to "f34", "f31" to "f32")

        val bids = if (isIndex) {
            emptyList()
        } else {
            bidPairs.mapIndexedNotNull { idx, (pKey, vKey) ->
                val p = data.num(pKey) ?: 0.0
                val v = data.num(vKey)?.toLong() ?: 0L
                if (p > 0.0 || v > 0L) OrderBookLevel(idx + 1, p, v) else null
            }
        }
        val asks = if (isIndex) {
            emptyList()
        } else {
            askPairs.mapIndexedNotNull { idx, (pKey, vKey) ->
                val p = data.num(pKey) ?: 0.0
                val v = data.num(vKey)?.toLong() ?: 0L
                if (p > 0.0 || v > 0L) OrderBookLevel(idx + 1, p, v) else null
            }
        }

        val epochSec = data.num("f86")?.toLong() ?: 0L
        val formattedTime = if (epochSec > 0L) {
            Instant.ofEpochSecond(epochSec).atZone(CN_ZONE).format(QUOTE_TIME_FMT)
        } else {
            ""
        }

        return StockQuoteDetail(
            symbol = symbol,
            code = code,
            name = name,
            board = board,
            price = price,
            prevClose = prevClose,
            open = open,
            high = high,
            low = low,
            change = data.num("f169") ?: (price - prevClose),
            changePercent = data.num("f170")
                ?: (if (prevClose > 0) ((price - prevClose) / prevClose) * 100.0 else 0.0),
            volumeHands = data.num("f47")?.toLong() ?: 0L,
            amountYuan = data.num("f48") ?: 0.0,
            turnoverRate = data.num("f168"),
            amplitude = data.num("f171"),
            volumeRatio = data.num("f50"),
            peTtm = data.num("f162"),
            pb = if (isIndex) null else data.num("f167"),
            totalMarketCapYi = if (isIndex) null else data.num("f116")?.let { it / 100_000_000.0 },
            floatMarketCapYi = if (isIndex) null else data.num("f117")?.let { it / 100_000_000.0 },
            limitUp = if (isIndex) null else data.num("f51")?.takeIf { it > 0 },
            limitDown = if (isIndex) null else data.num("f52")?.takeIf { it > 0 },
            outerVolumeHands = data.num("f49")?.toLong() ?: 0L,
            innerVolumeHands = data.num("f161")?.toLong() ?: 0L,
            bidLevels = bids,
            askLevels = asks,
            updateTime = formattedTime,
            source = SOURCE_EAST_MONEY,
            isIndex = isIndex,
        )
    }

    // =========================================================================
    // 3. Intraday 1D / 5D Minute Trend (Tencent day/query + EastMoney trends2)
    // =========================================================================

    private suspend fun fetchIntradayViaTencentDayQuery(
        baseUrl: String,
        symbol: String,
        days: Int,
    ): StockIntradaySeries {
        val url = "$baseUrl/appstock/app/day/query".toHttpUrl().newBuilder()
            .addQueryParameter("code", symbol)
            .build()

        val request = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", DESKTOP_UA)
            .header("Referer", "https://gu.qq.com/")
            .build()

        val bodyText = unwrapJsonPayload(executeSmartText(request))
        val root = json.parseToJsonElement(bodyText) as? JsonObject
            ?: throw WanError(WanErrorKind.PARSE, message = "腾讯分时 JSON 解析失败")
        val symNode = (root["data"] as? JsonObject)?.get(symbol) as? JsonObject
            ?: throw WanError(WanErrorKind.SERVER, message = "腾讯分时未返回标的节点")

        // Extract previous close from embedded `qt` array or top-level `prec`
        val qtQuote = ((symNode["qt"] as? JsonObject)?.get(symbol) as? JsonArray)
            ?.map { (it as? JsonPrimitive)?.contentOrNull.orEmpty() }
        val qtPrevClose = qtQuote?.doubleAt(4)

        val dayEntries = (symNode["data"] as? JsonArray)
            ?.mapNotNull { it as? JsonObject }
            .orEmpty()
        if (dayEntries.isEmpty()) {
            throw WanError(WanErrorKind.SERVER, message = "腾讯分时列表为空")
        }

        // Tencent `day/query` orders newest date first (e.g. [20261204, 20261203, ...]); sort chronologically
        val sortedDays = dayEntries.sortedBy { it.str("date").orEmpty() }
        val selectedDays = sortedDays.takeLast(days.coerceAtLeast(1))
        val anchorPrevClose = selectedDays.firstOrNull()?.num("prec")
            ?: qtPrevClose
            ?: parseFirstMinutePrice(selectedDays.firstOrNull())
            ?: 0.0

        val points = mutableListOf<StockIntradayPoint>()
        val isMultiDay = selectedDays.size > 1
        for (dayObj in selectedDays) {
            val rawDate = dayObj.str("date").orEmpty() // "20261204"
            val shortDate = if (rawDate.length == 8) {
                "${rawDate.substring(4, 6)}-${rawDate.substring(6, 8)}"
            } else {
                rawDate
            }
            val lines = (dayObj["data"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                .orEmpty()

            var prevCumHands = 0L
            var prevCumAmount = 0.0
            var runningPriceWeightedSum = 0.0
            var runningHandsSum = 0L

            for (line in lines) {
                val tokens = line.trim().split(WHITESPACE_REGEX)
                if (tokens.size < 3) continue
                val hhmm = tokens[0]
                val price = tokens[1].toDoubleOrNull() ?: continue
                val cumHands = tokens[2].toDoubleOrNull()?.toLong() ?: 0L
                val cumAmount = tokens.getOrNull(3)?.toDoubleOrNull() ?: 0.0

                val deltaHands = (cumHands - prevCumHands).coerceAtLeast(0L)
                val deltaAmount = (cumAmount - prevCumAmount).coerceAtLeast(0.0)
                prevCumHands = cumHands
                prevCumAmount = cumAmount

                runningHandsSum += deltaHands
                runningPriceWeightedSum += price * deltaHands.coerceAtLeast(1L)

                val vwap = when {
                    cumHands > 0L && cumAmount > 0.0 && !isIndexSymbol(symbol, symbol.drop(2)) -> {
                        val rawVwap = cumAmount / (cumHands * 100.0)
                        if (rawVwap in (price * 0.5)..(price * 1.5)) rawVwap else price
                    }
                    runningHandsSum > 0L -> runningPriceWeightedSum / runningHandsSum.toDouble()
                    else -> price
                }

                val formattedClock = if (hhmm.length == 4) {
                    "${hhmm.substring(0, 2)}:${hhmm.substring(2, 4)}"
                } else {
                    hhmm
                }
                val label = if (isMultiDay && shortDate.isNotBlank()) {
                    "$shortDate $formattedClock"
                } else {
                    formattedClock
                }
                points += StockIntradayPoint(
                    time = label,
                    price = price,
                    avgPrice = vwap,
                    volumeHands = deltaHands,
                    amountYuan = deltaAmount,
                )
            }
        }

        if (points.isEmpty()) {
            throw WanError(WanErrorKind.SERVER, message = "腾讯分时采样点为空")
        }

        return StockIntradaySeries(
            symbol = symbol,
            prevClose = if (anchorPrevClose > 0.0) anchorPrevClose else points.first().price,
            points = points,
            days = days,
            source = SOURCE_TENCENT,
        )
    }

    private fun parseFirstMinutePrice(dayObj: JsonObject?): Double? {
        val first = (dayObj?.get("data") as? JsonArray)
            ?.firstOrNull()
            ?.let { (it as? JsonPrimitive)?.contentOrNull }
            ?: return null
        return first.trim().split(WHITESPACE_REGEX).getOrNull(1)?.toDoubleOrNull()
    }

    private suspend fun fetchIntradayViaEastMoney(symbol: String, days: Int): StockIntradaySeries {
        val secid = toEastMoneySecId(symbol)
        val url = "$eastMoneyHisBaseUrl/api/qt/stock/trends2/get".toHttpUrl().newBuilder()
            .addQueryParameter("secid", secid)
            .addQueryParameter("ndays", days.coerceIn(1, 5).toString())
            .addQueryParameter("iscr", "0")
            .addQueryParameter("fields1", "f1,f2,f3,f4,f5,f6,f7,f8,f9,f10,f11,f12,f13")
            .addQueryParameter("fields2", "f51,f52,f53,f54,f55,f56,f57,f58")
            .addQueryParameter("ut", EAST_MONEY_UT_TOKEN)
            .build()

        val request = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", DESKTOP_UA)
            .header("Referer", "https://quote.eastmoney.com/")
            .build()

        val bodyText = unwrapJsonPayload(executeSmartText(request))
        val root = json.parseToJsonElement(bodyText) as? JsonObject
            ?: throw WanError(WanErrorKind.PARSE, message = "东方财富分时 JSON 格式异常")
        val data = root["data"] as? JsonObject
            ?: throw WanError(WanErrorKind.SERVER, message = "东方财富分时数据为空")
        val preClose = data.num("preClose") ?: 0.0
        val trends = (data["trends"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            .orEmpty()

        val isMultiDay = days > 1
        val points = trends.mapNotNull { row ->
            // "2026-12-04 09:30,open,close,high,low,volume,amount,avgPrice"
            val cols = row.split(',')
            if (cols.size < 8) return@mapNotNull null
            val dt = cols[0].trim()
            val closePrice = cols[2].toDoubleOrNull()?.takeIf { it > 0.0 }
                ?: cols[7].toDoubleOrNull()
                ?: return@mapNotNull null
            val avg = cols[7].toDoubleOrNull()?.takeIf { it > 0.0 } ?: closePrice
            val volHands = cols[5].toDoubleOrNull()?.toLong() ?: 0L
            val amount = cols[6].toDoubleOrNull() ?: 0.0
            val label = if (isMultiDay && dt.length >= 16) {
                dt.substring(5, 16) // "12-04 09:30"
            } else if (dt.length >= 16) {
                dt.substring(11, 16) // "09:30"
            } else {
                dt
            }
            StockIntradayPoint(
                time = label,
                price = closePrice,
                avgPrice = avg,
                volumeHands = volHands,
                amountYuan = amount,
            )
        }

        if (points.isEmpty()) {
            throw WanError(WanErrorKind.SERVER, message = "东方财富分时点为空")
        }

        return StockIntradaySeries(
            symbol = symbol,
            prevClose = if (preClose > 0.0) preClose else points.first().price,
            points = points,
            days = days,
            source = SOURCE_EAST_MONEY,
        )
    }

    // =========================================================================
    // 4. QFQ Day / Week / Month K-Line (Tencent newfqkline + EastMoney kline)
    // =========================================================================

    private suspend fun fetchKlineViaTencent(
        baseUrl: String,
        symbol: String,
        period: StockChartPeriod,
        tencentPeriod: String,
        count: Int,
    ): StockKlineSeries {
        val url = "$baseUrl/appstock/app/newfqkline/get".toHttpUrl().newBuilder()
            .addQueryParameter("param", "$symbol,$tencentPeriod,,,$count,qfq")
            .build()

        val request = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", DESKTOP_UA)
            .header("Referer", "https://gu.qq.com/")
            .build()

        val bodyText = unwrapJsonPayload(executeSmartText(request))
        val root = json.parseToJsonElement(bodyText) as? JsonObject
            ?: throw WanError(WanErrorKind.PARSE, message = "腾讯K线 JSON 解析失败")
        if ((root["code"] as? JsonPrimitive)?.intOrNull?.let { it != 0 } == true) {
            throw WanError(WanErrorKind.SERVER, message = "腾讯K线返回非零状态")
        }

        val symNode = (root["data"] as? JsonObject)?.get(symbol) as? JsonObject
            ?: throw WanError(WanErrorKind.SERVER, message = "腾讯K线未返回标的节点")

        // A-share equities populate `qfqday/qfqweek/qfqmonth`; indices populate `day/week/month`
        val rowsArray = (symNode["qfq$tencentPeriod"] as? JsonArray)
            ?: (symNode[tencentPeriod] as? JsonArray)
            ?: throw WanError(WanErrorKind.SERVER, message = "腾讯K线数组为空")

        val rawBars = mutableListOf<StockCandleBar>()
        var prevClose: Double? = null
        for (elem in rowsArray) {
            val row = elem as? JsonArray ?: continue
            if (row.size < 6) continue
            // Tencent K-line column order: [0]=date, [1]=open, [2]=close, [3]=high, [4]=low, [5]=volume(手)
            val date = (row[0] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val open = (row[1] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() ?: continue
            val close = (row[2] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() ?: continue
            val high = (row[3] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() ?: maxOf(open, close)
            val low = (row[4] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() ?: minOf(open, close)
            val volHands = (row[5] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toLong() ?: 0L
            val pct = prevClose?.takeIf { it > 0.0 }?.let { ((close - it) / it) * 100.0 }
            prevClose = close
            val estAmount = ((open + high + low + close) / 4.0) * volHands * 100.0
            rawBars += StockCandleBar(
                date = date,
                open = open,
                close = close,
                high = high,
                low = low,
                volumeHands = volHands,
                amountYuan = estAmount,
                changePercent = pct,
            )
        }

        if (rawBars.isEmpty()) {
            throw WanError(WanErrorKind.SERVER, message = "腾讯K线有效条数为 0")
        }

        return StockKlineSeries(
            symbol = symbol,
            period = period,
            bars = attachMovingAverages(rawBars),
            source = SOURCE_TENCENT,
        )
    }

    private suspend fun fetchKlineViaEastMoney(
        symbol: String,
        period: StockChartPeriod,
        count: Int,
    ): StockKlineSeries {
        val klt = when (period) {
            StockChartPeriod.KLINE_WEEK -> "102"
            StockChartPeriod.KLINE_MONTH -> "103"
            else -> "101"
        }
        val url = "$eastMoneyHisBaseUrl/api/qt/stock/kline/get".toHttpUrl().newBuilder()
            .addQueryParameter("secid", toEastMoneySecId(symbol))
            .addQueryParameter("klt", klt)
            .addQueryParameter("fqt", "1")
            .addQueryParameter("lmt", count.toString())
            .addQueryParameter("end", "20500101")
            .addQueryParameter("fields1", "f1,f2,f3,f4,f5,f6")
            .addQueryParameter("fields2", "f51,f52,f53,f54,f55,f56,f57,f58,f59,f60,f61")
            .addQueryParameter("ut", EAST_MONEY_KLINE_UT_TOKEN)
            .build()

        val request = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", DESKTOP_UA)
            .header("Referer", "https://quote.eastmoney.com/")
            .build()

        val bodyText = unwrapJsonPayload(executeSmartText(request))
        val root = json.parseToJsonElement(bodyText) as? JsonObject
            ?: throw WanError(WanErrorKind.PARSE, message = "东方财富K线 JSON 格式异常")
        val klines = ((root["data"] as? JsonObject)?.get("klines") as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            .orEmpty()

        val rawBars = klines.mapNotNull { line ->
            // "date,open,close,high,low,volumeHands,amount,amplitude,pct,change,turnover"
            val cols = line.split(',')
            if (cols.size < 6) return@mapNotNull null
            val date = cols[0].trim()
            val open = cols[1].toDoubleOrNull() ?: return@mapNotNull null
            val close = cols[2].toDoubleOrNull() ?: return@mapNotNull null
            val high = cols[3].toDoubleOrNull() ?: maxOf(open, close)
            val low = cols[4].toDoubleOrNull() ?: minOf(open, close)
            val volHands = cols[5].toDoubleOrNull()?.toLong() ?: 0L
            val amount = cols.getOrNull(6)?.toDoubleOrNull() ?: 0.0
            val pct = cols.getOrNull(8)?.toDoubleOrNull()
            val turnover = cols.getOrNull(10)?.toDoubleOrNull()
            StockCandleBar(
                date = date,
                open = open,
                close = close,
                high = high,
                low = low,
                volumeHands = volHands,
                amountYuan = amount,
                changePercent = pct,
                turnoverRate = turnover,
            )
        }

        if (rawBars.isEmpty()) {
            throw WanError(WanErrorKind.SERVER, message = "东方财富K线列表为空")
        }

        return StockKlineSeries(
            symbol = symbol,
            period = period,
            bars = attachMovingAverages(rawBars),
            source = SOURCE_EAST_MONEY,
        )
    }

    internal fun attachMovingAverages(bars: List<StockCandleBar>): List<StockCandleBar> {
        var sum5 = 0.0
        var sum10 = 0.0
        var sum20 = 0.0
        return bars.mapIndexed { idx, bar ->
            sum5 += bar.close
            sum10 += bar.close
            sum20 += bar.close
            if (idx >= 5) sum5 -= bars[idx - 5].close
            if (idx >= 10) sum10 -= bars[idx - 10].close
            if (idx >= 20) sum20 -= bars[idx - 20].close
            bar.copy(
                ma5 = if (idx >= 4) sum5 / 5.0 else null,
                ma10 = if (idx >= 9) sum10 / 10.0 else null,
                ma20 = if (idx >= 19) sum20 / 20.0 else null,
            )
        }
    }

    // =========================================================================
    // Encoding, Symbol Normalization & HTTP Helpers
    // =========================================================================

    private suspend fun executeSmartText(request: Request): String =
        suspendCancellableCoroutine { cont ->
            val call = httpClient.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (!cont.isActive) return
                        cont.resumeWithException(
                            WanError(
                                kind = WanErrorKind.NETWORK,
                                message = e.message ?: "网络连接异常",
                                cause = e,
                            ),
                        )
                    }

                    override fun onResponse(call: Call, response: Response) {
                        response.use { resp ->
                            if (!cont.isActive) return
                            if (!resp.isSuccessful) {
                                cont.resumeWithException(
                                    WanError(
                                        kind = if (resp.code >= 500) WanErrorKind.SERVER else WanErrorKind.CLIENT,
                                        code = resp.code,
                                        message = "HTTP ${resp.code}",
                                    ),
                                )
                                return
                            }
                            val bytes = resp.body?.bytes() ?: ByteArray(0)
                            val contentTypeCharset = resp.body?.contentType()?.charset()
                            cont.resume(decodeSmartBytes(bytes, contentTypeCharset))
                        }
                    }
                },
            )
        }

    internal fun decodeSmartBytes(bytes: ByteArray, declaredCharset: Charset? = null): String {
        if (bytes.isEmpty()) return ""
        if (declaredCharset != null) {
            return String(bytes, declaredCharset)
        }
        // Strict UTF-8 validation first; if invalid byte sequences appear (Tencent GBK/GB18030), fall back cleanly
        val utf8Decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            utf8Decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: Exception) {
            String(bytes, GB18030_CHARSET)
        }
    }

    internal fun decodeUnicodeEscapes(input: String): String {
        if (!input.contains("\\u")) return input
        return UNICODE_ESCAPE_REGEX.replace(input) { match ->
            val codePoint = match.groupValues[1].toIntOrNull(16)
            if (codePoint != null) codePoint.toChar().toString() else match.value
        }
    }

    private fun extractQuotedPayload(raw: String, prefixVar: String): String? {
        val idx = raw.indexOf(prefixVar)
        val searchFrom = if (idx >= 0) idx else 0
        val firstQuote = raw.indexOf('"', searchFrom)
        val lastQuote = raw.lastIndexOf('"')
        return if (firstQuote >= 0 && lastQuote > firstQuote) {
            raw.substring(firstQuote + 1, lastQuote)
        } else {
            null
        }
    }

    private fun unwrapJsonPayload(raw: String): String {
        val trimmed = raw.trim().removeSuffix(";")
        val firstBrace = trimmed.indexOf('{')
        val lastBrace = trimmed.lastIndexOf('}')
        if (firstBrace >= 0 && lastBrace > firstBrace) {
            return trimmed.substring(firstBrace, lastBrace + 1)
        }
        return trimmed
    }

    companion object {
        const val SOURCE_TENCENT = "腾讯行情"
        const val SOURCE_EAST_MONEY = "东方财富"

        val CORE_A_SHARE_INDICES = listOf("sh000001", "sz399001", "sz399006")

        private const val TENCENT_SMARTBOX_BASE_URL = "https://smartbox.gtimg.cn"
        private const val TENCENT_QUOTE_BASE_URL = "https://qt.gtimg.cn"
        private const val TENCENT_IFZQ_BASE_URL = "https://web.ifzq.gtimg.cn"
        private const val TENCENT_PROXY_IFZQ_BASE_URL = "https://proxy.finance.qq.com/ifzqgtimg"
        private const val EAST_MONEY_SEARCH_BASE_URL = "https://searchapi.eastmoney.com"
        private const val EAST_MONEY_PUSH_BASE_URL = "https://push2.eastmoney.com"
        private const val EAST_MONEY_HIS_BASE_URL = "https://push2his.eastmoney.com"

        private const val EAST_MONEY_SUGGEST_TOKEN = "D43BF722C8E33BDC906FB84D85E326E8"
        private const val EAST_MONEY_UT_TOKEN = "f057cbcbce2a86e2866ab8877db1d059"
        private const val EAST_MONEY_KLINE_UT_TOKEN = "fa5fd1943c7b386f172d6893dbfba10b"
        private const val MAX_SEARCH_RESULTS = 25

        private const val DESKTOP_UA =
            "Mozilla/5.0 (Linux; Android 15; PlayHM) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        private val SUPPORTED_MARKETS = setOf("sh", "sz", "bj")
        private val GB18030_CHARSET: Charset = runCatching { Charset.forName("GB18030") }
            .getOrElse { Charset.forName("GBK") }
        private val CN_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")
        private val QUOTE_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
        private val UNICODE_ESCAPE_REGEX = Regex("""\\u([0-9a-fA-F]{4})""")
        private val WHITESPACE_REGEX = Regex("""\s+""")

        fun normalizeSymbol(raw: String): String? {
            val cleaned = raw.trim().lowercase(Locale.ROOT)
                .replace(".", "")
            if (cleaned.length == 8 && cleaned.take(2) in SUPPORTED_MARKETS && cleaned.drop(2).all(Char::isDigit)) {
                return cleaned
            }
            if (cleaned.length == 8 && cleaned.takeLast(2) in SUPPORTED_MARKETS && cleaned.take(6).all(Char::isDigit)) {
                return "${cleaned.takeLast(2)}${cleaned.take(6)}"
            }
            if (cleaned.length == 6 && cleaned.all(Char::isDigit)) {
                val prefix = inferMarketPrefixByCode(cleaned) ?: return null
                return "$prefix$cleaned"
            }
            return null
        }

        private fun inferDirectCodeCandidate(query: String): StockSearchCandidate? {
            val symbol = normalizeSymbol(query) ?: return null
            val market = symbol.take(2)
            val code = symbol.drop(2)
            return StockSearchCandidate(
                symbol = symbol,
                code = code,
                name = "",
                board = classifyBoard(market, code, ""),
            )
        }

        private fun inferMarketPrefixByCode(code: String): String? = when {
            code.startsWith("6") || code.startsWith("5") || code.startsWith("900") -> "sh"
            code.startsWith("0") || code.startsWith("3") || code.startsWith("15") || code.startsWith("16") -> "sz"
            code.startsWith("4") || code.startsWith("8") || code.startsWith("92") -> "bj"
            else -> null
        }

        private fun isSupportedTencentSecType(secType: String): Boolean {
            if (secType.isBlank()) return true
            if (secType.startsWith("GP")) return true // GP-A, GP-A-KCB, GP-A-CYB, GP-B
            if (secType == "ZS" || secType == "ETF" || secType == "LOF") return true
            return false
        }

        private fun classifyBoard(market: String, code: String, secType: String): StockMarketBoard = when {
            secType == "ZS" || isIndexSymbol("$market$code", code) -> StockMarketBoard.INDEX
            secType == "ETF" || (market == "sh" && code.startsWith("5")) || (market == "sz" && code.startsWith("15")) ->
                StockMarketBoard.ETF
            market == "bj" || code.startsWith("8") || code.startsWith("4") || code.startsWith("92") ->
                StockMarketBoard.BJ
            market == "sh" && code.startsWith("68") -> StockMarketBoard.SH_STAR
            market == "sz" && code.startsWith("30") -> StockMarketBoard.SZ_CHINEXT
            market == "sz" -> StockMarketBoard.SZ_MAIN
            else -> StockMarketBoard.SH_MAIN
        }

        private fun classifyBoardFromEastMoney(
            market: String,
            code: String,
            secTypeName: String,
        ): StockMarketBoard = when {
            secTypeName.contains("指数") -> StockMarketBoard.INDEX
            secTypeName.contains("ETF", ignoreCase = true) || secTypeName.contains("基金") -> StockMarketBoard.ETF
            else -> classifyBoard(market, code, "")
        }

        private fun resolveEastMoneyMarketPrefix(
            code: String,
            secTypeName: String,
            mktNum: String,
            quoteId: String,
        ): String? {
            if (secTypeName.contains("美") || secTypeName.contains("港") || secTypeName.contains("英")) {
                return null
            }
            return when {
                secTypeName.contains("沪") || quoteId.startsWith("1.") || mktNum == "1" -> "sh"
                secTypeName.contains("京") || secTypeName.contains("北") -> "bj"
                secTypeName.contains("深") -> "sz"
                quoteId.startsWith("0.") || mktNum == "0" -> {
                    if (code.startsWith("8") || code.startsWith("4") || code.startsWith("92")) "bj" else "sz"
                }
                else -> inferMarketPrefixByCode(code)
            }
        }

        private fun toEastMoneySecId(symbol: String): String {
            val prefix = symbol.take(2).lowercase(Locale.ROOT)
            val code = symbol.drop(2)
            val mkt = if (prefix == "sh") "1" else "0"
            return "$mkt.$code"
        }

        private fun isIndexSymbol(symbol: String, code: String): Boolean {
            val mkt = symbol.take(2).lowercase(Locale.ROOT)
            return (mkt == "sh" && code.startsWith("000")) ||
                (mkt == "sz" && code.startsWith("399")) ||
                (mkt == "bj" && code.startsWith("899"))
        }

        private fun formatTencentQuoteTimestamp(raw: String): String {
            val digits = raw.trim()
            // e.g. "20261204150003"
            return if (digits.length >= 14 && digits.all(Char::isDigit)) {
                "${digits.substring(4, 6)}-${digits.substring(6, 8)} " +
                    "${digits.substring(8, 10)}:${digits.substring(10, 12)}:${digits.substring(12, 14)}"
            } else {
                digits
            }
        }
    }
}

private fun List<String>.doubleAt(index: Int): Double? =
    getOrNull(index)?.trim()?.takeIf { it.isNotEmpty() && it != "-" }?.toDoubleOrNull()

private fun List<String>.longAt(index: Int): Long? =
    getOrNull(index)?.trim()?.takeIf { it.isNotEmpty() && it != "-" }?.toDoubleOrNull()?.toLong()

private fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.num(key: String): Double? {
    val prim = this[key] as? JsonPrimitive ?: return null
    return prim.doubleOrNull ?: prim.contentOrNull?.takeIf { it != "-" }?.toDoubleOrNull()
}
