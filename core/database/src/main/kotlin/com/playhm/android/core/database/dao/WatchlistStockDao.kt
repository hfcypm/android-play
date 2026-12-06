package com.playhm.android.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.playhm.android.core.database.entity.WatchlistStockEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface WatchlistStockDao {

    @Query("SELECT symbol FROM watchlist_stocks ORDER BY added_at DESC")
    fun observeWatchlistSymbols(): Flow<List<String>>

    @Query("SELECT COUNT(*) FROM watchlist_stocks")
    fun observeCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM watchlist_stocks")
    suspend fun getCount(): Int

    @Query("SELECT EXISTS(SELECT 1 FROM watchlist_stocks WHERE symbol = :symbol)")
    fun observeIsInWatchlist(symbol: String): Flow<Boolean>

    @Query("SELECT EXISTS(SELECT 1 FROM watchlist_stocks WHERE symbol = :symbol)")
    suspend fun isInWatchlist(symbol: String): Boolean

    @Query(
        """
        SELECT * FROM watchlist_stocks
        ORDER BY added_at DESC
        LIMIT :limit OFFSET :offset
        """,
    )
    suspend fun getWatchlistPage(limit: Int, offset: Int): List<WatchlistStockEntity>

    @Query("SELECT * FROM watchlist_stocks WHERE symbol = :symbol LIMIT 1")
    suspend fun getBySymbol(symbol: String): WatchlistStockEntity?

    @Upsert
    suspend fun upsert(entity: WatchlistStockEntity)

    @Upsert
    suspend fun upsertAll(entities: List<WatchlistStockEntity>)

    @Query(
        """
        UPDATE watchlist_stocks
        SET name = CASE WHEN :name != '' THEN :name ELSE name END,
            board = :board,
            last_price = :price,
            last_change = :change,
            last_change_percent = :changePercent
        WHERE symbol = :symbol
        """,
    )
    suspend fun updateQuoteSnapshot(
        symbol: String,
        name: String,
        board: String,
        price: Double,
        change: Double,
        changePercent: Double,
    )

    @Query("DELETE FROM watchlist_stocks WHERE symbol = :symbol")
    suspend fun deleteBySymbol(symbol: String)
}
