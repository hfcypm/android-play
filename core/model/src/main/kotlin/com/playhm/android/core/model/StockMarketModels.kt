package com.playhm.android.core.model

/**
 * Domain models for A-Share stock search, real-time order-book quote, intraday minute trend,
 * and forward-adjusted (QFQ) K-line charts (`A股搜索 & 个股行情详情`).
 */
enum class StockMarketBoard(
    val prefix: String,
    val labelZh: String,
    val labelEn: String,
) {
    SH_MAIN("sh", "沪A", "SH"),
    SH_STAR("sh", "科创", "STAR"),
    SZ_MAIN("sz", "深A", "SZ"),
    SZ_CHINEXT("sz", "创业", "ChiNext"),
    BJ("bj", "北证", "BSE"),
    INDEX("sh", "指数", "INDEX"),
    ETF("sh", "ETF", "ETF"),
}

enum class StockChartPeriod(
    val apiCode: String,
) {
    INTRADAY_1D("1d"),
    INTRADAY_5D("5d"),
    KLINE_DAY("day"),
    KLINE_WEEK("week"),
    KLINE_MONTH("month"),
}

data class StockSearchCandidate(
    val symbol: String, // normalized e.g. "sh600519", "sz000001", "bj830799"
    val code: String, // 6-digit code e.g. "600519"
    val name: String,
    val pinyin: String = "",
    val board: StockMarketBoard = StockMarketBoard.SH_MAIN,
    val price: Double? = null,
    val change: Double? = null,
    val changePercent: Double? = null,
) {
    val displayCode: String
        get() = "${symbol.take(2).uppercase()}.$code"
}

data class OrderBookLevel(
    val level: Int, // 1..5
    val price: Double,
    val volumeHands: Long,
)

data class StockQuoteDetail(
    val symbol: String,
    val code: String,
    val name: String,
    val board: StockMarketBoard,
    val price: Double,
    val prevClose: Double,
    val open: Double,
    val high: Double,
    val low: Double,
    val change: Double,
    val changePercent: Double,
    val volumeHands: Long,
    val amountYuan: Double,
    val turnoverRate: Double?,
    val amplitude: Double?,
    val volumeRatio: Double?,
    val peTtm: Double?,
    val pb: Double?,
    val totalMarketCapYi: Double?,
    val floatMarketCapYi: Double?,
    val limitUp: Double?,
    val limitDown: Double?,
    val outerVolumeHands: Long = 0L,
    val innerVolumeHands: Long = 0L,
    val bidLevels: List<OrderBookLevel> = emptyList(), // Buy 1 -> Buy 5
    val askLevels: List<OrderBookLevel> = emptyList(), // Ask 1 -> Ask 5
    val updateTime: String = "",
    val source: String = "",
    val isIndex: Boolean = false,
) {
    val displayCode: String
        get() = "${symbol.take(2).uppercase()}.$code"
}

data class StockIntradayPoint(
    val time: String, // "09:30" or "09-30 09:30"
    val price: Double,
    val avgPrice: Double,
    val volumeHands: Long, // per-minute delta volume in hands (手)
    val amountYuan: Double = 0.0,
)

data class StockIntradaySeries(
    val symbol: String,
    val prevClose: Double,
    val points: List<StockIntradayPoint>,
    val days: Int = 1,
    val source: String = "",
)

data class StockCandleBar(
    val date: String, // "2026-12-04"
    val open: Double,
    val close: Double,
    val high: Double,
    val low: Double,
    val volumeHands: Long,
    val amountYuan: Double = 0.0,
    val changePercent: Double? = null,
    val turnoverRate: Double? = null,
    val ma5: Double? = null,
    val ma10: Double? = null,
    val ma20: Double? = null,
)

data class StockKlineSeries(
    val symbol: String,
    val period: StockChartPeriod,
    val bars: List<StockCandleBar>,
    val source: String = "",
)

/**
 * Local database watchlist item (`自选股`) sorted by [addedAt] descending so newly added
 * watchlist stocks always appear at index 0 (first position), with optional cached live quote
 * fields updated via 30-per-page batch quote refreshes.
 */
data class WatchlistStockItem(
    val symbol: String, // normalized e.g. "sh600519"
    val code: String, // 6-digit e.g. "600519"
    val name: String,
    val board: StockMarketBoard = StockMarketBoard.SH_MAIN,
    val price: Double? = null,
    val change: Double? = null,
    val changePercent: Double? = null,
    val addedAt: Long = 0L,
) {
    val displayCode: String
        get() = "${symbol.take(2).uppercase()}.$code"

    companion object {
        const val PAGE_SIZE: Int = 30
    }
}

data class WatchlistStockPage(
    val items: List<WatchlistStockItem>,
    val page: Int,
    val pageSize: Int = WatchlistStockItem.PAGE_SIZE,
    val totalCount: Int,
    val hasMore: Boolean,
)

