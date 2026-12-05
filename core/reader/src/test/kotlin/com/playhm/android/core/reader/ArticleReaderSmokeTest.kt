package com.playhm.android.core.reader

import com.playhm.android.core.common.clock.Clock
import com.playhm.android.core.database.dao.ApiCacheDao
import com.playhm.android.core.database.entity.ApiCacheEntity
import java.net.InetAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class SmokeMemoryCacheDao : ApiCacheDao {
    val entries = mutableMapOf<String, ApiCacheEntity>()
    override suspend fun getByKey(cacheKey: String): ApiCacheEntity? = entries[cacheKey]
    override suspend fun upsert(entry: ApiCacheEntity) {
        entries[entry.cacheKey] = entry
    }
    override suspend fun evictByKey(cacheKey: String) {
        entries.remove(cacheKey)
    }
    override suspend fun evictByTag(tag: String) {
        entries.entries.removeIf { it.value.tag == tag }
    }
    override suspend fun pruneExpired(nowMillis: Long, maxStaleMillis: Long) = Unit
}

/**
 * End-to-end 7-gate SSRF & HTML extraction smoke test against [MockWebServer].
 */
class ArticleReaderSmokeTest {

    private lateinit var server: MockWebServer
    private lateinit var cacheDao: SmokeMemoryCacheDao

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        cacheDao = SmokeMemoryCacheDao()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun createExtractor(dnsResolver: DnsResolver): DefaultArticleReaderExtractor {
        val loopback = InetAddress.getByName("127.0.0.1")
        // Route test hostname sockets to local MockWebServer while DefaultArticleReaderExtractor
        // independently validates public vs private IPs through its own DnsResolver gate.
        val okHttp = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .dns(
                object : Dns {
                    override fun lookup(hostname: String): List<InetAddress> = listOf(loopback)
                },
            )
            .build()

        return DefaultArticleReaderExtractor(
            okHttpClient = okHttp,
            apiCacheDao = cacheDao,
            json = Json { ignoreUnknownKeys = true },
            ioDispatcher = Dispatchers.IO,
            clock = Clock.System,
        ).apply {
            this.dnsResolver = dnsResolver
        }
    }

    @Test
    fun `smoke - extracts clean AST over HTTP, caches in Room, and blocks SSRF redirect to private IP`() = runTest {
        val publicIp = InetAddress.getByName("93.184.216.34")
        val privateIp = InetAddress.getByName("169.254.169.254")
        val port = server.port

        val extractor = createExtractor { host ->
            when (host) {
                "www.wanandroid.com", "juejin.cn" -> listOf(publicIp)
                "metadata.wanandroid.com" -> listOf(privateIp)
                else -> listOf(publicIp)
            }
        }

        val longParagraph = "Clean Architecture on Android with Kotlin + XML ViewBinding keeps UI fast and testable. ".repeat(5)
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "text/html; charset=utf-8")
                .setBody(
                    """
                    <html><body><article>
                      <h1>PlayHM Reader Smoke</h1>
                      <script>alert('xss')</script>
                      <p>$longParagraph</p>
                    </article></body></html>
                    """.trimIndent(),
                ),
        )

        val url = "http://www.wanandroid.com:$port/blog/show/100"
        val first = extractor.extractArticle(url, forceRefresh = false)
        assertTrue(first is ReaderExtractResult.Success)
        assertEquals(1, server.requestCount)

        // Second call hits 1-hour Room AST cache without touching MockWebServer
        val cached = extractor.extractArticle(url, forceRefresh = false)
        assertTrue(cached is ReaderExtractResult.Success)
        assertEquals(1, server.requestCount)

        // Redirect hop to a subdomain resolving to 169.254.169.254 MUST be blocked by SSRF gate 4/5
        server.enqueue(
            MockResponse()
                .setResponseCode(302)
                .addHeader("Location", "http://metadata.wanandroid.com:$port/latest/meta-data"),
        )
        val ssrfAttempt = extractor.extractArticle(
            "http://www.wanandroid.com:$port/redirect-ssrf",
            forceRefresh = true,
        )
        assertTrue(ssrfAttempt is ReaderExtractResult.Fallback)
        assertEquals(2, server.requestCount) // Never followed the blocked second hop!
    }
}
