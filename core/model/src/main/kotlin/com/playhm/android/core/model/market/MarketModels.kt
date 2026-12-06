package com.playhm.android.core.model.market

import java.util.Locale
import kotlinx.serialization.Serializable

/**
 * 行情模块（沪深京 / 板块 / 创业板 / 科创板 / 北交所）的纯 Kotlin 领域模型。
 *
 * 约定（与 `docs/07-ashare-market-design.md` §4.4 一致）：
 * - 金额一律用「元」([amountYuan])，成交量用「手」([volumeHand])，涨跌幅用**百分数真值**
 *   （`1.28` 表示 +1.28%，不是 0.0128）——后缀写明单位，禁止裸 Double。
 * - 该文件位于 `:core:model`（纯 JVM），因此**不能** import 任何 Android 类。
 */

// ─────────────────────────────────────────────────────────────────────────────
// 市场 / 模块 / 页签
// ─────────────────────────────────────────────────────────────────────────────

/** 上交所 / 深交所 / 北交所 / 中证 */
@Serializable
enum class Exchange(val secIdMarket: Int) {
    SH(1),
    SZ(0),
    BJ(0), // 北交所与深市共用市场号 0，用代码段区分
    CSI(2),
    ;

    companion object {
        /**
         * 由 6 位代码推断交易所：
         * - `60/68/90` → 沪
         * - `00/30/20` → 深
         * - `8x / 92x`（北交所 8 开头老号段 + 920 新号段） → 北
         */
        fun of(code: String): Exchange = when {
            code.startsWith("6") || code.startsWith("9") && code.length == 6 && code.startsWith("90") -> SH
            code.startsWith("8") || code.startsWith("92") -> BJ
            code.startsWith("4") -> BJ
            else -> SZ
        }

        /** 东财 secid 的「市场号」段：`1.600519` / `0.000001` / `90.BK1036` */
        fun marketPrefixOf(code: String): String = when (of(code)) {
            SH -> "1"
            SZ -> "0"
            BJ -> "0"
            CSI -> "2"
        }
    }
}

/**
 * 一个模块（Hub 上的一张卡）。
 *
 * 注意：`CSI_ALL` 是「沪深京」——按评审决策 **不合并** 沪/深/京，而是在模块内部再分三个页签
 * （见 [BoardSegment]）。其余四个模块本身就是单市场，`segments()` 返回空列表。
 */
@Serializable
enum class MarketModule(
    val key: String,
    val titleZh: String,
    val descZh: String,
    val badge: String,
    /** 顶部指数横滑卡的 secid 列表（顺序即展示顺序） */
    val indexSecIds: List<String>,
    /** 默认选中的大图指数 secid */
    val primaryIndexSecId: String,
    /** 该模块的个股列表 `fs`；null 表示列表由页签决定（沪深京）或本页无列表（板块） */
    val listFs: String?,
    /** 涨跌幅分桶上限（沪深京/主板 10、创业/科创 20、北交所 30） */
    val limitPct: Int,
) {
    CSI_ALL(
        key = "csiall",
        titleZh = "沪深京",
        descZh = "沪 / 深 / 京 三页签 · 涨跌分布 · 涨停池 · 资金流",
        badge = "大盘",
        indexSecIds = listOf("1.000001", "0.399001", "0.399006", "1.000688", "0.899050"),
        primaryIndexSecId = "1.000001",
        listFs = null,
        limitPct = 10,
    ),
    BOARD(
        key = "board",
        titleZh = "板块",
        descZh = "行业 / 概念 / 地域 · 热力图 · 资金流排行",
        badge = "热力",
        indexSecIds = listOf("1.000001", "0.399006"),
        primaryIndexSecId = "1.000001",
        listFs = null,
        limitPct = 10,
    ),
    CHINEXT(
        key = "chinext",
        titleZh = "创业板",
        descZh = "300 / 301 开头 · 20cm · 创业板指 / 50 / 综",
        badge = "20cm",
        indexSecIds = listOf("0.399006", "0.399673", "0.399102"),
        primaryIndexSecId = "0.399006",
        listFs = "m:0 t:80",
        limitPct = 20,
    ),
    STAR(
        key = "star",
        titleZh = "科创板",
        descZh = "688 开头 · 20cm · 科创50 / 100 / 综指",
        badge = "20cm",
        indexSecIds = listOf("1.000688", "1.000698", "1.000680"),
        primaryIndexSecId = "1.000688",
        listFs = "m:1 t:23",
        limitPct = 20,
    ),
    BSE(
        key = "bse",
        titleZh = "北交所",
        descZh = "8xx / 920 开头 · 30cm · 北证50",
        badge = "30cm",
        indexSecIds = listOf("0.899050"),
        primaryIndexSecId = "0.899050",
        listFs = "m:0 t:81 s:2048",
        limitPct = 30,
    ),
    ;

    /** 沪深京的三个市场页签；其余模块为空（本页即单市场）。 */
    fun segments(): List<BoardSegment> = if (this == CSI_ALL) BoardSegment.entries.toList() else emptyList()

    companion object {
        fun fromKey(key: String?): MarketModule =
            entries.firstOrNull { it.key == key } ?: CSI_ALL
    }
}

