package com.playhm.android.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.playhm.android.core.model.HistoryEntry

/**
 * Local browsing history entity (`playhm:history` in `next-play-hm/src/lib/history.ts`).
 *
 * Primary key is normalized `link` so revisiting the same article deduplicates and bumps
 * `visitedAt` to the top.
 */
@Entity(tableName = "browsing_history")
data class HistoryEntity(
    @PrimaryKey
    @ColumnInfo(name = "link")
    val link: String,

    @ColumnInfo(name = "title")
    val title: String,

    @ColumnInfo(name = "visited_at")
    val visitedAt: Long,
) {
    fun asExternalModel(): HistoryEntry = HistoryEntry(
        link = link,
        title = title,
        visitedAt = visitedAt,
    )
}
