package com.playhm.android.feature.market

import android.content.Context
import com.playhm.android.core.designsystem.R as DesignR
import com.playhm.android.core.model.market.Adjust
import com.playhm.android.core.model.market.BoardSegment
import com.playhm.android.core.model.market.ChartMode
import com.playhm.android.core.model.market.KPeriod
import com.playhm.android.core.model.market.MarketModule
import com.playhm.android.core.model.market.MarketSort
import com.playhm.android.core.model.market.SectorKind

/**
 * 行情 UI 文案的**唯一出口**。
 *
 * 为什么不把 `titleRes` 直接挂在 `:core:model` 的枚举上？
 * `core:model` 是**纯 JVM 模块**（`playhm.jvm.library`），引用 `R.string` 会引入 Android 依赖，
 * 直接违反模块边界（CI 里 `:core:model:test` 也会失败）。
 *
 * 因此：枚举里保留中文语义标签（`titleZh`，用于日志/调试/代码可读性），
 * **UI 展示一律走本文件的 `Context.label(...)`**，这样中英双语都能正确显示。
 */
object MarketStrings {

    fun label(context: Context, module: MarketModule): String = context.getString(
        when (module) {
            MarketModule.CSI_ALL -> DesignR.string.market_module_csi_all
            MarketModule.BOARD -> DesignR.string.market_module_board
            MarketModule.CHINEXT -> DesignR.string.market_module_chinext
            MarketModule.STAR -> DesignR.string.market_module_star
            MarketModule.BSE -> DesignR.string.market_module_bse
        },
    )

    fun description(context: Context, module: MarketModule): String = context.getString(
        when (module) {
            MarketModule.CSI_ALL -> DesignR.string.market_module_csi_all_desc
            MarketModule.BOARD -> DesignR.string.market_module_board_desc
            MarketModule.CHINEXT -> DesignR.string.market_module_chinext_desc
            MarketModule.STAR -> DesignR.string.market_module_star_desc
            MarketModule.BSE -> DesignR.string.market_module_bse_desc
        },
    )

    fun label(context: Context, segment: BoardSegment): String = context.getString(
        when (segment) {
            BoardSegment.SH -> DesignR.string.market_segment_sh
            BoardSegment.SZ -> DesignR.string.market_segment_sz
            BoardSegment.BJ -> DesignR.string.market_segment_bj
        },
    )

    fun label(context: Context, kind: SectorKind): String = context.getString(
        when (kind) {
            SectorKind.INDUSTRY -> DesignR.string.market_sector_industry
            SectorKind.CONCEPT -> DesignR.string.market_sector_concept
            SectorKind.REGION -> DesignR.string.market_sector_region
        },
    )

    fun label(context: Context, sort: MarketSort): String = context.getString(
        when (sort) {
            MarketSort.CHANGE -> DesignR.string.market_sort_change
            MarketSort.AMOUNT -> DesignR.string.market_sort_amount
            MarketSort.TURNOVER -> DesignR.string.market_sort_turnover
            MarketSort.FUND_FLOW -> DesignR.string.market_sort_fund_flow
            MarketSort.AMPLITUDE -> DesignR.string.market_sort_amplitude
        },
    )

    fun label(context: Context, mode: ChartMode): String = context.getString(
        when (mode) {
            ChartMode.MINUTE -> DesignR.string.market_chart_mode_minute
            ChartMode.MINUTE_5D -> DesignR.string.market_chart_mode_minute_5d
            ChartMode.KLINE -> DesignR.string.market_chart_mode_kline
        },
    )

    fun label(context: Context, period: KPeriod): String = context.getString(
        when (period) {
            KPeriod.MIN5 -> DesignR.string.market_period_5m
            KPeriod.MIN15 -> DesignR.string.market_period_15m
            KPeriod.MIN30 -> DesignR.string.market_period_30m
            KPeriod.MIN60 -> DesignR.string.market_period_60m
            KPeriod.DAY -> DesignR.string.market_period_day
            KPeriod.WEEK -> DesignR.string.market_period_week
            KPeriod.MONTH -> DesignR.string.market_period_month
        },
    )

    fun label(context: Context, adjust: Adjust): String = context.getString(
        when (adjust) {
            Adjust.NONE -> DesignR.string.market_adjust_none
            Adjust.PRE -> DesignR.string.market_adjust_pre
            Adjust.POST -> DesignR.string.market_adjust_post
        },
    )
}
