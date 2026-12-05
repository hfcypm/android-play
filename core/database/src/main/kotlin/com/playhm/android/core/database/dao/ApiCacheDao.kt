package com.playhm.android.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.playhm.android.core.database.entity.ApiCacheEntity

@Dao
interface ApiCacheDao {
    @Query("SELECT * FROM api_cache WHERE cache_key = :cacheKey LIMIT 1")
    suspend fun getByKey(cacheKey: String): ApiCacheEntity?

    @Upsert
    suspend fun upsert(entry: ApiCacheEntity)

    @Query("DELETE FROM api_cache WHERE cache_key = :cacheKey")
    suspend fun evictByKey(cacheKey: String)

    @Query("DELETE FROM api_cache WHERE tag = :tag")
    suspend fun evictByTag(tag: String)

    @Query("DELETE FROM api_cache WHERE (:nowMillis - updated_at) > :maxStaleMillis")
    suspend fun pruneExpired(nowMillis: Long, maxStaleMillis: Long)
}
