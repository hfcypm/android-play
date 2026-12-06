package com.playhm.android.core.data.market.source

import com.playhm.android.core.common.error.WanError
import com.playhm.android.core.data.market.asDoubleOrNull
import com.playhm.android.core.data.market.epochSecondsToMillis
import com.playhm.android.core.data.market.num
import com.playhm.android.core.data.market.text
import com.playhm.android.core.model.market.BreadthBucket
import com.playhm.android.core.model.market.Candle
import com.playhm.android.core.model.market.MinutePoint
import com.playhm.android.core.model.market.QuoteSnapshot
import com.playhm.android.core.model.market.Tick
import com.playhm.android.core.model.market.TickSide
import java.net.URLEncoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * 行情原始文本 → 领域模型 的**纯函数解析器**。
 *
 * 单独抽出来的两个理由：
 * 1. **可测**：不依赖 OkHttp / Hilt，`core:data` 的 JVM 单测可以直接跑（否则要构造 `WanHttpClient`，
 *    而 okhttp 在 `core:network` 里是 `implementation`，测试期看不到）；
 * 2. **可复用**：解析逻辑与传输解耦，将来换源或改字段只动这里。
 */
internal object MarketParsers {

    // ─────────────────────────────────────────────────────────────────────────
    // 东财 trends2（分时）
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * 分时行：`2024-12-05 09:30,开,收,高,低,成交量,成交额,均价`
     *
     * ⚠️ 第 2 列是「开」，**第 3 列才是「收」**（价格）。分时里两者几乎相等，
     * 但跳空开盘当天取错列会差 1 个点，所以统一取第 3 列。
     */
    fun parseTrendLine(line: String): MinutePoint? {
        val parts = line.split(",")
        if (parts.size < 8) return null
        val time = parts[0].substringAfter(' ', parts[0]).take(5)
        return MinutePoint(
            time = time,
            price = parts[2].toDoubleOrNull(),
            avgPrice = parts[7].toDoubleOrNull(),
            volumeHand = parts[5].toDoubleOrNull()?.toLong(),
        )
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 东财 kline
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * K 线行：`日期,开,收,高,低,成交量(手),成交额,振幅,涨跌幅,涨跌额,换手率`
     *
     * ⚠️ 不是常见的 OHLC 顺序：下标 1 = open、**下标 2 = close**。
     */
    fun parseKlineLine(line: String): Candle? {
        val parts = line.split(",")
        if (parts.size < 7) return null
        val open = parts[1].toDoubleOrNull() ?: return null
        val close = parts[2].toDoubleOrNull() ?: return null
        val high = parts[3].toDoubleOrNull() ?: return null
        val low = parts[4].toDoubleOrNull() ?: return null
        return Candle(
            date = parts[0],
            open = open,
            close = close,
            high = high,
            low = low,
            volumeHand = parts[5].toDoubleOrNull()?.toLong() ?: 0L,
            amountYuan = parts[6].toDoubleOrNull() ?: 0.0,
            changePct = parts.getOrNull(8)?.toDoubleOrNull(),
            turnoverPct = parts.getOrNull(10)?.toDoubleOrNull(),
        )
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 东财 details（逐笔）
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * 逐笔行：`14:56:59,58.20,324,2,186768`（时间, 价, 手数, 方向, …）
     * 方向：`2 = 买盘`、`1 = 卖盘`、`4 = 中性盘`。
     */
    fun parseDetailLine(line: String): Tick? {
        val parts = line.split(",")
        if (parts.size < 3) return null
        val price = parts[1].toDoubleOrNull() ?: return null
        val volume = parts[2].toLongOrNull() ?: 0L
        val side = when (parts.getOrNull(3)?.trim()) {
            "2", "B", "b" -> TickSide.BUY
            "1", "S", "s" -> TickSide.SELL
            else -> TickSide.NEUTRAL
        }
        return Tick(
            time = parts[0],
            price = price,
            volumeHand = volume,
            side = side,
            // 1 手 = 100 股
            amountYuan = price * volume * 100.0,
        )
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 腾讯 qt.gtimg.cn 快照（GBK 文本）
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * 解析 `v_sh600519="1~贵州茅台~600519~1682.10~…";` 形态的负载。
     *
     * 字段下标（`~` 分隔，0 起）：
     * 1 名称 / 2 代码 / 3 现价 / 4 昨收 / 5 今开 / 6 成交量(手) /
     * 31 涨跌额 / 32 涨跌幅 / 33 最高 / 34 最低 / 36 成交量(手) / 37 成交额(万元) /
     * 38 换手率 / 39 PE / 43 振幅 / 44 流通市值(亿) / 45 总市值(亿) / 46 PB /
     * 47 涨停价 / 48 跌停价。
     *
     * **僵尸报价过滤**：北交所/退市标的腾讯会返回价格 0 的空壳；不丢弃会在 UI 上
     * 显示「0.00 / -100%」的假行情。
     */
    fun parseTencentSnapshots(payload: String): List<QuoteSnapshot> {
        val result = mutableListOf<QuoteSnapshot>()
        QUOTE_REGEX.findAll(payload).forEach { match ->
            val code = match.groupValues[2]
            val fields = match.groupValues[3].split("~")
            if (fields.size < MIN_TENCENT_FIELDS) return@forEach
            val price = fields[3].trim().toDoubleOrNull()
            if (price == null || price <= 0.0) return@forEach
            result.add(
                QuoteSnapshot(
                    secId = secIdOf(code, match.groupValues[1]),
                    code = code,
                    name = fields[1].trim().ifBlank { code },
                    price = price,
                    prevClose = fields.num(4),
                    open = fields.num(5),
                    high = fields.num(33),
                    low = fields.num(34),
                    changeAmount = fields.num(31),
                    changePct = fields.num(32),
                    volumeHand = (fields.num(36) ?: fields.num(6))?.toLong(),
                    // 腾讯成交额单位是「万元」
                    amountYuan = fields.num(37)?.let { it * 10_000.0 },
                    turnoverPct = fields.num(38),
                    amplitudePct = fields.num(43),
                    volumeRatio = null, // 腾讯不提供量比
                    peTtm = fields.num(39),
                    pb = fields.num(46),
                    totalMarketCapYuan = fields.num(45)?.let { it * 100_000_000.0 },
                    floatMarketCapYuan = fields.num(44)?.let { it * 100_000_000.0 },
                    limitUp = fields.num(47),
                    limitDown = fields.num(48),
                    updatedAtMillis = System.currentTimeMillis(),
                ),
            )
        }
        return result
    }

    /** 腾讯 `sh/sz/bj` 前缀 → 东财 secid 市场号（北交所与深市共用 `0`）。 */
    fun secIdOf(code: String, txPrefix: String): String = if (txPrefix == "sh") "1.$code" else "0.$code"

    /**
     * 腾讯 K 线的一行：`["2024-12-05","10.00","10.80","11.00","9.90","52000",…]`
     * （日期, 开, 收, 高, 低, 成交量(手), 成交额(万元)…）—— 与东财列序一致。
     */
    fun parseTencentKlineRow(values: List<String>): Candle? {
        if (values.size < 6) return null
        val open = values[1].toDoubleOrNull() ?: return null
        val close = values[2].toDoubleOrNull() ?: return null
        val high = values[3].toDoubleOrNull() ?: 0.0
        val low = values[4].toDoubleOrNull() ?: 0.0
        return Candle(
            date = values[0],
            open = open,
            close = close,
            high = high,
            low = low,
            volumeHand = values[5].toDoubleOrNull()?.toLong() ?: 0L,
            // 腾讯成交额单位是「万元」
            amountYuan = values.getOrNull(6)?.toDoubleOrNull()?.let { it * 10_000.0 } ?: 0.0,
            changePct = null,
            turnoverPct = null,
        )
    }

    /** 腾讯分时行：`09:30 58.20 1234 58.21`（时间 价 量 均价）。 */
    fun parseTencentMinuteLine(line: String): MinutePoint? {
        val parts = line.trim().split(WHITESPACE_REGEX)
        if (parts.size < 2) return null
        val price = parts[1].toDoubleOrNull() ?: return null
        if (price <= 0.0) return null
        return MinutePoint(
            time = parts[0],
            price = price,
            avgPrice = parts.getOrNull(3)?.toDoubleOrNull()?.takeIf { it > 0.0 },
            volumeHand = parts.getOrNull(2)?.toDoubleOrNull()?.toLong(),
        )
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 通用
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * 东财 `fs` 过滤串的 URL 编码。
     *
     * `fs` 含**空格**、`:`、`,`、`!`；不编码时东财解析失败会返回**全市场**，
     * 表现为「选了创业板却出现茅台」这种数据越权。`URLEncoder` 把空格编成 `+`，在 query 中合法。
     */
    fun encodeFs(fs: String): String = URLEncoder.encode(fs, "UTF-8")

    private fun List<String>.num(index: Int): Double? = getOrNull(index)?.trim()?.toDoubleOrNull()

    /**
     * 转义字符串（不是 raw string）：pattern 自身以引号结尾，
     * 写成 `"""…""""` 会让结束三引号与 pattern 的引号粘连，是编译错误。
     */
    private val QUOTE_REGEX = Regex("v_([a-z]{2})([0-9]{6})=\"([^\"]*)\"")

    private val WHITESPACE_REGEX = Regex("\\s+")

    /** 至少要能取到下标 48（跌停价），否则字段顺序不可信。 */
    private const val MIN_TENCENT_FIELDS = 49
    /**
     * 个股 / 板块快照（`push2/api/qt/stock/get`）。
     *
     * @param scale 板块用 `fltt=1` 时会返回「整数×100」，价格类字段要乘 0.01 还原。
     *   ⚠️ **成交量 `f47` / 成交额 `f48` 不受 `fltt` 影响**，不乘 scale；
     *   否则板块成交额会小 100 倍（10 亿显示成 1000 万）。
     */
    fun parseEmSnapshot(
        obj: JsonObject,
        secId: String,
        fallbackName: String = "",
        scale: Double = 1.0,
    ): QuoteSnapshot {
        fun value(key: String): Double? = obj.num(key)?.let { it * scale }
        fun raw(key: String): Double? = obj.num(key)
        return QuoteSnapshot(
            secId = secId,
            code = obj.text("f12"),
            name = obj.text("f14").ifBlank { fallbackName },
            price = value("f43") ?: value("f2"),
            prevClose = value("f60") ?: value("f18"),
            open = value("f46") ?: value("f17"),
            high = value("f44") ?: value("f15"),
            low = value("f45") ?: value("f16"),
            changeAmount = value("f169") ?: value("f4"),
            changePct = value("f170") ?: value("f3"),
            volumeHand = raw("f47")?.toLong() ?: raw("f5")?.toLong(),
            amountYuan = raw("f48") ?: raw("f6"),
            turnoverPct = value("f168") ?: value("f8"),
            amplitudePct = value("f171") ?: value("f7"),
            volumeRatio = value("f50") ?: value("f10"),
            peTtm = value("f162") ?: raw("f115"),
            pb = value("f167") ?: raw("f23"),
            totalMarketCapYuan = value("f116") ?: value("f20"),
            floatMarketCapYuan = value("f117") ?: value("f21"),
            limitUp = null,
            limitDown = null,
            updatedAtMillis = obj.epochSecondsToMillis("f124", System.currentTimeMillis()),
        )
    }


    // ─────────────────────────────────────────────────────────────────────────
    // 东财 getTopicZDFenBu（涨跌分布）
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * 解析 `getTopicZDFenBu` 的 `data.fenbu`，返回按涨跌幅升序的分桶。
     *
     * **上游有两种形态**，都必须兼容：
     * - 数组：`[{"-11":3},{"-10":12},...,{"11":2}]`（当前实测形态，见 docs/07 §1.3）
     * - 对象：`{"-11":3,"-10":12,...}`（早期文档形态）
     *
     * key 是涨跌幅整数区间，value 是家数；负=跌、0=平、正=涨。
     *
     * 解析不出任何分桶时**抛异常**，而不是返回空列表 —— 空列表会被仓库层当成
     * 「取数成功但没数据」，从而跳过本地聚合兜底，UI 上就是一张永远的「—」。
     */
    fun parseEmBreadthBuckets(root: JsonObject): List<BreadthBucket> {
        val data = root["data"] as? JsonObject ?: throw WanError.parse("涨跌分布 data 为空")
        val fenbu = data["fenbu"] ?: throw WanError.parse("涨跌分布缺 fenbu 字段")

        val raw: List<Pair<String, Int>> = when (fenbu) {
            is JsonArray -> fenbu.flatMap { element ->
                // 数组元素本身是 {"<区间>": <家数>} 的单键对象
                (element as? JsonObject)?.entries.orEmpty().mapNotNull { entry ->
                    val count = entry.value.asDoubleOrNull()?.toInt() ?: return@mapNotNull null
                    entry.key to count
                }
            }
            is JsonObject -> fenbu.entries.mapNotNull { entry ->
                val count = entry.value.asDoubleOrNull()?.toInt() ?: return@mapNotNull null
                entry.key to count
            }
            else -> emptyList()
        }

        val buckets = raw
            .mapNotNull { (key, count) ->
                // key 可能是 "-11" / "10" / ">=11" 这类写法 → 只认纯整数，其余忽略
                key.trim().toIntOrNull()?.let { BreadthBucket(it, count) }
            }
            .sortedBy { it.pct }

        if (buckets.isEmpty()) {
            throw WanError.parse("涨跌分布分桶为空（fenbu 形态=${fenbu::class.simpleName}）")
        }
        return buckets
    }

}
