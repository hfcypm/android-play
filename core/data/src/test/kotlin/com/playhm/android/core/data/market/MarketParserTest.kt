package com.playhm.android.core.data.market

import com.google.common.truth.Truth.assertThat
import com.playhm.android.core.data.market.source.MarketParsers
import com.playhm.android.core.model.market.BreadthBucket
import com.playhm.android.core.model.market.TickSide
import com.playhm.android.core.model.market.TradingCalendar
import org.junit.Test

/**
 * 行情解析器单测（**纯 JVM，不发网络请求**）。
 *
 * 覆盖的都是真实上游踩过的坑：
 * - 停牌股 `f2 = "-"`（东财用字符串占位，不是 null、也不是数字）；
 * - `data.diff` 是对象而不是数组；
 * - `data: null`（空板块 / 无数据）；
 * - K 线第 2 列是 **close**（开源实现里最常见的错位）；
 * - 腾讯 GBK 文本的僵尸报价（价格 0）。
 */
class MarketParserTest {

    // ── 宽容的数值/文本读取 ───────────────────────────────────────────────────

    @Test
    fun `asDoubleOrNull accepts number numeric string and rejects placeholder`() {
        val json = kotlinx.serialization.json.Json
        val element = json.parseToJsonElement(
            """{"a":12.34,"b":"-","c":null,"d":"","e":"5.6","f":7}""",
        ) as kotlinx.serialization.json.JsonObject
        assertThat(element["a"].asDoubleOrNull()).isEqualTo(12.34)
        assertThat(element["b"].asDoubleOrNull()).isNull()
        assertThat(element["c"].asDoubleOrNull()).isNull()
        assertThat(element["d"].asDoubleOrNull()).isNull()
        assertThat(element["e"].asDoubleOrNull()).isEqualTo(5.6)
        assertThat(element["f"].asLongOrNull()).isEqualTo(7L)
        assertThat(element["missing"].asDoubleOrNull()).isNull()
    }

    @Test
    fun `asTextOrNull maps dash and blank to null`() {
        val json = kotlinx.serialization.json.Json
        val element = json.parseToJsonElement(
            """{"a":"贵州茅台","b":"-","c":"","d":null,"e":"BK0475"}""",
        ) as kotlinx.serialization.json.JsonObject
        assertThat(element["a"].asTextOrNull()).isEqualTo("贵州茅台")
        assertThat(element["b"].asTextOrNull()).isNull()
        assertThat(element["c"].asTextOrNull()).isNull()
        assertThat(element["d"].asTextOrNull()).isNull()
        assertThat(element["e"].asTextOrNull()).isEqualTo("BK0475")
        assertThat(element["d"].asTextOrEmpty()).isEmpty()
    }

    @Test
    fun `asBool accepts 1 and true`() {
        val json = kotlinx.serialization.json.Json
        // 必须显式转型：parseToJsonElement 返回 JsonElement，只有 JsonObject 有 get 运算符
        val element = json.parseToJsonElement("""{"a":1,"b":"1","c":true,"d":0,"e":"0"}""")
            as kotlinx.serialization.json.JsonObject
        assertThat(element["a"].asBool()).isTrue()
        assertThat(element["b"].asBool()).isTrue()
        assertThat(element["c"].asBool()).isTrue()
        assertThat(element["d"].asBool()).isFalse()
        assertThat(element["e"].asBool()).isFalse()
    }

    @Test
    fun `epochSecondsToMillis converts seconds and falls back on zero`() {
        val json = kotlinx.serialization.json.Json
        val element = json.parseToJsonElement("""{"t":1733376000,"z":0}""") as kotlinx.serialization.json.JsonObject
        assertThat(element.epochSecondsToMillis("t", 1L)).isEqualTo(1_733_376_000_000L)
        assertThat(element.epochSecondsToMillis("z", 42L)).isEqualTo(42L)
        assertThat(element.epochSecondsToMillis("missing", 7L)).isEqualTo(7L)
    }

    // ── diff 形状兼容 ─────────────────────────────────────────────────────────

