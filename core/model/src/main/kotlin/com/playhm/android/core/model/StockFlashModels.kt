package com.playhm.android.core.model

/**
 * Domain models for the 7×24 A-Share Live Flash News module (`A股24小时快讯`).
 */
data class StockFlashItem(
    val id: String,
    val title: String,
    val content: String,
    val publishTime: String,
    val source: String,
    val tags: List<String> = emptyList(),
    val docUrl: String = "",
    val important: Boolean = false,
)

data class StockFlashPage(
    val items: List<StockFlashItem>,
    val nextPage: Int,
    val nextCursor: String,
    val hasMore: Boolean,
    val activeSource: String,
) {
    companion object {
        const val PAGE_SIZE = 30
    }
}
