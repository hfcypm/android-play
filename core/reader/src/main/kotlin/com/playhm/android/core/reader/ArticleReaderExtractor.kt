package com.playhm.android.core.reader

import com.playhm.android.core.common.clock.Clock
import com.playhm.android.core.common.dispatcher.Dispatcher
import com.playhm.android.core.common.dispatcher.PlayHmDispatchers
import com.playhm.android.core.common.url.UrlPolicy
import com.playhm.android.core.database.dao.ApiCacheDao
import com.playhm.android.core.database.entity.ApiCacheEntity
import com.playhm.android.core.network.di.PlainExternalOkHttp
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.io.IOException
import java.net.InetAddress
import java.net.URI
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import timber.log.Timber

/**
 * 7-gate SSRF-hardened Reader HTML fetcher + 1h Room AST cache
 * (1:1 parity with `next-play-hm/src/app/api/reader/route.ts`).
 *
 * Security gates:
 * 1. `http`/`https` only, no embedded credentials, max URL length 2048
 * 2. Block private/loopback/link-local/CGNAT/metadata hosts
 * 3. Host must match `READER_ALLOWED_HOSTS` allowlist
 * 4. DNS lookup verifies ALL resolved records are public routable addresses (prevents DNS rebinding)
 * 5. Manual redirect following (max 5 hops), re-validating gates 1–4 on every hop
 * 6. Streaming read capped at 3 MB (aborts immediately on overflow)
 * 7. Sanitized AST output (plus UI-side tag/protocol re-verification for defense-in-depth)
 */
fun interface DnsResolver {
    fun resolveAll(hostname: String): List<InetAddress>

    companion object {
        val System: DnsResolver = DnsResolver { host -> InetAddress.getAllByName(host).toList() }
    }
}

sealed interface ReaderExtractResult {
    data class Success(val nodes: List<ReaderNode>) : ReaderExtractResult
    data class Fallback(val reason: String) : ReaderExtractResult
}

interface ArticleReaderExtractor {
    suspend fun extractArticle(url: String, forceRefresh: Boolean = false): ReaderExtractResult
}