    @Test
    fun `diffList accepts both array and object shaped diff`() {
        val json = kotlinx.serialization.json.Json
        val arrayData = json.parseToJsonElement(
            """{"total":2,"diff":[{"f12":"600519"},{"f12":"000001"}]}""",
        ) as kotlinx.serialization.json.JsonObject
        val objectData = json.parseToJsonElement(
            """{"total":2,"diff":{"0":{"f12":"600519"},"1":{"f12":"000001"}}}""",
        ) as kotlinx.serialization.json.JsonObject
        assertThat(MarketJson.diffList(arrayData)).hasSize(2)
        assertThat(MarketJson.diffList(objectData)).hasSize(2)
        assertThat(MarketJson.diffList(objectData).map { it.text("f12") })
            .containsExactly("600519", "000001")
        assertThat(MarketJson.total(objectData)).isEqualTo(2)
    }

    @Test
    fun `diffList returns empty for null data`() {
        assertThat(MarketJson.diffList(null)).isEmpty()
        val json = kotlinx.serialization.json.Json
        val nullData = json.parseToJsonElement("""{"rc":0,"data":null}""") as kotlinx.serialization.json.JsonObject
        assertThat(MarketJson.data(nullData)).isNull()
        assertThat(MarketJson.diffList(MarketJson.data(nullData))).isEmpty()
        assertThat(MarketJson.total(null)).isEqualTo(0)
    }

    // ── 东财：分时 ───────────────────────────────────────────────────────────

    @Test
    fun `parseTrendLine maps close time and avg price`() {
        val point = MarketParsers.parseTrendLine("2024-12-05 09:30,10.00,10.05,10.06,9.99,1234,1234000,10.02")
        assertThat(point).isNotNull()
        assertThat(point!!.time).isEqualTo("09:30")
        // 第 3 列是「收」（价格），不是第 2 列的「开」
        assertThat(point.price).isEqualTo(10.05)
        assertThat(point.avgPrice).isEqualTo(10.02)
        assertThat(point.volumeHand).isEqualTo(1234L)
    }

    @Test
    fun `parseTrendLine returns null for truncated rows`() {
        assertThat(MarketParsers.parseTrendLine("2024-12-05 09:30,10.00,10.05")).isNull()
        assertThat(MarketParsers.parseTrendLine("")).isNull()
    }

    // ── 东财：K 线（列序陷阱）────────────────────────────────────────────────

    @Test
    fun `parseKlineLine reads close from column 2`() {
        // 日期, 开, 收, 高, 低, 成交量(手), 成交额, 振幅, 涨跌幅, 涨跌额, 换手率
        val candle = MarketParsers.parseKlineLine(
            "2024-12-05,10.00,10.80,11.00,9.90,52000,5500000,10.5,8.0,0.80,1.23",
        )
        assertThat(candle).isNotNull()
        assertThat(candle!!.open).isEqualTo(10.00)
        assertThat(candle.close).isEqualTo(10.80)
        assertThat(candle.high).isEqualTo(11.00)
        assertThat(candle.low).isEqualTo(9.90)
        assertThat(candle.volumeHand).isEqualTo(52_000L)
        assertThat(candle.changePct).isEqualTo(8.0)
        assertThat(candle.turnoverPct).isEqualTo(1.23)
    }

    @Test
    fun `parseKlineLine rejects rows without enough columns`() {
        assertThat(MarketParsers.parseKlineLine("2024-12-05,10.00,10.80")).isNull()
        assertThat(MarketParsers.parseKlineLine("2024-12-05,-,10.80,11,9.9,1,2")).isNull()
    }

    // ── 东财：逐笔 ───────────────────────────────────────────────────────────

    @Test
    fun `parseDetailLine maps side codes`() {
        val buy = MarketParsers.parseDetailLine("14:56:59,58.20,324,2,186768")
        val sell = MarketParsers.parseDetailLine("14:56:58,58.19,120,1,69830")
        val neutral = MarketParsers.parseDetailLine("14:56:57,58.18,10,4,5830")
        assertThat(buy!!.side).isEqualTo(TickSide.BUY)
        assertThat(sell!!.side).isEqualTo(TickSide.SELL)
        assertThat(neutral!!.side).isEqualTo(TickSide.NEUTRAL)
        // 金额 = 价 × 手 × 100
        assertThat(buy.amountYuan).isWithin(0.01).of(58.20 * 324 * 100)
    }

    // ── 腾讯：GBK 文本快照 ───────────────────────────────────────────────────

    /** 用下标赋值构造负载，避免手写 50+ 段时数错位。 */
    private fun tencentPayload(prefix: String, code: String, mutate: MutableList<String>.() -> Unit = {}): String {
        val fields = MutableList(60) { "0" }
        fields[0] = "1"
        fields[2] = code
        fields.apply(mutate)
        return """v_$prefix$code="${fields.joinToString("~")}";"""
    }

