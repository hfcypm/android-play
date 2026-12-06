package com.playhm.android.core.model.market

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * A 股交易时段判定（北京时间，纯 JVM，可在单元测试里注入固定时间）。
 *
 * 规则：
 * - 交易日：周一至周五（**不含节假日**；节假日由上游停更自然体现，客户端不内置日历——
 *   见 `docs/07-ashare-market-design.md` §3「不做农历/交易所日历」）。
 * - 集合竞价：09:15–09:25；连续竞价：09:30–11:30、13:00–15:00。
 * - 收盘集合竞价：14:57–15:00（深市）。
 */
object TradingCalendar {

    /** 北京时间（A 股唯一的官方时区，永远不要用设备时区）。 */
    val ZONE: ZoneId = ZoneId.of("Asia/Shanghai")

    val MARKET_OPEN: LocalTime = LocalTime.of(9, 30)
    val MORNING_CLOSE: LocalTime = LocalTime.of(11, 30)
    val AFTERNOON_OPEN: LocalTime = LocalTime.of(13, 0)
    val MARKET_CLOSE: LocalTime = LocalTime.of(15, 0)
    val AUCTION_OPEN: LocalTime = LocalTime.of(9, 15)

    fun nowMillis(): Long = System.currentTimeMillis()

    fun toLocal(millis: Long): LocalDateTime =
        LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(millis), ZONE)

    /** 是否周末（节假日无法判断，见 KDoc）。 */
    fun isWeekend(date: LocalDate): Boolean =
        date.dayOfWeek.value == 6 || date.dayOfWeek.value == 7

    /** 今天是否「可能的交易日」。 */
    fun isTradingDay(millis: Long = nowMillis()): Boolean = !isWeekend(toLocal(millis).toLocalDate())

    /** 是否在连续竞价时段（09:30–11:30、13:00–15:00）。 */
    fun isContinuousTrading(millis: Long = nowMillis()): Boolean {
        val dt = toLocal(millis)
        if (isWeekend(dt.toLocalDate())) return false
        val t = dt.toLocalTime()
        val morning = !t.isBefore(MARKET_OPEN) && t.isBefore(MORNING_CLOSE)
        // 必须是 isBefore 的否定（t >= 13:00）；之前误写成 !isAfter（t <= 13:00），
        // 导致整个下午（13:00–15:00）都被判成非交易时段 —— 盘中轮询与短 TTL 全部失效。
        val afternoon = !t.isBefore(AFTERNOON_OPEN) && t.isBefore(MARKET_CLOSE)
        return morning || afternoon
    }

    /** 是否在交易时段（含集合竞价）。 */
    fun isInSession(millis: Long = nowMillis()): Boolean {
        val dt = toLocal(millis)
        if (isWeekend(dt.toLocalDate())) return false
        val t = dt.toLocalTime()
        return !t.isBefore(AUCTION_OPEN) && t.isBefore(MARKET_CLOSE)
    }

    /** 今天是否已经收盘（用于「盘后只拉一次」的缓存策略）。 */
    fun isAfterClose(millis: Long = nowMillis()): Boolean {
        val dt = toLocal(millis)
        if (isWeekend(dt.toLocalDate())) return true
        return !dt.toLocalTime().isBefore(MARKET_CLOSE)
    }

    /** 下一个交易日的 09:30（跳过周末，不含节假日）。 */
    fun nextOpenMillis(millis: Long = nowMillis()): Long {
        var date = toLocal(millis).toLocalDate()
        do {
            date = date.plusDays(1)
        } while (isWeekend(date))
        return LocalDateTime.of(date, MARKET_OPEN).atZone(ZONE).toInstant().toEpochMilli()
    }

    /** `yyyy-MM-dd`（北京时间），数据中心接口的 `filter=(TRADE_DATE='…')` 用。 */
    fun todayDateString(millis: Long = nowMillis()): String =
        toLocal(millis).toLocalDate().toString()
}