/**
 * 「沪深京」模块内部的市场页签（评审决策：**不合并**沪 / 深 / 京）。
 *
 * [fs] 是东财 `clist` 的过滤串；[codePrefixes] 是本地兜底过滤（防止上游 `fs` 语义变更）。
 */
@Serializable
enum class BoardSegment(
    val key: String,
    val titleZh: String,
    val fs: String,
    val codePrefixes: List<String>,
    /** 预估条数（仅用于 UI 的「共 N 只」占位，真实值以 `data.total` 为准） */
    val approxCount: Int,
) {
    SH("sh", "沪市", "m:1 t:2,m:1 t:23", listOf("6"), 2270),
    SZ("sz", "深市", "m:0 t:6,m:0 t:80", listOf("0", "3"), 2880),
    BJ("bj", "京市", "m:0 t:81 s:2048", listOf("8", "9", "4"), 270),
    ;

    companion object {
        fun fromKey(key: String?): BoardSegment =
            entries.firstOrNull { it.key == key } ?: SH
    }
}

/** 板块的三个分类 Tab。 */
@Serializable
enum class SectorKind(val fs: String, val titleZh: String) {
    INDUSTRY("m:90 t:2 f:!50", "行业"),
    CONCEPT("m:90 t:3 f:!50", "概念"),
    REGION("m:90 t:1", "地域"),
}

/** 列表排序字段（`fid`）。[desc] 表示 `po=1`（降序）。 */
@Serializable
enum class MarketSort(val fid: String, val titleZh: String) {
    CHANGE("f3", "涨幅榜"),
    AMOUNT("f6", "成交额"),
    TURNOVER("f8", "换手率"),
    FUND_FLOW("f62", "主力净流入"),
    AMPLITUDE("f7", "振幅"),
    ;

    fun withOrder(desc: Boolean): Pair<String, String> = fid to if (desc) "1" else "0"
}

/** 图表周期（K 线 `klt`）。 */
@Serializable
enum class KPeriod(val klt: Int, val titleZh: String) {
    MIN5(5, "5分"),
    MIN15(15, "15分"),
    MIN30(30, "30分"),
    MIN60(60, "60分"),
    DAY(101, "日K"),
    WEEK(102, "周K"),
    MONTH(103, "月K"),
    ;

    val isMinute: Boolean get() = klt < 101
}

/**
 * 详情页图表的形态（评审决策 ③：一期无缩放，仅十字光标 + 横向拖动）。
 *
 * [minuteDays] > 1 表示「多日分时」——东财 `trends2/get?ndays=N` 原生支持，
 * 不是一个独立的图表类型，只是同一条曲线的不同时间跨度，所以复用 [MinuteLineView]。
 */
@Serializable
enum class ChartMode(val titleZh: String, val minuteDays: Int = 1) {
    MINUTE("分时"),
    MINUTE_5D("五日", minuteDays = 5),
    KLINE("K线"),
    ;

    val isMinuteFamily: Boolean get() = minuteDays >= 1 && this != KLINE
}

/** 复权方式（`fqt`）：0 不复权 / 1 前复权 / 2 后复权。 */
@Serializable
enum class Adjust(val fqt: Int, val titleZh: String) {
    NONE(0, "不复权"),
    PRE(1, "前复权"),
    POST(2, "后复权"),
}

// ─────────────────────────────────────────────────────────────────────────────
// 报价
// ─────────────────────────────────────────────────────────────────────────────