    @Test
    fun `parseTencentSnapshots reads price change high low and market caps`() {
        val payload = tencentPayload("sh", "600519") {
            this[1] = "贵州茅台"
            this[3] = "1682.10" // 现价
            this[4] = "1670.00" // 昨收
            this[5] = "1675.00" // 今开
            this[6] = "28000" // 成交量（手）
            this[31] = "12.10" // 涨跌额
            this[32] = "0.72" // 涨跌幅
            this[33] = "1688.00" // 最高
            this[34] = "1666.00" // 最低
            this[36] = "28000"
            this[37] = "470000" // 成交额（万元）
            this[38] = "0.36" // 换手率
            this[39] = "31.40" // PE
            this[43] = "1.32" // 振幅
            this[44] = "21020.00" // 流通市值（亿）
            this[45] = "21020.00" // 总市值（亿）
            this[46] = "9.80" // PB
            this[47] = "1837.00" // 涨停
            this[48] = "1503.00" // 跌停
        }
        val snapshots = MarketParsers.parseTencentSnapshots(payload)
        assertThat(snapshots).hasSize(1)
        val snapshot = snapshots.first()
        assertThat(snapshot.secId).isEqualTo("1.600519")
        assertThat(snapshot.code).isEqualTo("600519")
        assertThat(snapshot.name).isEqualTo("贵州茅台")
        assertThat(snapshot.price).isEqualTo(1682.10)
        assertThat(snapshot.prevClose).isEqualTo(1670.00)
        assertThat(snapshot.open).isEqualTo(1675.00)
        assertThat(snapshot.high).isEqualTo(1688.00)
        assertThat(snapshot.low).isEqualTo(1666.00)
        assertThat(snapshot.changeAmount).isEqualTo(12.10)
        assertThat(snapshot.changePct).isEqualTo(0.72)
        assertThat(snapshot.volumeHand).isEqualTo(28_000L)
        // 成交额单位是「万元」
        assertThat(snapshot.amountYuan).isWithin(1.0).of(470_000.0 * 10_000.0)
        assertThat(snapshot.totalMarketCapYuan).isWithin(1.0).of(21_020.0 * 1e8)
        assertThat(snapshot.limitUp).isEqualTo(1837.00)
        assertThat(snapshot.limitDown).isEqualTo(1503.00)
    }

    @Test
    fun `parseTencentSnapshots drops zombie quotes with zero price`() {
        val payload = tencentPayload("bj", "920001") {
            this[1] = "北交测试"
            this[3] = "0.00"
        }
        assertThat(MarketParsers.parseTencentSnapshots(payload)).isEmpty()
    }

    @Test
    fun `parseTencentSnapshots drops rows with too few fields`() {
        // 只有 10 段：字段顺序不可信，必须丢弃而不是猜
        val payload = """v_sh600519="1~贵州茅台~600519~1682.10~1670.00~1675.00~28000~1~2~3";"""
        assertThat(MarketParsers.parseTencentSnapshots(payload)).isEmpty()
    }

    @Test
    fun `parseTencentSnapshots handles multiple symbols in one payload`() {
        val payload = tencentPayload("sh", "600519") {
            this[1] = "贵州茅台"
            this[3] = "1682.10"
        } + tencentPayload("sz", "000001") {
            this[1] = "平安银行"
            this[3] = "11.20"
        }
        val snapshots = MarketParsers.parseTencentSnapshots(payload)
        assertThat(snapshots).hasSize(2)
        assertThat(snapshots.map { it.code }).containsExactly("600519", "000001")
        assertThat(snapshots.map { it.secId }).containsExactly("1.600519", "0.000001")
    }

    @Test
    fun `parseTencentMinuteLine reads time price volume and average`() {
        val point = MarketParsers.parseTencentMinuteLine("09:30 58.20 1234 58.21")
        assertThat(point).isNotNull()
        assertThat(point!!.time).isEqualTo("09:30")
        assertThat(point.price).isEqualTo(58.20)
        assertThat(point.volumeHand).isEqualTo(1234L)
        assertThat(point.avgPrice).isEqualTo(58.21)
        assertThat(MarketParsers.parseTencentMinuteLine("09:31 0.00 0 0.00")).isNull()
    }

