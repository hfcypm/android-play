package com.playhm.android.core.network.client

import com.playhm.android.core.common.clock.Clock
import com.playhm.android.core.common.dispatcher.Dispatcher
import com.playhm.android.core.common.dispatcher.PlayHmDispatchers
import com.playhm.android.core.common.error.WanError
import com.playhm.android.core.common.error.WanErrorKind
import com.playhm.android.core.network.dto.WanEnvelopeDto
import com.playhm.android.core.network.policy.UpstreamPolicy
import com.playhm.android.core.network.policy.WanEndpoints
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.Buffer

/**
 * Production WanAndroid HTTP kernel
 * (1:1 parity with `next-play-hm/src/lib/wan/client.ts`).
 *
 * Guarantees:
 * -Upstream path allowlist check via [UpstreamPolicy.classifyUpstreamPath]
 * - Per-attempt read timeout 15s + total request budget 20s
 * - Idempotent GET retries ONLY on `NETWORK`/`TIMEOUT` errors (max 2 retries, exponential backoff
 *   `500ms * 2^(attempt-1)` + `0..250ms` jitter); POST never retries to prevent duplicate writes
 * - Streaming response body cap (5 MB) — aborts immediately without buffering unbounded payloads
 * - Content-Type / JSON envelope check + `errorCode != 0` normalization to `WanError(BUSINESS)`
 * - Coroutine cancellation propagates directly to `OkHttp Call.cancel()`
 */
data class RawHttpResult(
    val status: Int,
    val ok: Boolean,
    val contentType: String,
    val text: String,
    val attempts: Int,
    val costMs: Long,
)