/** 停牌 / 无数据时价格为 null（上游返回 `"-"`）。 */
@Serializable
data class QuoteSnapshot(
    val secId: String,
    val code: String,
    val name: String,
    val price: Double?,
    val prevClose: Double?,
    val open: Double?,
    val high: Double?,
    val low: Double?,
    val changeAmount: Double?,
    val changePct: Double?,
    val volumeHand: Long?,
    val amountYuan: Double?,
    val turnoverPct: Double?,
    val amplitudePct: Double?,
    val volumeRatio: Double?,
    val peTtm: Double?,
    val pb: Double?,
    val totalMarketCapYuan: Double?,
    val floatMarketCapYuan: Double?,
    val limitUp: Double?,
    val limitDown: Double?,
    val updatedAtMillis: Long,
) {
    val isSuspended: Boolean get() = price == null

    /** 列表行需要的轻量投影（避免在 Adapter 里重复判空）。 */
    fun hasRealQuote(): Boolean = price != null && price > 0.0
}

/** 五档盘口的一档。 */
@Serializable
data class OrderBookLevel(
    val label: String, // 卖五…卖一 / 买一…买五
    val price: Double?,
    val volumeHand: Long?,
)

/** 五档盘口（卖五→卖一 + 买一→买五，共 10 档）。 */
@Serializable
data class OrderBook(
    val asks: List<OrderBookLevel> = emptyList(),
    val bids: List<OrderBookLevel> = emptyList(),
    val innerVolumeHand: Long? = null,
    val outerVolumeHand: Long? = null,
) {
    val isEmpty: Boolean get() = asks.isEmpty() && bids.isEmpty()

    /** 委比 = (委买手数 − 委卖手数) / (委买手数 + 委卖手数) × 100 */
    val commissionRatioPct: Double?
        get() {
            val bidSum = bids.sumOf { it.volumeHand ?: 0L }
            val askSum = asks.sumOf { it.volumeHand ?: 0L }
            val total = bidSum + askSum
            return if (total <= 0L) null else (bidSum - askSum) * 100.0 / total
        }
}

/** 逐笔成交一笔。 */
@Serializable
data class Tick(
    val time: String, // HH:mm:ss
    val price: Double?,
    val volumeHand: Long?,
    /** 买 / 卖 / 中性（`B` / `S` / `-`） */
    val side: TickSide,
    val amountYuan: Double?,
)

@Serializable
enum class TickSide { BUY, SELL, NEUTRAL }

// ─────────────────────────────────────────────────────────────────────────────
// 指数 / 列表
// ─────────────────────────────────────────────────────────────────────────────

@Serializable
data class IndexQuote(
    val secId: String,
    val name: String,
    val price: Double?,
    val changePct: Double?,
    val changeAmount: Double?,
    val amountYuan: Double?,
)

@Serializable
data class QuoteRow(
    val secId: String,
    val code: String,
    val name: String,
    val price: Double?,
    val changePct: Double?,
    val changeAmount: Double?,
    val amountYuan: Double?,
    val turnoverPct: Double?,
    val volumeRatio: Double?,
    val amplitudePct: Double?,
    val fundFlowYuan: Double?,
    val limitUp: Double?,
    val limitDown: Double?,
    /** ST / 次新 等小标签（由名称或上游 `f` 字段推导） */
    val tags: List<String> = emptyList(),
) {
    val isSuspended: Boolean get() = price == null
}

/** `clist` 的一页。 */
@Serializable
data class QuotePage(
    val rows: List<QuoteRow>,
    val total: Int,
    val page: Int,
    val pageSize: Int,
    val hasMore: Boolean,
)

@Serializable
data class SectorRow(
    val secId: String,
    val code: String,
    val name: String,
    val changePct: Double?,
    val amountYuan: Double?,
    val upCount: Int?,
    val downCount: Int?,
    val leaderName: String?,
    val leaderChangePct: Double?,
    val fundFlowYuan: Double?,
    val turnoverPct: Double?,
    /** 领跌股（来源 `f207` / `f222`） */
    val laggardName: String? = null,
    val laggardChangePct: Double? = null,
)

// ─────────────────────────────────────────────────────────────────────────────
// 图表
// ─────────────────────────────────────────────────────────────────────────────

/** 分时序列的一点（[price]/[avgPrice] 为 null 表示该点无成交）。 */
@Serializable
data class MinutePoint(
    val time: String, // HH:mm
    val price: Double?,
    val avgPrice: Double?,
    val volumeHand: Long?,
)

@Serializable
data class MinuteSeries(
    val secId: String,
    val name: String,
    val prevClose: Double?,
    val points: List<MinutePoint>,
    val days: Int = 1,
)

@Serializable
data class Candle(
    val date: String, // yyyy-MM-dd 或 MM-dd HH:mm（分钟级）
    val open: Double,
    val close: Double,
    val high: Double,
    val low: Double,
    val volumeHand: Long,
    val amountYuan: Double,
    val changePct: Double?,
    val turnoverPct: Double?,
)

