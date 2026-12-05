package com.playhm.android.core.data.cache

import com.playhm.android.core.common.clock.Clock
import com.playhm.android.core.common.error.WanError
import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.database.dao.ApiCacheDao
import com.playhm.android.core.database.entity.ApiCacheEntity
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class InMemoryApiCacheDao : ApiCacheDao {
    val map = mutableMapOf<String, ApiCacheEntity>()

    override suspend fun getByKey(cacheKey: String): ApiCacheEntity? = map[cacheKey]

    override suspend fun upsert(entry: ApiCacheEntity) {
        map[entry.cacheKey] = entry
    }

    override suspend fun evictByKey(cacheKey: String) {
        map.remove(cacheKey)
    }

    override suspend fun evictByTag(tag: String) {
        val keys = map.filterValues { it.tag == tag }.keys.toList()
        keys.forEach { map.remove(it) }
    }

    override suspend fun pruneExpired(nowMillis: Long, maxStaleMillis: Long) {
        val keys = map.filterValues { (nowMillis - it.updatedAt) > maxStaleMillis }.keys.toList()
        keys.forEach { map.remove(it) }
    }
}

class PublicCacheCoordinatorTest {

    @Test
    fun `fetchCached serves fresh cache falls back to stale on transport error and evicts corrupted json`() = runTest {
        val dao = InMemoryApiCacheDao()
        var now = 1_000_000L
        val coordinator = PublicCacheCoordinator(
            apiCacheDao = dao,
            json = Json { ignoreUnknownKeys = true },
            clock = Clock { now },
        )

        var networkHits = 0
        // 1. Cold miss populates Room cache
        val first = coordinator.fetchCached(
            cacheKey = "wan:/banner/json",
            tag = "wan:banner",
            ttlMillis = 120_000L,
            forceRefresh = false,
            serializer = String.serializer(),
            networkFetch = {
                networkHits += 1
                "payload-v1"
            },
            mapper = { it.uppercase() },
        )
        assertEquals(AppResult.Success("PAYLOAD-V1"), first)
        assertEquals(1, networkHits)

        // 2. Within TTL serves from Room without touching network
        now += 60_000L
        val hit = coordinator.fetchCached(
            cacheKey = "wan:/banner/json",
            tag = "wan:banner",
            ttlMillis = 120_000L,
            forceRefresh = false,
            serializer = String.serializer(),
            networkFetch = {
                networkHits += 1
                "payload-v2"
            },
            mapper = { it.uppercase() },
        )
        assertEquals(AppResult.Success("PAYLOAD-V1"), hit)
        assertEquals(1, networkHits)

        // 3. Past TTL + transient NETWORK error falls back to stale cached snapshot
        now += 120_000L
        val staleFallback = coordinator.fetchCached(
            cacheKey = "wan:/banner/json",
            tag = "wan:banner",
            ttlMillis = 120_000L,
            forceRefresh = false,
            serializer = String.serializer(),
            networkFetch = { throw WanError.network("offline") },
            mapper = { it.uppercase() },
        )
        assertEquals(AppResult.Success("PAYLOAD-V1"), staleFallback)

        // 4. Corrupted JSON entry is evicted immediately and re-fetched
        dao.upsert(
            ApiCacheEntity(
                cacheKey = "wan:/corrupt",
                tag = "wan:test",
                payloadJson = "{not-a-json-string",
                updatedAt = now,
                ttlMillis = 120_000L,
            ),
        )
        val recovered = coordinator.fetchCached(
            cacheKey = "wan:/corrupt",
            tag = "wan:test",
            ttlMillis = 120_000L,
            forceRefresh = false,
            serializer = Int.serializer(),
            networkFetch = { 42 },
            mapper = { it * 2 },
        )
        assertEquals(AppResult.Success(84), recovered)

        // 5. Non-retryable client error without cache propagates error
        dao.evictByKey("wan:/corrupt")
        val clientErr = coordinator.fetchCached(
            cacheKey = "wan:/corrupt",
            tag = "wan:test",
            ttlMillis = 120_000L,
            forceRefresh = false,
            serializer = Int.serializer(),
            networkFetch = { throw WanError.fromStatus(404) },
            mapper = { it },
        )
        assertTrue(clientErr is AppResult.Error)
        assertNull(dao.getByKey("wan:/corrupt"))
    }
}
