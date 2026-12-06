package com.playhm.android.core.data.market.source

import com.playhm.android.core.common.error.WanError
import com.playhm.android.core.data.market.MarketRateLimiter
import com.playhm.android.core.data.market.asTextOrNull
import com.playhm.android.core.model.market.Adjust
import com.playhm.android.core.model.market.CandleSeries
import com.playhm.android.core.model.market.KPeriod
import com.playhm.android.core.model.market.MinuteSeries
import com.playhm.android.core.model.market.QuoteSnapshot
import com.playhm.android.core.model.market.Tick
import com.playhm.android.core.model.market.TickSide
import com.playhm.android.core.network.client.WanHttpClient
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 腾讯行情**备源**（`docs/07-ashare-market-design.md` §1.6）。
 *
 * 这个源有三个坑，代码里逐个处理：
 * 1. `qt.gtimg.cn` 返回 **GBK 编码的 `v_sh600519="1~贵州茅台~..."`** 文本，不是 JSON
 *    → [WanHttpClient.fetchRaw] 传 `charset = Charset.forName("GBK")`，再手写切分。
 * 2. 一次最多 **60 个代码**（超过会被截断）→ 调用方负责分批。
 * 3. **北交所不支持**：`bj` 前缀会返回僵尸报价（价格恒为 0 或昨收）
 *    → [supports] 明确拒绝 `8x / 92x / 4x` 代码，路由层据此不给北交所配备源。
 */