@Serializable
data class CandleSeries(
    val secId: String,
    val period: KPeriod,
    val adjust: Adjust,
    val candles: List<Candle>,
)

/** 涨跌分布的一个桶（`pct` 为桶中心，如 -10..10）。 */
@Serializable
data class BreadthBucket(val pct: Int, val count: Int)

/** 全市场涨跌分布（来自 `getTopicZDFenBu`，或由列表本地聚合）。 */
@Serializable
data class MarketBreadth(
    val buckets: List<BreadthBucket>,
    val upCount: Int,
    val downCount: Int,
    val flatCount: Int,
    val limitUpCount: Int,
    val limitDownCount: Int,
    val brokenLimitCount: Int,
    val maxStreakBoards: Int,
    val maxStreakName: String?,
    /** true = 本地从列表聚合（京市），false = 上游全市场口径 */
    val local: Boolean = false,
    /**
     * 连板梯队明细（由涨停池 `lbc` 聚合）。
     * 为空表示当天没有 2 板以上的股票，或上游没取到 —— UI 据此整块隐藏。
     */
    val limitLadder: StreakLadder = StreakLadder(),
) {
    val totalCount: Int get() = upCount + downCount + flatCount

    val upRatioPct: Double
        get() = if (totalCount <= 0) 0.0 else upCount * 100.0 / totalCount
}

/**
 * 连板梯队的聚合结果（由涨停池 `getTopicZTPool` 的 `lbc` 字段本地聚合）。
 *
 * 上游**没有**「最高几板」这个指标，只有逐只的连板数，所以必须自己数。
 * [tiers] 按板数从高到低排序，便于直接渲染成「5板 1只 / 4板 3只 / …」。
 */
@Serializable
data class StreakTier(val boards: Int, val count: Int)

@Serializable
data class StreakLadder(
    /** 最高连板数；0 表示今天没有连板股 */
    val maxBoards: Int = 0,
    /** 最高板那只的名字（同板数取成交额最大的一只） */
    val maxBoardsName: String? = null,
    /** 连板 ≥2 的股票总数 */
    val streakingCount: Int = 0,
    /** 2 板 ~ 最高板，按板数降序 */
    val tiers: List<StreakTier> = emptyList(),
) {
    val isEmpty: Boolean get() = maxBoards <= 0

    companion object {
        /**
         * 从涨停池聚合连板梯队。
         *
         * 规则（与同花顺/东财口径一致）：
         * - 只统计 `streak >= 2` 的（首板不算「连板」）；
         * - [LimitUpItem.streak] 缺失时上游解析已兜底为 1，因此不会被算进来；
         * - 同名同板数时优先保留成交额更大的那条（这里没有成交额字段，用池内顺序即可）。
         */
        fun of(limitUp: List<LimitUpItem>): StreakLadder {
            val streaking = limitUp.filter { it.streak >= 2 }
            if (streaking.isEmpty()) return StreakLadder()
            val byBoards = streaking.groupBy { it.streak }
            val tiers = byBoards.entries
                .sortedByDescending { it.key }
                .map { StreakTier(boards = it.key, count = it.value.size) }
            val top = streaking.maxByOrNull { it.streak }
            return StreakLadder(
                maxBoards = top?.streak ?: 0,
                maxBoardsName = top?.name,
                streakingCount = streaking.size,
                tiers = tiers,
            )
        }
    }
}

/** 涨跌停/炸板池里的一只。 */
@Serializable
data class LimitUpItem(
    val code: String,
    val name: String,
    val price: Double?,
    val changePct: Double?,
    /** 连板数 */
    val streak: Int,
    val industry: String? = null,
    val firstLimitTime: String? = null,
    val breakCount: Int = 0,
)

@Serializable
data class LimitPools(
    val limitUp: List<LimitUpItem> = emptyList(),
    val limitDown: List<LimitUpItem> = emptyList(),
    val broken: List<LimitUpItem> = emptyList(),
)

// ─────────────────────────────────────────────────────────────────────────────
// 资金流 / 两融 / 龙虎榜
// ─────────────────────────────────────────────────────────────────────────────

/** 个股或板块的四档资金流（单位：元）。 */
@Serializable
data class FundFlow(
    val mainYuan: Double?,
    val superLargeYuan: Double?,
    val largeYuan: Double?,
    val mediumYuan: Double?,
    val smallYuan: Double?,
    val mainPct: Double?,
    val superLargePct: Double?,
    val largePct: Double?,
    val mediumPct: Double?,
    val smallPct: Double?,
    /** 近 5 日主力净额（元），可能为空 */
    val main5dYuan: Double? = null,
    val main10dYuan: Double? = null,
)

