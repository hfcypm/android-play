package com.playhm.android.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.playhm.android.core.database.entity.HistoryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface HistoryDao {
    @Query("SELECT * FROM browsing_history ORDER BY visited_at DESC LIMIT :limit")
    fun observeHistory(limit: Int = HISTORY_LIMIT): Flow<List<HistoryEntity>>

    @Query("SELECT * FROM browsing_history ORDER BY visited_at DESC LIMIT :limit")
    suspend fun getHistorySnapshot(limit: Int = HISTORY_LIMIT): List<HistoryEntity>

    @Upsert
    suspend fun upsert(entity: HistoryEntity)

    @Query("DELETE FROM browsing_history WHERE link = :link")
    suspend fun deleteByLink(link: String)

    @Query("DELETE FROM browsing_history")
    suspend fun clearAll()

    @Query(
        """
        DELETE FROM browsing_history
        WHERE link NOT IN (
            SELECT link FROM browsing_history
            ORDER BY visited_at DESC
            LIMIT :maxEntries
        )
        """,
    )
    suspend fun trimToLimit(maxEntries: Int = HISTORY_LIMIT)

    @Transaction
    suspend fun recordVisitAndTrim(entity: HistoryEntity, maxEntries: Int = HISTORY_LIMIT) {
        upsert(entity)
        trimToLimit(maxEntries)
    }

    companion object {
        const val HISTORY_LIMIT = 100
    }
}
