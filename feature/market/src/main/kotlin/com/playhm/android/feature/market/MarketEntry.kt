package com.playhm.android.feature.market

import android.content.Context

/**
 * 行情模块的「入口契约」，由 `:app` 在 `PlayHmApplication.onCreate` 里赋值。
 *
 * ## 为什么用静态 hook 而不是 Hilt / 接口注入？
 *
 * 1. `:feature:lab` 的索引页需要在**不依赖 `:feature:market`** 的前提下挂一张「A 股行情」卡片
 *    （否则 lab → market → lab 横向依赖会成环）。
 * 2. `smoke-07` 会遍历 `LabTool.entries` 并断言每个工具页 `containerLabScreen.childCount == 1`；
 *    把行情塞进 `LabTool` 会让这个断言覆盖到需要网络的页面，故 **不加入枚举**，
 *    而是作为静态卡片 + 本 hook 跳转。
 *
 * 这跟 `TreeDetailActivity.articleOpener` 是同一套模式（`PlayHmApplication` 里赋值）。
 */
interface MarketEntry {
    /** 打开行情 Hub（沪/深/京/板块/创业/科创/北交所 六张模块卡）。 */
    fun openHub(context: Context)

    /** 直接打开某个模块的榜单页（深链 / 测试用）。 */
    fun openModule(context: Context, moduleKey: String)
}