@Singleton
class TencentSource @Inject constructor(
    private val http: WanHttpClient,
    private val rateLimiter: MarketRateLimiter,
    private val json: Json,
) {

    // ─────────────────────────────────────────────────────────────────────────
    // 快照（qt.gtimg.cn，GBK 文本）
    // ─────────────────────────────────────────────────────────────────────────

    /** 单只快照。 */
    suspend fun snapshot(code: String, name: String = ""): QuoteSnapshot {
        if (!supports(code)) {
            throw WanError.parse("腾讯行情不支持北交所代码 $code")
        }
        val list = snapshots(listOf(code))
        return list.firstOrNull() ?: throw WanError.parse("腾讯未返回行情: $code")
    }

    /** 批量快照（≤ 60 个代码，超出自动分批）。 */
    suspend fun snapshots(codes: List<String>): List<QuoteSnapshot> {
        val valid = codes.filter { supports(it) }
        if (valid.isEmpty()) return emptyList()
        return valid.chunked(MAX_CODES_PER_REQUEST).flatMap { chunk ->
            val query = chunk.joinToString(",") { toTxCode(it) }
            val raw = fetchTencent("/q=$query")
            parseSnapshotPayload(raw)
        }
    }

    /** 腾讯 `qt.gtimg.cn` 文本 → 快照（实现见 [MarketParsers.parseTencentSnapshots]）。 */
    internal fun parseSnapshotPayload(payload: String): List<QuoteSnapshot> =
        MarketParsers.parseTencentSnapshots(payload)

    // ─────────────────────────────────────────────────────────────────────────
    // 分时 / K 线（ifzq.gtimg.cn JSON）
    // ─────────────────────────────────────────────────────────────────────────

    /** 当日分时。`data.<code>.data.data` 是 `"09:30 58.20 1234 58.21"` 这样的字符串数组。 */
    suspend fun minute(code: String, name: String = ""): MinuteSeries {
        if (!supports(code)) throw WanError.parse("腾讯分时不含北交所 $code")
        val tx = toTxCode(code)
        val path = "/appstock/app/minute/query?code=$tx"
        val root = fetchJson(TX_MINUTE_HOST, path)
        val dataRoot = (root["data"] as? JsonObject)?.get(tx) as? JsonObject
            ?: throw WanError.parse("腾讯分时 data 为空: $code")
        val inner = dataRoot["data"] as? JsonObject
        val lines = (inner?.get("data") as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNullSafe() }
            ?: emptyList()
        val prevClose = dataRoot["prec"].asTextOrNull()?.toDoubleOrNull()
            ?: inner?.get("prec").asTextOrNull()?.toDoubleOrNull()
        val points = lines.mapNotNull { line -> MarketParsers.parseTencentMinuteLine(line) }
        return MinuteSeries(secId = EastMoneySource.secIdOf(code), name = name.ifBlank { code }, prevClose = prevClose, points = points)
    }

    /** K 线（`fqkline/get`）。`data.<code>.qfqday|day|qfqweek|week|qfqmonth|month`。 */
    suspend fun candles(code: String, period: KPeriod, adjust: Adjust, limit: Int = 320): CandleSeries {
        if (!supports(code)) throw WanError.parse("腾讯 K 线不含北交所 $code")
        if (period.isMinute) throw WanError.parse("腾讯备源不提供分钟 K（$period）")
        val tx = toTxCode(code)
        val kind = when (period) {
            KPeriod.WEEK -> "week"
            KPeriod.MONTH -> "month"
            else -> "day"
        }
        // 不复权走 kline、复权走 fqkline；返回的数组 key 带 qfq/hfq 前缀
        val axis = when (adjust) {
            Adjust.PRE -> "qfq"
            Adjust.POST -> "hfq"
            Adjust.NONE -> ""
        }
        val key = if (axis.isEmpty()) kind else "$axis$kind"
        val path = "/appstock/app/${if (axis.isEmpty()) "kline" else "fqkline"}/get?param=" +
            "$tx,$kind,,,$limit,$axis"
        // 实际兼容两种返回：data.<code>.<key> 或 data.<code>.<kind>（不复权时）
        val root = fetchJson(TX_KLINE_HOST, path)
        val codeData = (root["data"] as? JsonObject)?.get(tx) as? JsonObject
        val array = (codeData?.get(key) ?: codeData?.get(kind)) as? JsonArray ?: return CandleSeries(
            EastMoneySource.secIdOf(code), period, adjust, emptyList(),
        )
        val candles = array.mapNotNull { element ->
            val row = element as? JsonArray ?: return@mapNotNull null
            MarketParsers.parseTencentKlineRow(row.mapNotNull { it.jsonPrimitive.contentOrNullSafe() })
        }
        return CandleSeries(EastMoneySource.secIdOf(code), period, adjust, candles)
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 逐笔（getMingxiV2，备源）
    // ─────────────────────────────────────────────────────────────────────────

    suspend fun ticks(code: String, limit: Int = 60): List<Tick> {
        if (!supports(code)) throw WanError.parse("腾讯逐笔不含北交所 $code")
        val tx = toTxCode(code)
        val path = "/appstock/app/getMingxiV2/get?code=$tx&limit=$limit"
        val root = fetchJson(TX_MINUTE_HOST, path)
        val list = (root["data"] as? JsonObject)?.get("data") as? JsonArray ?: return emptyList()
        return list.mapNotNull { element ->
            val row = element as? JsonArray ?: return@mapNotNull null
            val v = row.mapNotNull { it.jsonPrimitive.contentOrNullSafe() }
            if (v.size < 4) return@mapNotNull null
            val price = v[1].toDoubleOrNull() ?: return@mapNotNull null
            val volume = v[2].toDoubleOrNull()?.toLong() ?: 0L
            val side = when {
                v.getOrNull(3).orEmpty().contains("买") -> TickSide.BUY
                v.getOrNull(3).orEmpty().contains("卖") -> TickSide.SELL
                else -> TickSide.NEUTRAL
            }
            Tick(time = v[0].takeLast(8), price = price, volumeHand = volume, side = side, amountYuan = price * volume * 100.0)
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 底层
    // ─────────────────────────────────────────────────────────────────────────

    private suspend fun fetchTencent(pathAndQuery: String): String {
        rateLimiter.acquire()
        val raw = http.fetchRaw(
            path = pathAndQuery,
            customBaseUrl = TX_QUOTE_HOST,
            enforceUpstreamAllowlist = false,
            retriesOverride = 1,
            timeoutMsOverride = 6_000L,
            headers = mapOf(
                "Referer" to "https://gu.qq.com/",
                "User-Agent" to EastMoneySource.UA,
            ),
            charset = java.nio.charset.Charset.forName("GBK"),
        )
        if (!raw.ok) throw WanError.fromStatus(raw.status)
        return raw.text
    }

    private suspend fun fetchJson(host: String, pathAndQuery: String): JsonObject {
        rateLimiter.acquire()
        val raw = http.fetchRaw(
            path = pathAndQuery,
            customBaseUrl = host,
            enforceUpstreamAllowlist = false,
            retriesOverride = 1,
            timeoutMsOverride = 6_000L,
            headers = mapOf(
                "Referer" to "https://gu.qq.com/",
                "User-Agent" to EastMoneySource.UA,
            ),
        )
        if (!raw.ok) throw WanError.fromStatus(raw.status)
        val text = raw.text.trim()
        if (!text.startsWith("{")) throw WanError.parse("腾讯返回非 JSON: ${text.take(80)}")
        return json.parseToJsonElement(text) as? JsonObject ?: throw WanError.parse("腾讯 JSON 非对象")
    }

    companion object {
        const val TX_QUOTE_HOST = "https://qt.gtimg.cn"
        const val TX_MINUTE_HOST = "https://web.ifzq.gtimg.cn"
        const val TX_KLINE_HOST = "https://web.ifzq.gtimg.cn"
        const val MAX_CODES_PER_REQUEST = 60

        /** 北交所（8x / 92x / 4x）腾讯不覆盖，必须只走东财。 */
        /**
         * 腾讯行情覆盖范围。
         *
         * 不支持：
         * - 北交所 `8x / 92x / 4x`（K 线不覆盖，`qt.gtimg.cn` 还会返回僵尸报价）；
         * - 板块指数 `BKxxxx`（腾讯的板块接口是另一套 `bkzj`，与个股 `fqkline` 不通用）。
         */
        fun supports(code: String): Boolean =
            !(code.startsWith("8") || code.startsWith("92") || code.startsWith("4") || code.startsWith("BK"))

        /** `600519` → `sh600519`，`000001` → `sz000001`。 */
        fun toTxCode(code: String): String = when {
            code.startsWith("6") || code.startsWith("5") || code.startsWith("9") -> "sh$code"
            else -> "sz$code"
        }
    }
}

private fun kotlinx.serialization.json.JsonPrimitive.contentOrNullSafe(): String? =
    if (this is kotlinx.serialization.json.JsonNull) null else content
