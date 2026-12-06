package com.playhm.android.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.playhm.android.core.model.StockMarketBoard
import com.playhm.android.core.model.WatchlistStockItem

/**
 * Local Room entity storing user A-Share watchlist stocks (`自选股`).
 *
 * Indexed on [addedAt] descending so newly added stocks rank at the top (first position)
 * and 30-per-page offset queries execute efficiently.
 */
@Entity(
    tableName = "watchlist_stocks",
    indices = [
        Index(value = ["added_at"]),
    ],
)
data class WatchlistStockEntity(
    @PrimaryKey
    @ColumnInfo(name = "symbol")
    val symbol: String,

    @ColumnInfo(name = "code")
    val code: String,

    @ColumnInfo(name = "name")
    val name: String,

    @ColumnInfo(name = "board")
    val board: String,

    @ColumnInfo(name = "last_price")
    val lastPrice: Double? = null,

    @ColumnInfo(name = "last_change")
    val lastChange: Double? = null,

    @ColumnInfo(name = "last_change_percent")
    val lastChangePercent: Double? = null,

    @ColumnInfo(name = "added_at")
    val addedAt: Long,
) {
    fun asExternalModel(): WatchlistStockItem {
        val resolvedBoard = StockMarketBoard.entries.firstOrNull { it.name == board }
            ?: StockMarketBoard.SH_MAIN
        return WatchlistStockItem(
            symbol = symbol,
            code = code,
            name = name,
            board = resolvedBoard,
            price = lastPrice,
            change = lastChange,
            changePercent = lastChangePercent,
            addedAt = addedAt,
        )
    }
}
