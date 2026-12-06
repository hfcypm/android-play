package com.playhm.android.core.data.market

import com.playhm.android.core.common.error.WanError
import com.playhm.android.core.common.error.WanErrorKind
import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.common.result.onError
import com.playhm.android.core.common.result.onSuccess
import javax.inject.Inject
import javax.inject.Singleton
import timber.log.Timber

/**
 * 主源 / 备源路由 + 冷却（`docs/07-ashare-market-design.md` §4.5）。
 *
 * 规则（每一条都能在代码里找到对应注释，评审时请对照）：
 * 1. **主源成功就直接用**，不打备源（省流量）。
 * 2. 主源失败时：
 *    - `NETWORK` / `TIMEOUT` / `SERVER`（可重试的错误）→ **立刻打备源**；
 *    - `PARSE` → 也打备源（说明上游结构变了，备源可能还行）；
 *    - `CLIENT`（403/404/参数错）→ **直接失败，不切源**。参数错是客户端 bug，切到备源会把 bug 藏起来。
 * 3. 冷却：某能力**连续 3 次**失败 → 该能力冷却 **5 分钟**，期间直接走备源（或无备源时抛错）。
 * 4. 冷却状态由 [MarketCapability] 维度维护，不区分具体 secid —— 一个 secid 挂了通常是对应接口整体挂了。
 */
@Singleton
class MarketSourceRouter @Inject constructor() {

    private data class Health(
        var consecutiveFailures: Int = 0,
        var cooldownUntilMillis: Long = 0L,
        var lastError: WanError? = null,
        var lastSuccessAtMillis: Long = 0L,
        var lastCostMs: Long = 0L,
    )

    private val health = mutableMapOf<MarketCapability, Health>()

    suspend fun <T> route(
        capability: MarketCapability,
        primary: suspend () -> T,
        fallback: (suspend () -> T)? = null,
        nowMillis: () -> Long = System::currentTimeMillis,
    ): AppResult<SourceCall<T>> {
        val now = nowMillis()
        val state = health.getOrPut(capability) { Health() }
        val coolingDown = state.cooldownUntilMillis > now

        if (coolingDown && fallback != null) {
            Timber.d("market: %s 冷却中，直接走备源", capability)
            return tryFallback(capability, fallback, nowMillis, state)
        }

        val started = now
        val primaryResult = com.playhm.android.core.common.result.runWanCatching { primary() }

        primaryResult
            .onSuccess {
                state.consecutiveFailures = 0
                state.cooldownUntilMillis = 0L
                state.lastSuccessAtMillis = now
                state.lastCostMs = nowMillis() - started
            }
            .onError { error ->
                state.consecutiveFailures += 1
                state.lastError = error
                if (shouldCooldown(error) && state.consecutiveFailures >= FAILURE_THRESHOLD) {
                    state.cooldownUntilMillis = now + COOLDOWN_MS
                    Timber.w(error, "market: %s 连续失败 %d 次，冷却 %d ms", capability, state.consecutiveFailures, COOLDOWN_MS)
                }
            }

        return when (primaryResult) {
            is AppResult.Success -> AppResult.Success(
                SourceCall(primaryResult.data, MarketSourceName.EASTMONEY, nowMillis() - started),
            )
            is AppResult.Error -> {
                val error = primaryResult.error
                val canFallback = fallback != null && error.kind != WanErrorKind.CLIENT
                if (canFallback) {
                    val result = tryFallback(capability, fallback!!, nowMillis, state)
                    // 备源也挂了 → 把主源的错误抛出去（更有信息量）
                    if (result is AppResult.Success) result else AppResult.Error(error)
                } else {
                    AppResult.Error(error)
                }
            }
        }
    }

    private suspend fun <T> tryFallback(
        capability: MarketCapability,
        fallback: suspend () -> T,
        nowMillis: () -> Long,
        state: Health,
    ): AppResult<SourceCall<T>> {
        val started = nowMillis()
        val result = com.playhm.android.core.common.result.runWanCatching { fallback() }
        if (result is AppResult.Success) {
            state.lastSuccessAtMillis = nowMillis()
            state.lastCostMs = nowMillis() - started
            Timber.i("market: %s 使用备源成功（%d ms）", capability, state.lastCostMs)
        }
        return when (result) {
            is AppResult.Success -> AppResult.Success(
                SourceCall(result.data, MarketSourceName.TENCENT, nowMillis() - started),
            )
            is AppResult.Error -> result
        }
    }

    private fun shouldCooldown(error: WanError): Boolean =
        error.kind == WanErrorKind.NETWORK ||
            error.kind == WanErrorKind.TIMEOUT ||
            error.kind == WanErrorKind.SERVER ||
            error.kind == WanErrorKind.PARSE

    /** Debug 诊断页用：每个能力的健康快照。 */
    fun diagnosticsSnapshot(nowMillis: Long = System.currentTimeMillis()): List<CapabilityHealth> =
        MarketCapability.entries.map { capability ->
            val state = health[capability] ?: Health()
            CapabilityHealth(
                capability = capability,
                consecutiveFailures = state.consecutiveFailures,
                coolingDown = state.cooldownUntilMillis > nowMillis,
                cooldownRemainMs = (state.cooldownUntilMillis - nowMillis).coerceAtLeast(0L),
                lastError = state.lastError,
                lastSuccessAtMillis = state.lastSuccessAtMillis,
                lastCostMs = state.lastCostMs,
            )
        }

    /** 测试用：清空健康状态。 */
    fun reset() = health.clear()

    data class CapabilityHealth(
        val capability: MarketCapability,
        val consecutiveFailures: Int,
        val coolingDown: Boolean,
        val cooldownRemainMs: Long,
        val lastError: WanError?,
        val lastSuccessAtMillis: Long,
        val lastCostMs: Long,
    )

    companion object {
        const val FAILURE_THRESHOLD = 3
        const val COOLDOWN_MS = 5 * 60 * 1000L
    }
}

/** 行情「能力」清单——路由与冷却的粒度。 */
enum class MarketCapability(val label: String, val hasFallback: Boolean) {
    QUOTE_LIST("个股列表", hasFallback = true),
    QUOTE_SNAPSHOT("个股快照", hasFallback = true),
    INDEX_SNAPSHOT("指数快照", hasFallback = true),
    MINUTE("分时", hasFallback = true),
    KLINE("K线", hasFallback = false), // 腾讯 fqkline 可用，但北交所无备源 → 由调用方决定
    ORDER_BOOK("五档盘口", hasFallback = false),
    TICKS("逐笔成交", hasFallback = true),
    FUND_FLOW("资金流", hasFallback = false),
    LIMIT_POOL("涨停池", hasFallback = false),
    BREADTH("涨跌分布", hasFallback = true),
    SECTOR_LIST("板块列表", hasFallback = true),
    SECTOR_DETAIL("板块详情", hasFallback = false),
    MARGIN("两融", hasFallback = false),
    BILLBOARD("龙虎榜/大宗", hasFallback = false),
    KLINE_TENCENT("腾讯K线", hasFallback = false),
}