    @Test
    fun `parseTencentKlineRow treats column 2 as close`() {
        val candle = MarketParsers.parseTencentKlineRow(
            listOf("2024-12-05", "10.00", "10.80", "11.00", "9.90", "52000", "55000"),
        )
        assertThat(candle).isNotNull()
        assertThat(candle!!.open).isEqualTo(10.00)
        assertThat(candle.close).isEqualTo(10.80)
        assertThat(candle.volumeHand).isEqualTo(52_000L)
        // 成交额单位是「万元」
        assertThat(candle.amountYuan).isWithin(1.0).of(55_000.0 * 10_000.0)
        assertThat(MarketParsers.parseTencentKlineRow(listOf("2024-12-05", "10.00"))).isNull()
    }

    @Test
    fun `supports excludes Beijing exchange codes`() {
        assertThat(com.playhm.android.core.data.market.source.TencentSource.supports("600519")).isTrue()
        assertThat(com.playhm.android.core.data.market.source.TencentSource.supports("000001")).isTrue()
        assertThat(com.playhm.android.core.data.market.source.TencentSource.supports("300750")).isTrue()
        assertThat(com.playhm.android.core.data.market.source.TencentSource.supports("830799")).isFalse()
        assertThat(com.playhm.android.core.data.market.source.TencentSource.supports("920001")).isFalse()
        assertThat(com.playhm.android.core.data.market.source.TencentSource.supports("430047")).isFalse()
        // 板块指数走腾讯个股接口会得到 `szBK1036`（不存在的代码）→ 必须判为不支持
        assertThat(com.playhm.android.core.data.market.source.TencentSource.supports("BK1036")).isFalse()
    }

    @Test
    fun `toTxCode maps sh for 6xx and sz for the rest`() {
        assertThat(com.playhm.android.core.data.market.source.TencentSource.toTxCode("600519")).isEqualTo("sh600519")
        assertThat(com.playhm.android.core.data.market.source.TencentSource.toTxCode("000001")).isEqualTo("sz000001")
        assertThat(com.playhm.android.core.data.market.source.TencentSource.toTxCode("300750")).isEqualTo("sz300750")
    }

    // ── fs 编码 ──────────────────────────────────────────────────────────────

    @Test
    fun `encodeFs url encodes spaces and colons`() {
        val encoded = MarketParsers.encodeFs("m:1 t:2,m:1 t:23")
        assertThat(encoded).doesNotContain(" ")
        assertThat(encoded).isEqualTo("m%3A1+t%3A2%2Cm%3A1+t%3A23")
    }

    // ── 交易时段 ─────────────────────────────────────────────────────────────

    // ── 快照（个股 / 板块）────────────────────────────────────────────────────