/** 两融一天（T+1）。 */
@Serializable
data class MarginDay(
    val date: String,
    val financingBalanceYuan: Double?,
    val financingBuyYuan: Double?,
    val financingRepayYuan: Double?,
    val securitiesBalanceYuan: Double?,
    val totalBalanceYuan: Double?,
)

@Serializable
data class MarginSeries(
    val code: String,
    val days: List<MarginDay>,
) {
    val latest: MarginDay? get() = days.firstOrNull()
}

/** 龙虎榜一条。 */
@Serializable
data class BillboardEntry(
    val code: String,
    val name: String,
    val date: String,
    val closePrice: Double?,
    val changePct: Double?,
    val netBuyYuan: Double?,
    val buyAmountYuan: Double?,
    val sellAmountYuan: Double?,
    val dealAmountYuan: Double?,
    val reason: String?,
)

/** 大宗交易一条。 */
@Serializable
data class BlockTradeEntry(
    val code: String,
    val name: String,
    val date: String,
    val dealPrice: Double?,
    val premiumPct: Double?,
    val volumeHand: Long?,
    val amountYuan: Double?,
)

// ─────────────────────────────────────────────────────────────────────────────
// 文案格式化（纯 JVM，UI 与测试共用）
// ─────────────────────────────────────────────────────────────────────────────

/**
 * 行情数字格式化。所有「亿 / 万 / %」规则集中在这里，**不要在布局代码里各写一套**。
 */
object MarketFormat {

    /** 价格：2 位小数；停牌（null）显示 `--`。 */
    fun price(value: Double?): String =
        if (value == null || value.isNaN()) "--" else String.format(Locale.CHINA, "%.2f", value)

    /** 指数点位：千分位 + 2 位小数。 */
    fun index(value: Double?): String =
        if (value == null || value.isNaN()) "--" else String.format(Locale.CHINA, "%,.2f", value)

    /** 涨跌幅：带符号 2 位小数 + `%`。 */
    fun pct(value: Double?): String =
        if (value == null || value.isNaN()) "--" else String.format(Locale.CHINA, "%+.2f%%", value)

    /** 涨跌额：带符号 2 位小数。 */
    fun delta(value: Double?): String =
        if (value == null || value.isNaN()) "--" else String.format(Locale.CHINA, "%+.2f", value)

    /** 带方向箭头（色觉无障碍：颜色之外必须有符号）。 */
    fun pctWithArrow(value: Double?): String = when {
        value == null || value.isNaN() -> "--"
        value > 0 -> "▲ ${pct(value)}"
        value < 0 -> "▼ ${pct(value)}"
        else -> "0.00%"
    }

    /** 金额（元 → 亿 / 万）。 */
    fun amount(value: Double?): String {
        if (value == null || value.isNaN()) return "--"
        val abs = kotlin.math.abs(value)
        return when {
            abs >= 1e12 -> String.format(Locale.CHINA, "%.2f 万亿", value / 1e12)
            abs >= 1e8 -> String.format(Locale.CHINA, "%.2f 亿", value / 1e8)
            abs >= 1e4 -> String.format(Locale.CHINA, "%.2f 万", value / 1e4)
            else -> String.format(Locale.CHINA, "%.0f", value)
        }
    }

    /** 金额带符号（资金流：净流入 +x.xx 亿）。 */
    fun signedAmount(value: Double?): String =
        if (value == null || value.isNaN()) "--"
        else (if (value > 0) "+" else "") + amount(value)

    /** 手数（手 → 万手 / 亿手）。 */
    fun hands(value: Long?): String {
        if (value == null) return "--"
        return when {
            value >= 100_000_000L -> String.format(Locale.CHINA, "%.2f 亿手", value / 1e8)
            value >= 10_000L -> String.format(Locale.CHINA, "%.2f 万手", value / 1e4)
            else -> "$value 手"
        }
    }

    /** 换手率 / 振幅等无符号百分比。 */
    fun plainPct(value: Double?): String =
        if (value == null || value.isNaN()) "--" else String.format(Locale.CHINA, "%.2f%%", value)

    /** 涨跌停价（A 股 10cm/20cm/30cm，四舍五入到分）。 */
    fun limitPrice(prevClose: Double?, limitPct: Int, up: Boolean): Double? {
        if (prevClose == null || prevClose <= 0.0) return null
        val raw = prevClose * (1.0 + (if (up) limitPct else -limitPct) / 100.0)
        return kotlin.math.round(raw * 100.0) / 100.0
    }
}