@Singleton
class DefaultArticleReaderExtractor @Inject constructor(
    @PlainExternalOkHttp private val okHttpClient: OkHttpClient,
    private val apiCacheDao: ApiCacheDao,
    private val json: Json,
    @Dispatcher(PlayHmDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
    private val clock: Clock,
) : ArticleReaderExtractor {

    internal var dnsResolver: DnsResolver = DnsResolver.System
    internal var allowedHosts: List<String> = UrlPolicy.DEFAULT_READER_ALLOWED_HOSTS

    private val nodeListSerializer = ListSerializer(ReaderNode.serializer())

    override suspend fun extractArticle(url: String, forceRefresh: Boolean): ReaderExtractResult =
        withContext(ioDispatcher) {
            val target = UrlPolicy.parseExternalUrl(url)
                ?: return@withContext ReaderExtractResult.Fallback("invalid url")

            val host = target.host ?: return@withContext ReaderExtractResult.Fallback("missing host")
            if (!UrlPolicy.isReaderHostAllowed(host, allowedHosts)) {
                return@withContext ReaderExtractResult.Fallback("host not allowlisted: $host")
            }

            val normalizedUrl = target.toASCIIString()
            val cacheKey = "reader:$normalizedUrl"
            val now = clock.nowMillis()

            if (!forceRefresh) {
                val cached = runCatching { apiCacheDao.getByKey(cacheKey) }.getOrNull()
                if (cached != null && cached.isFresh(now)) {
                    val decoded = runCatching {
                        json.decodeFromString(nodeListSerializer, cached.payloadJson)
                    }.getOrNull()
                    if (!decoded.isNullOrEmpty()) {
                        return@withContext ReaderExtractResult.Success(decoded)
                    }
                }
            }

            try {
                val (html, finalUrl) = fetchHtmlSafely(target)
                val nodes = ReaderSanitizer.extractFromHtml(html, finalUrl)
                    ?: return@withContext ReaderExtractResult.Fallback("content too short")

                runCatching {
                    apiCacheDao.upsert(
                        ApiCacheEntity(
                            cacheKey = cacheKey,
                            tag = READER_CACHE_TAG,
                            payloadJson = json.encodeToString(nodeListSerializer, nodes),
                            updatedAt = clock.nowMillis(),
                            ttlMillis = READER_CACHE_TTL_MS,
                        ),
                    )
                }

                Timber.tag("wan.reader").i(
                    """{"event":"reader.ok","host":"%s","nodes":%d}""",
                    host,
                    nodes.size,
                )
                ReaderExtractResult.Success(nodes)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Timber.tag("wan.reader").w(
                    """{"event":"reader.fail","host":"%s","reason":"%s"}""",
                    host,
                    t.message ?: t.javaClass.simpleName,
                )
                ReaderExtractResult.Fallback(t.message ?: "reader failed")
            }
        }

    private suspend fun fetchHtmlSafely(initialTarget: URI): Pair<String, String> {
        val deadline = clock.nowMillis() + READER_TIMEOUT_MS
        var current = initialTarget

        for (hop in 0..MAX_REDIRECTS) {
            val host = current.host ?: throw IOException("missing host")
            assertPublicHost(host)

            val remaining = deadline - clock.nowMillis()
            if (remaining <= 0L) {
                throw IOException("timeout")
            }

            val request = Request.Builder()
                .url(current.toASCIIString())
                .header("User-Agent", BROWSER_USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
                .header("Referer", "${current.scheme}://${current.authority}/")
                .get()
                .build()

            val callClient = okHttpClient.newBuilder()
                .callTimeout(remaining, TimeUnit.MILLISECONDS)
                .build()

            val response = callClient.newCall(request).awaitResponse()
            response.use { resp ->
                if (resp.code in 300..399) {
                    val location = resp.header("Location")
                        ?: throw IOException("redirect without location")
                    val resolvedUri = try {
                        current.resolve(location)
                    } catch (_: Exception) {
                        throw IOException("invalid redirect location")
                    }
                    val nextTarget = UrlPolicy.parseExternalUrl(resolvedUri.toASCIIString())
                        ?: throw IOException("redirect to blocked url")
                    val nextHost = nextTarget.host ?: throw IOException("redirect missing host")
                    if (!UrlPolicy.isReaderHostAllowed(nextHost, allowedHosts)) {
                        throw IOException("redirect to a non-allowlisted host: $nextHost")
                    }
                    current = nextTarget
                    return@use
                }

                if (!resp.isSuccessful) {
                    throw IOException("HTTP ${resp.code}")
                }

                val contentType = resp.header("Content-Type").orEmpty()
                if (!contentType.lowercase().contains("html")) {
                    throw IOException("not html: $contentType")
                }

                val html = readHtmlWithCap(resp, READER_MAX_HTML_BYTES)
                return html to current.toASCIIString()
            }
        }

        throw IOException("too many redirects")
    }

    private fun assertPublicHost(hostname: String) {
        if (UrlPolicy.isBlockedHostname(hostname)) {
            throw IOException("blocked host: $hostname")
        }
        if (UrlPolicy.isIpv4(hostname) || UrlPolicy.isIpv6(hostname)) {
            return
        }
        val records = try {
            dnsResolver.resolveAll(hostname)
        } catch (e: Exception) {
            throw IOException("dns lookup failed: $hostname", e)
        }
        if (records.isEmpty() || records.any { UrlPolicy.isPrivateInetAddress(it) }) {
            throw IOException("host resolves to a non-public address: $hostname")
        }
    }

    private fun readHtmlWithCap(response: Response, maxBytes: Long): String {
        val body = response.body ?: return ""
        if (body.contentLength() > maxBytes) {
            throw IOException("document too large")
        }
        val source = body.source()
        val buffer = Buffer()
        var total = 0L
        while (true) {
            val read = source.read(buffer, 8_192L)
            if (read == -1L) break
            total += read
            if (total > maxBytes) {
                buffer.clear()
                throw IOException("document too large")
            }
        }
        val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
        return buffer.readString(charset)
    }

    private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { runCatching { cancel() } }
        enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!cont.isCancelled) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    if (cont.isActive) cont.resume(response) else response.close()
                }
            },
        )
    }

    companion object {
        const val MAX_REDIRECTS = 5
        const val READER_TIMEOUT_MS = 15_000L
        const val READER_MAX_HTML_BYTES = 3L * 1024L * 1024L
        const val READER_CACHE_TTL_MS = 60L * 60L * 1_000L // 1 hour
        const val READER_CACHE_TAG = "reader"

        private const val BROWSER_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ReaderModule {
    @Binds
    @Singleton
    abstract fun bindArticleReaderExtractor(
        impl: DefaultArticleReaderExtractor,
    ): ArticleReaderExtractor
}
