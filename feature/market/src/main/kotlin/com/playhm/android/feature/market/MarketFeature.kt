package com.playhm.android.feature.market

import android.content.Context
import com.playhm.android.feature.market.board.MarketBoardActivity
import com.playhm.android.feature.market.hub.MarketHubActivity

/**
 * `:app` 里注册的默认 [MarketEntry] 实现。
 *
 * 所有的 Activity 都在 **`app/src/main/AndroidManifest.xml`** 注册（本 feature 模块没有独立 manifest）。
 */
class DefaultMarketEntry : MarketEntry {
    override fun openHub(context: Context) {
        context.startActivity(MarketHubActivity.createIntent(context))
    }

    override fun openModule(context: Context, moduleKey: String) {
        context.startActivity(MarketBoardActivity.createIntent(context, moduleKey))
    }
}

/** Activity 之间传递模块 key 的常量。 */
object MarketExtras {
    const val EXTRA_MODULE_KEY = "extra_market_module"
    const val EXTRA_SEC_ID = "extra_market_sec_id"
    const val EXTRA_SEC_NAME = "extra_market_sec_name"
    const val EXTRA_SECTOR_CODE = "extra_market_sector_code"
    const val EXTRA_SECTOR_NAME = "extra_market_sector_name"
}
