package com.playhm.android.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Generic HTTP/API JSON cache entity for offline resilience & 120s/5m/1h stale-while-revalidate
 * caching (matching Next.js data cache & `unstable_cache` layers in `next-play-hm`).
 */
@Entity(tableName = "api_cache")
data class ApiCacheEntity(
    @PrimaryKey
    @ColumnInfo(name = "cache_key")
    val cacheKey: String,

    @ColumnInfo(name = "tag")
    val tag: String,

    @ColumnInfo(name = "payload_json")
    val payloadJson: String,

    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,

    @ColumnInfo(name = "ttl_millis")
    val ttlMillis: Long,
) {
    fun isFresh(nowMillis: Long): Boolean = nowMillis - updatedAt <= ttlMillis
}
