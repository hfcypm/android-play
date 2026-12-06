package com.playhm.android.core.data.market

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 行情请求节流器（`docs/07-ashare-market-design.md` §6.3）。
 *
 * 东财社区实测阈值：单 IP 每秒 > 5 次 / 并发 ≥ 10 / 每分钟 ≥ 200 次 → 临时封 IP（严重时 20h+）。
 * 因此：
 * - **最小间隔 220ms**（约 4.5 次/秒）；
 * - **每分钟上限 120 次**（留一半余量）；
 * - 所有行情请求（东财 + 腾讯）共用同一个令牌桶 —— 它们是同一个出口 IP。
 *
 * 实现刻意做成 **suspend（排队等待）**而不是「超限即抛异常」：行情页滚到底加载下一页时，
 * 用户期待的是「稍微慢一点」而不是一个红色错误。
 */
@Singleton
class MarketRateLimiter @Inject constructor() {

    private val mutex = Mutex()
    private var lastRequestAt = 0L
    private val recentTimestamps = ArrayDeque<Long>()

    suspend fun acquire() {
        while (true) {
            val waitMs = mutex.withLock { reserveSlot() }
            if (waitMs <= 0L) return
            delay(waitMs)
        }
    }

    /** 返回需要等待的毫秒数；0 表示已经拿到槽位。 */
    private fun reserveSlot(): Long {
        val now = System.currentTimeMillis()
        pruneOlderThan(now - ONE_MINUTE_MS)

        if (recentTimestamps.size >= MAX_PER_MINUTE) {
            val oldest = recentTimestamps.first()
            return (oldest + ONE_MINUTE_MS - now).coerceAtLeast(MIN_INTERVAL_MS)
        }

        val earliest = lastRequestAt + MIN_INTERVAL_MS
        if (now < earliest) {
            return earliest - now
        }

        lastRequestAt = now
        recentTimestamps.addLast(now)
        return 0L
    }

    private fun pruneOlderThan(threshold: Long) {
        while (recentTimestamps.isNotEmpty() && recentTimestamps.first() < threshold) {
            recentTimestamps.removeFirst()
        }
    }

    /** 测试用：重置状态。 */
    fun reset() {
        lastRequestAt = 0L
        recentTimestamps.clear()
    }

    /** 最近一分钟的调用次数（Debug 诊断页用）。 */
    fun recentCount(): Int {
        pruneOlderThan(System.currentTimeMillis() - ONE_MINUTE_MS)
        return recentTimestamps.size
    }

    companion object {
        const val MIN_INTERVAL_MS = 220L
        const val MAX_PER_MINUTE = 120
        private const val ONE_MINUTE_MS = 60_000L
    }
}

/**
 * 一次「能力调用」的结果包装：记录耗时与是否走到备源，便于 Debug 诊断与冷却判定。
 */
data class SourceCall<T>(
    val value: T,
    val source: MarketSourceName,
    val costMs: Long,
) {
    fun <R> map(block: (T) -> R): SourceCall<R> = SourceCall(block(value), source, costMs)
}

enum class MarketSourceName(val label: String) {
    EASTMONEY("东方财富"),
    TENCENT("腾讯"),
    LOCAL("本地计算"),
    CACHE("缓存"),
}