class WanHttpClient(
    private val okHttpClient: OkHttpClient,
    val json: Json,
    @Dispatcher(PlayHmDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
    private val baseUrl: String = WanEndpoints.BASE_URL,
    private val clock: Clock = Clock.System,
    private val maxUpstreamBytes: Long = MAX_UPSTREAM_BYTES,
    private val totalTimeoutMs: Long = TOTAL_TIMEOUT_MS,
    private val maxGetRetries: Int = MAX_RETRIES,
    private val baseRetryDelayMs: Long = BASE_DELAY_MS,
    private val jitterMaxMs: Long = JITTER_MS,
) {
    suspend fun fetchRaw(
        path: String,
        method: String = "GET",
        form: Map<String, String>? = null,
        jsonBody: String? = null,
        customBaseUrl: String? = null,
        enforceUpstreamAllowlist: Boolean = customBaseUrl == null,
        retriesOverride: Int? = null,
        timeoutMsOverride: Long? = null,
        /**
         * 额外请求头（行情源需要 `Referer` / `User-Agent` 伪装与 `Accept-Encoding`）。
         * 默认空 Map，WanAndroid 业务请求不受影响。
         */
        headers: Map<String, String> = emptyMap(),
        /**
         * 强制响应字符集。为 null 时用 `Content-Type` 里声明的字符集（默认 UTF-8）；
         * 腾讯行情 `qt.gtimg.cn` 返回 GBK 且**不带** charset，必须显式传 `charset("GBK")`。
         */
        charset: java.nio.charset.Charset? = null,
    ): RawHttpResult = withContext(ioDispatcher) {
        if (enforceUpstreamAllowlist) {
            val policy = UpstreamPolicy.classifyUpstreamPath(path)
            if (!policy.allowed) {
                throw WanError(
                    kind = WanErrorKind.CLIENT,
                    code = 403,
                    message = "Blocked upstream path: ${path.substringBefore('?')}",
                )
            }
        }

        val resolvedUrl = buildFullUrl(customBaseUrl ?: baseUrl, path)
        val upperMethod = method.uppercase()
        val isGet = upperMethod == "GET"
        val maxRetries = if (isGet) (retriesOverride ?: maxGetRetries) else 0
        val startedAt = clock.nowMillis()
        val deadline = startedAt + (timeoutMsOverride ?: totalTimeoutMs)
        var lastError: WanError? = null

        for (attempt in 0..maxRetries) {
            if (attempt > 0) {
                val remainingBeforeSleep = deadline - clock.nowMillis()
                if (remainingBeforeSleep <= 0L) {
                    throw lastError ?: WanError.timeout("请求超时（总预算耗尽）")
                }
                val expDelay = (baseRetryDelayMs * 2.0.pow(attempt - 1)).toLong()
                val jitter = if (jitterMaxMs > 0L) Random.nextLong(0L, jitterMaxMs + 1L) else 0L
                val sleepMs = min(expDelay + jitter, remainingBeforeSleep)
                delay(sleepMs)
            }

            val remaining = deadline - clock.nowMillis()
            if (remaining <= 0L) {
                throw lastError ?: WanError.timeout("请求超时（总预算耗尽）")
            }

            try {
                val request = buildRequest(resolvedUrl, upperMethod, form, jsonBody, headers)
                val callClient = if (remaining < READ_TIMEOUT_MS) {
                    okHttpClient.newBuilder()
                        .callTimeout(remaining, java.util.concurrent.TimeUnit.MILLISECONDS)
                        .build()
                } else {
                    okHttpClient
                }

                val response = callClient.newCall(request).awaitResponse()
                response.use { resp ->
                    val bodyText = readBodyWithCap(resp, maxUpstreamBytes, charset)
                    return@withContext RawHttpResult(
                        status = resp.code,
                        ok = resp.isSuccessful,
                        contentType = resp.header("Content-Type").orEmpty(),
                        text = bodyText,
                        attempts = attempt + 1,
                        costMs = (clock.nowMillis() - startedAt).coerceAtLeast(0L),
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (throwable: Throwable) {
                val wanError = WanError.fromThrowable(throwable)
                lastError = wanError
                val canRetry = isGet && wanError.isRetryable && attempt < maxRetries
                if (!canRetry) {
                    throw wanError
                }
            }
        }

        throw lastError ?: WanError.network("请求失败")
    }

    suspend fun <T> requestData(
        serializer: KSerializer<T>,
        path: String,
        method: String = "GET",
        form: Map<String, String>? = null,
    ): T {
        val envelope = requestEnvelope(path = path, method = method, form = form)
        val dataElement = envelope.data
            ?: throw WanError.parse("响应缺少 data 字段: ${path.substringBefore('?')}")
        return try {
            json.decodeFromJsonElement(serializer, dataElement)
        } catch (e: Exception) {
            throw WanError.parse("响应结构不符: ${path.substringBefore('?')} ${e.message}", e)
        }
    }

    suspend fun requestEnvelope(
        path: String,
        method: String = "GET",
        form: Map<String, String>? = null,
        acceptBusinessCodes: Set<Int> = emptySet(),
    ): WanEnvelopeDto {
        val raw = fetchRaw(path = path, method = method, form = form)
        if (!raw.ok) {
            throw WanError.fromStatus(raw.status)
        }

        val envelope = try {
            json.decodeFromString(WanEnvelopeDto.serializer(), raw.text)
        } catch (e: Exception) {
            throw WanError.parse("JSON 解析失败: ${raw.text.take(120)}", e)
        }

        if (envelope.errorCode != WanError.WAN_ERROR_SUCCESS && envelope.errorCode !in acceptBusinessCodes) {
            throw WanError.business(envelope.errorCode, envelope.errorMsg)
        }
        return envelope
    }

    fun <T> decodeElement(serializer: KSerializer<T>, element: JsonElement?, pathHint: String): T {
        if (element == null) {
            throw WanError.parse("响应缺少 data 字段: $pathHint")
        }
        return try {
            json.decodeFromJsonElement(serializer, element)
        } catch (e: Exception) {
            throw WanError.parse("响应结构不符: $pathHint ${e.message}", e)
        }
    }

    private fun buildFullUrl(root: String, path: String): String {
        val normalizedRoot = root.trimEnd('/')
        val normalizedPath = if (path.startsWith('/')) path else "/$path"
        val full = "$normalizedRoot$normalizedPath"
        if (full.toHttpUrlOrNull() == null) {
            throw WanError(WanErrorKind.CLIENT, 400, "非法请求地址: $path")
        }
        return full
    }

    private fun buildRequest(
        url: String,
        method: String,
        form: Map<String, String>?,
        jsonBody: String?,
        headers: Map<String, String> = emptyMap(),
    ): Request {
        val builder = Request.Builder().url(url)
        headers.forEach { (name, value) -> builder.header(name, value) }
        when {
            method == "GET" -> builder.get()
            form != null -> {
                val formBody = FormBody.Builder().apply {
                    form.forEach { (k, v) -> add(k, v) }
                }.build()
                builder.method(method, formBody)
            }
            jsonBody != null -> {
                builder.method(method, jsonBody.toRequestBody(JSON_MEDIA_TYPE))
            }
            else -> {
                builder.method(method, "".toRequestBody(null))
            }
        }
        return builder.build()
    }

    private fun readBodyWithCap(
        response: Response,
        maxBytes: Long,
        overrideCharset: java.nio.charset.Charset? = null,
    ): String {
        val body = response.body ?: return ""
        val declaredLength = body.contentLength()
        if (declaredLength > maxBytes) {
            throw WanError(
                kind = WanErrorKind.SERVER,
                code = -1,
                message = "上游响应过大（>$maxBytes 字节）",
            )
        }

        val source = body.source()
        val buffer = Buffer()
        var totalRead = 0L
        while (true) {
            val read = source.read(buffer, STREAM_CHUNK_SIZE)
            if (read == -1L) break
            totalRead += read
            if (totalRead > maxBytes) {
                buffer.clear()
                throw WanError(
                    kind = WanErrorKind.SERVER,
                    code = -1,
                    message = "上游响应过大（>$maxBytes 字节）",
                )
            }
        }
        val charset = overrideCharset
            ?: body.contentType()?.charset(Charsets.UTF_8)
            ?: Charsets.UTF_8
        return buffer.readString(charset)
    }

    private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation {
            runCatching { cancel() }
        }
        enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!cont.isCancelled) {
                        cont.resumeWithException(e)
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    if (cont.isActive) {
                        cont.resume(response)
                    } else {
                        response.close()
                    }
                }
            },
        )
    }

    companion object {
        const val READ_TIMEOUT_MS = 15_000L
        const val CONNECT_TIMEOUT_MS = 10_000L
        const val TOTAL_TIMEOUT_MS = 20_000L
        const val MAX_RETRIES = 2
        const val BASE_DELAY_MS = 500L
        const val JITTER_MS = 250L
        const val MAX_UPSTREAM_BYTES = 5L * 1024L * 1024L
        private const val STREAM_CHUNK_SIZE = 8_192L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