    @Test
    fun `parseEmSnapshot reads stock fields without scaling`() {
        val obj = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"f12":"600519","f14":"贵州茅台","f43":1682.1,"f60":1670.0,"f46":1675.0,
               "f44":1695.0,"f45":1660.5,"f169":12.1,"f170":0.72,"f47":28000,"f48":4700000000,
               "f168":0.36,"f171":1.2,"f50":1.05,"f162":31.4,"f167":9.8,"f116":2.1e12,"f117":2.1e12}""",
        ) as kotlinx.serialization.json.JsonObject
        val snap = MarketParsers.parseEmSnapshot(obj, "1.600519")
        assertThat(snap.price).isEqualTo(1682.1)
        assertThat(snap.prevClose).isEqualTo(1670.0)
        assertThat(snap.amountYuan).isEqualTo(4.7e9)
        assertThat(snap.volumeHand).isEqualTo(28_000L)
        assertThat(snap.peTtm).isEqualTo(31.4)
    }

    @Test
    fun `parseEmSnapshot scales price fields but never volume or amount for boards`() {
        // 板块用 fltt=1：价格是「整数×100」，但成交额/成交量不受影响。
        // 这条一旦回归，板块成交额会小 100 倍（10 亿显示成 1000 万）。
        val obj = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"f12":"BK1036","f14":"半导体","f43":123456,"f170":321,"f48":89200000000,"f47":5200000}""",
        ) as kotlinx.serialization.json.JsonObject
        val snap = MarketParsers.parseEmSnapshot(obj, "90.BK1036", scale = 0.01)
        assertThat(snap.price).isEqualTo(1234.56)
        assertThat(snap.changePct).isEqualTo(3.21)
        assertThat(snap.amountYuan).isEqualTo(8.92e10)
        assertThat(snap.volumeHand).isEqualTo(5_200_000L)
    }

    @Test
    fun `trading calendar recognises lunch break and after close`() {
        // 2024-12-05 是周四
        fun at(hour: Int, minute: Int): Long =
            java.time.ZonedDateTime.of(2024, 12, 5, hour, minute, 0, 0, TradingCalendar.ZONE)
                .toInstant()
                .toEpochMilli()

        assertThat(TradingCalendar.isContinuousTrading(at(9, 40))).isTrue()
        assertThat(TradingCalendar.isContinuousTrading(at(11, 20))).isTrue()
        assertThat(TradingCalendar.isContinuousTrading(at(12, 0))).isFalse() // 午休
        assertThat(TradingCalendar.isContinuousTrading(at(13, 30))).isTrue()
        assertThat(TradingCalendar.isContinuousTrading(at(14, 59))).isTrue()
        assertThat(TradingCalendar.isContinuousTrading(at(15, 1))).isFalse()
        assertThat(TradingCalendar.isAfterClose(at(15, 30))).isTrue()
        assertThat(TradingCalendar.isInSession(at(20, 0))).isFalse()
    }

    @Test
    fun `trading calendar excludes weekends`() {
        val saturday = java.time.ZonedDateTime.of(2024, 12, 7, 10, 0, 0, 0, TradingCalendar.ZONE)
            .toInstant()
            .toEpochMilli()
        assertThat(TradingCalendar.isContinuousTrading(saturday)).isFalse()
        assertThat(TradingCalendar.isAfterClose(saturday)).isTrue()
    }

    @Test
    fun `today date string uses Asia Shanghai`() {
        val millis = java.time.ZonedDateTime.of(2024, 12, 5, 23, 30, 0, 0, TradingCalendar.ZONE)
            .toInstant()
            .toEpochMilli()
        assertThat(TradingCalendar.todayDateString(millis)).isEqualTo("2024-12-05")
    }

    // ── 涨跌分布 fenbu ─────────────────────────────────────────────────────────

    /**
     * 真实上游是**数组**：`data.fenbu = [{"-11":3},{"-10":12},...,{"11":2}]`。
     *
     * 早期实现按 `JsonObject` 解析（`entry.key → count`），遇到数组直接 `as? JsonObject` 得 null
     * 并被 `?: emptyList()` 吞掉，于是 buckets 恒为空 → 涨跌分布图永远是「—」，
     * 而且因为没抛异常，仓库层的本地聚合兜底也永远不会触发。
     */
    @Test
    fun `parseEmBreadthBuckets handles array shaped fenbu`() {
        val root = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"rc":0,"data":{"fenbu":[{"-11":3},{"-10":12},{"-1":211},{"0":143},{"1":305},{"10":7},{"11":2}]}}""",
        ) as kotlinx.serialization.json.JsonObject

        val buckets = MarketParsers.parseEmBreadthBuckets(root)

        assertThat(buckets).hasSize(7)
        assertThat(buckets.first()).isEqualTo(BreadthBucket(-11, 3))
        assertThat(buckets.last()).isEqualTo(BreadthBucket(11, 2))
        assertThat(buckets.map { it.pct }).isEqualTo(listOf(-11, -10, -1, 0, 1, 10, 11))
    }

    /** 也兼容对象形态（老文档 / 某些返回）：`{"-11":3,"0":143}`。 */
    @Test
    fun `parseEmBreadthBuckets handles object shaped fenbu`() {
        val root = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"rc":0,"data":{"fenbu":{"-10":88,"0":143,"10":5}}}""",
        ) as kotlinx.serialization.json.JsonObject

        val buckets = MarketParsers.parseEmBreadthBuckets(root)

        assertThat(buckets).hasSize(3)
        assertThat(buckets.map { it.pct }).isEqualTo(listOf(-10, 0, 10))
        assertThat(buckets[1]).isEqualTo(BreadthBucket(0, 143))
    }

    /**
     * 「拿到响应但解析不出分桶」必须**抛异常**，否则仓库层不会切兜底，
     * UI 只会看到一张空图（这正是线上表现）。
     */
    @Test
    fun `parseEmBreadthBuckets throws when fenbu missing`() {
        val root = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"rc":0,"data":{"other":1}}""",
        ) as kotlinx.serialization.json.JsonObject

        try {
            MarketParsers.parseEmBreadthBuckets(root)
            throw AssertionError("缺失 fenbu 时应当抛异常以便触发兜底")
        } catch (e: com.playhm.android.core.common.error.WanError) {
            assertThat(e.kind).isEqualTo(com.playhm.android.core.common.error.WanErrorKind.PARSE)
        }
    }

}
