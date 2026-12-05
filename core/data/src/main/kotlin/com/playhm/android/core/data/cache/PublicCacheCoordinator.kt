package com.playhm.android.core.data.cache

import com.playhm.android.core.common.clock.Clock
import com.playhm.android.core.common.error.WanError
import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.common.result.runWanCatching
import com.playhm.android.core.database.dao.ApiCacheDao
import com.playhm.android.core.database.entity.ApiCacheEntity
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

/**
 * Multi-tier public read cache coordinator
 * (1:1 parity with `next-play-hm` 120s `/api/wan` public cache & 5m/2m `unstable_cache`).
 *
 * - Public GET endpoints check fresh Room cache first unless `forceRefresh == true`.
 * - On upstream fetch success, persists payload to Room with explicit TTL & tag.
 * - On upstream transport failure (`NETWORK`/`TIMEOUT`/`SERVER`), falls back to stale Room cache
 *   if available for resilient offline browsing; otherwise propagates the [WanError].
 * - Session-scoped endpoints (`/user/...`, `/lg/...`) NEVER touch this cache.
 */
@Singleton
class PublicCacheCoordinator @Inject constructor(
    private val apiCacheDao: ApiCacheDao,
    private val json: Json,
    private val clock: Clock,
) {
    suspend fun <Dto, Domain> fetchCached(
        cacheKey: String,
        tag: String,
        ttlMillis: Long,
        forceRefresh: Boolean,
        serializer: KSerializer<Dto>,
        networkFetch: suspend () -> Dto,
        mapper: (Dto) -> Domain,
    ): AppResult<Domain> {
        val now = clock.nowMillis()
        val existing = runCatching { apiCacheDao.getByKey(cacheKey) }.getOrNull()

        if (!forceRefresh && existing != null && existing.isFresh(now)) {
            val cachedDto = runCatching {
                json.decodeFromString(serializer, existing.payloadJson)
            }.getOrNull()
            if (cachedDto != null) {
                return AppResult.Success(mapper(cachedDto))
            } else {
                // Corrupted entry — evict immediately (same spirit as WAF non-JSON eviction)
                runCatching { apiCacheDao.evictByKey(cacheKey) }
            }
        }

        val networkResult = runWanCatching { networkFetch() }
        return when (networkResult) {
            is AppResult.Success -> {
                val dto = networkResult.data
                runCatching {
                    apiCacheDao.upsert(
                        ApiCacheEntity(
                            cacheKey = cacheKey,
                            tag = tag,
                            payloadJson = json.encodeToString(serializer, dto),
                            updatedAt = clock.nowMillis(),
                            ttlMillis = ttlMillis,
                        ),
                    )
                }
                AppResult.Success(mapper(dto))
            }
            is AppResult.Error -> {
                // Offline/degraded fallback if stale snapshot exists and is decodable
                if (!forceRefresh && existing != null && networkResult.error.isRetryable) {
                    val staleDto = runCatching {
                        json.decodeFromString(serializer, existing.payloadJson)
                    }.getOrNull()
                    if (staleDto != null) {
                        return AppResult.Success(mapper(staleDto))
                    }
                }
                networkResult
            }
        }
    }

    companion object {
        const val PUBLIC_TTL_MS = 120_000L // 120s (matches PUBLIC_GET_REVALIDATE_SECONDS)
        const val TREE_TTL_MS = 5L * 60_000L // 5 min (matches tree unstable_cache)
        const val TREE_ARTICLES_TTL_MS = 2L * 60_000L // 2 min (matches tree first-screen cache)
    }
}
