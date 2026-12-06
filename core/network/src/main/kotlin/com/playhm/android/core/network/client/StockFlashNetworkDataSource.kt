package com.playhm.android.core.network.client

import com.playhm.android.core.common.dispatcher.Dispatcher
import com.playhm.android.core.common.dispatcher.PlayHmDispatchers
import com.playhm.android.core.common.error.WanError
import com.playhm.android.core.common.error.WanErrorKind
import com.playhm.android.core.model.StockFlashItem
import com.playhm.android.core.model.StockFlashPage
import com.playhm.android.core.network.di.PlainExternalOkHttp
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * Dual-source 7×24 A-Share Live Flash News network client (zero API key, session-isolated):
 *
 * 1. **Primary**: Sina Finance 7×24 A-Share Live Telegraph (`zhibo_id=152`, `tag_id=10` A股频道,
 *    `page_size=30`).
 * 2. **Automatic Failover**: EastMoney 7×24 FastNews (`fastColumn=102`, `pageSize=30`,
 *    `sortEnd` cursor watermark).
 */
@Singleton
class StockFlashNetworkDataSource internal constructor(
    private val httpClient: OkHttpClient,
    private val json: Json,
    private val ioDispatcher: CoroutineDispatcher,
    private val sinaBaseUrl: String,
    private val eastMoneyBaseUrl: String,
) {

    @Inject
    constructor(
        @PlainExternalOkHttp plainHttpClient: OkHttpClient,
        json: Json,
        @Dispatcher(PlayHmDispatchers.IO) ioDispatcher: CoroutineDispatcher,
    ) : this(
        httpClient = plainHttpClient.newBuilder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(10_000L, TimeUnit.MILLISECONDS)
            .readTimeout(12_000L, TimeUnit.MILLISECONDS)
            .build(),
        json = json,
        ioDispatcher = ioDispatcher,
        sinaBaseUrl = SINA_BASE_URL,
        eastMoneyBaseUrl = EAST_MONEY_BASE_URL,
    )

    suspend fun fetchFlashPage(
        page: Int,
        cursor: String,
        pageSize: Int = StockFlashPage.PAGE_SIZE,
    ): StockFlashPage = withContext(ioDispatcher) {
        val safePage = page.coerceAtLeast(1)
        val safeSize = pageSize.coerceIn(1, 100)

        // If pagination already switched onto EastMoney's cursor stream, stay consistent on EastMoney
        if (cursor.startsWith(CURSOR_PREFIX_EM)) {
            val rawSortEnd = cursor.removePrefix(CURSOR_PREFIX_EM)
            return@withContext fetchFromEastMoney(
                page = safePage,
                sortEnd = rawSortEnd,
                pageSize = safeSize,
            )
        }

        val primaryAttempt = runCatching {
            fetchFromSina(page = safePage, pageSize = safeSize)
        }
        val primaryPage = primaryAttempt.getOrNull()
        if (primaryPage != null && primaryPage.items.isNotEmpty()) {
            return@withContext primaryPage
        }

        // Seamless automatic failover to EastMoney 7x24 FastNews
        val fallbackAttempt = runCatching {
            fetchFromEastMoney(page = safePage, sortEnd = "", pageSize = safeSize)
        }
        fallbackAttempt.getOrElse { fallbackErr ->
            val rootErr = primaryAttempt.exceptionOrNull() ?: fallbackErr
            if (rootErr is CancellationException) throw rootErr
            if (rootErr is WanError) throw rootErr
            throw WanError(
                kind = WanErrorKind.NETWORK,
                code = -1,
                message = rootErr.message ?: "7x24 flash news upstream unreachable",
            )
        }
    }

    private suspend fun fetchFromSina(page: Int, pageSize: Int): StockFlashPage {
        val url = sinaBaseUrl.toHttpUrl().newBuilder()
            .addPathSegments("api/zhibo/feed")
            .addQueryParameter("page", page.toString())
            .addQueryParameter("page_size", pageSize.toString())
            .addQueryParameter("zhibo_id", "152")
            .addQueryParameter("tag_id", "10") // 10 = A股频道
            .addQueryParameter("dire", "f")
            .addQueryParameter("dpc", "1")
            .build()

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", DESKTOP_UA)
            .header("Referer", "https://finance.sina.com.cn/7x24/?tag=10")
            .header("Accept", "application/json, text/javascript, */*; q=0.01")
            .get()
            .build()

        val rawBody = executeGet(request)
        return parseSinaFeedPayload(rawBody, page = page, pageSize = pageSize, json = json)
    }

    private suspend fun fetchFromEastMoney(
        page: Int,
        sortEnd: String,
        pageSize: Int,
    ): StockFlashPage {
        val url = eastMoneyBaseUrl.toHttpUrl().newBuilder()
            .addPathSegments("comm/web/getFastNewsList")
            .addQueryParameter("client", "web")
            .addQueryParameter("biz", "web_724")
            .addQueryParameter("fastColumn", "102")
            .addQueryParameter("sortEnd", sortEnd)
            .addQueryParameter("pageSize", pageSize.toString())
            .addQueryParameter("req_trace", UUID.randomUUID().toString().replace("-", ""))
            .build()

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", DESKTOP_UA)
            .header("Referer", "https://kuaixun.eastmoney.com/")
            .header("Accept", "application/json, text/plain, */*")
            .get()
            .build()

        val rawBody = executeGet(request)
        return parseEastMoneyPayload(rawBody, page = page, pageSize = pageSize, json = json)
    }

    private suspend fun executeGet(request: Request): String =
        suspendCancellableCoroutine { cont ->
            val call = httpClient.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (cont.isActive) {
                            cont.resumeWithException(
                                WanError(
                                    kind = WanErrorKind.NETWORK,
                                    code = -1,
                                    message = e.message ?: "Network error",
                                ),
                            )
                        }
                    }

                    override fun onResponse(call: Call, response: Response) {
                        response.use { resp ->
                            if (!resp.isSuccessful) {
                                if (cont.isActive) {
                                    cont.resumeWithException(WanError.fromStatus(resp.code))
                                }
                                return
                            }
                            val text = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
                            if (cont.isActive) {
                                cont.resume(text)
                            }
                        }
                    }
                },
            )
        }

    companion object {
        const val SINA_BASE_URL = "https://zhibo.sina.com.cn"
        const val EAST_MONEY_BASE_URL = "https://np-weblist.eastmoney.com"
        const val SOURCE_SINA = "新浪7×24"
        const val SOURCE_EAST_MONEY = "东财快讯"
        private const val CURSOR_PREFIX_EM = "em:"
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        private val HTML_TAG_REGEX = Regex("<[^>]+>")
        private val MULTI_SPACE_REGEX = Regex("[ \\t\\x0B\\f\\r]+")
        private val BRACKET_TITLE_REGEX = Regex("^【([^】]{2,90})】(.*)$", RegexOption.DOT_MATCHES_ALL)

        internal fun unwrapJsonOrJsonp(raw: String): String {
            val trimmed = raw.trim().removeSuffix(";")
            if (trimmed.startsWith("{") || trimmed.startsWith("[")) return trimmed
            val openIdx = trimmed.indexOf('(')
            val closeIdx = trimmed.lastIndexOf(')')
            if (openIdx in 1 until closeIdx) {
                return trimmed.substring(openIdx + 1, closeIdx).trim()
            }
            return trimmed
        }

        internal fun cleanPlainText(raw: String): String {
            if (raw.isBlank()) return ""
            val linePreserved = raw
                .replace(Regex("(?i)<br\\s*/?>"), "\n")
                .replace(Regex("(?i)</p>"), "\n\n")
            val stripped = HTML_TAG_REGEX.replace(linePreserved, "")
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
            return stripped.lines()
                .joinToString("\n") { MULTI_SPACE_REGEX.replace(it, " ").trim() }
                .replace(Regex("\\n{3,}"), "\n\n")
                .trim()
        }

        /**
         * Splits telegraph text (`【标题】正文...` or plain paragraph) into `(headline, fullContent)`.
         * Ensures `content` always holds the complete, detailed dispatch for the detail screen!
         */
        internal fun extractTitleAndContent(explicitTitle: String, rawBody: String): Pair<String, String> {
            val cleanTitle = cleanPlainText(explicitTitle).removeSurrounding("【", "】").trim()
            val cleanBody = cleanPlainText(rawBody)

            if (cleanTitle.isNotEmpty() && cleanBody.isNotEmpty()) {
                val bodyWithoutDupPrefix = cleanBody
                    .removePrefix("【$cleanTitle】")
                    .trim()
                    .ifEmpty { cleanBody }
                return cleanTitle to bodyWithoutDupPrefix
            }

            val candidate = cleanBody.ifEmpty { cleanTitle }
            val bracketMatch = BRACKET_TITLE_REGEX.find(candidate)
            if (bracketMatch != null) {
                val head = bracketMatch.groupValues[1].trim()
                val rest = bracketMatch.groupValues[2].trim()
                return head to (rest.ifEmpty { candidate })
            }

            val firstSentenceEnd = candidate.indexOfAny(charArrayOf('。', '！', '？', '；', '\n'))
            val derivedTitle = when {
                firstSentenceEnd in 6..58 -> candidate.substring(0, firstSentenceEnd).trim()
                candidate.length > 46 -> candidate.take(44).trim() + "…"
                else -> candidate
            }
            return derivedTitle to candidate
        }

        internal fun parseSinaFeedPayload(
            rawPayload: String,
            page: Int,
            pageSize: Int,
            json: Json,
        ): StockFlashPage {
            val root = json.parseToJsonElement(unwrapJsonOrJsonp(rawPayload)) as? JsonObject
                ?: throw WanError(WanErrorKind.PARSE, -1, "Invalid Sina JSON root")
            val resultObj = root["result"] as? JsonObject
                ?: throw WanError(WanErrorKind.PARSE, -1, "Missing Sina result object")
            val dataObj = resultObj["data"] as? JsonObject
                ?: throw WanError(WanErrorKind.PARSE, -1, "Missing Sina data object")
            val feedObj = dataObj["feed"] as? JsonObject
                ?: throw WanError(WanErrorKind.PARSE, -1, "Missing Sina feed object")
            val listArr = feedObj["list"] as? JsonArray ?: JsonArray(emptyList())

            val items = listArr.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val id = obj.stringField("id").ifBlank { return@mapNotNull null }
                val richText = obj.stringField("rich_text")
                if (richText.isBlank()) return@mapNotNull null
                val (title, content) = extractTitleAndContent("", richText)
                if (title.isBlank() && content.isBlank()) return@mapNotNull null

                val tags = (obj["tag"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonObject)?.stringField("name")?.takeIf(String::isNotBlank) }
                    ?.distinct()
                    .orEmpty()

                val focusFlag = obj.intField("is_focus") == 1 ||
                    tags.any { it.contains("焦点") || it.contains("重磅") || it.contains("公告") } ||
                    isMarketMovingHeadline(title)

                StockFlashItem(
                    id = "sina_$id",
                    title = title,
                    content = content,
                    publishTime = obj.stringField("create_time"),
                    source = SOURCE_SINA,
                    tags = tags.ifEmpty { listOf("A股快讯") },
                    docUrl = obj.stringField("docurl"),
                    important = focusFlag,
                )
            }

            val pageInfo = feedObj["page_info"] as? JsonObject
            val totalPage = pageInfo?.intField("totalPage") ?: 0
            val hasMore = if (totalPage > 0) {
                page < totalPage && items.isNotEmpty()
            } else {
                items.size >= pageSize
            }

            return StockFlashPage(
                items = items,
                nextPage = page + 1,
                nextCursor = "",
                hasMore = hasMore,
                activeSource = SOURCE_SINA,
            )
        }

        internal fun parseEastMoneyPayload(
            rawPayload: String,
            page: Int,
            pageSize: Int,
            json: Json,
        ): StockFlashPage {
            val root = json.parseToJsonElement(unwrapJsonOrJsonp(rawPayload)) as? JsonObject
                ?: throw WanError(WanErrorKind.PARSE, -1, "Invalid EastMoney JSON root")
            val dataObj = root["data"] as? JsonObject
                ?: throw WanError(WanErrorKind.PARSE, -1, "Missing EastMoney data object")
            val listArr = dataObj["fastNewsList"] as? JsonArray ?: JsonArray(emptyList())

            var lastSort = ""
            val items = listArr.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val code = obj.stringField("code").ifBlank { return@mapNotNull null }
                val rawTitle = obj.stringField("title")
                val rawSummary = obj.stringField("summary")
                val (title, content) = extractTitleAndContent(rawTitle, rawSummary)
                if (title.isBlank() && content.isBlank()) return@mapNotNull null

                val realSort = obj.stringField("realSort")
                if (realSort.isNotBlank()) {
                    lastSort = realSort
                }

                val stockCodes = (obj["stockList"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.substringAfter('.') }
                    ?.filter { it.isNotBlank() }
                    ?.take(3)
                    .orEmpty()

                val titleColor = obj.intField("titleColor")
                val important = titleColor != 0 || isMarketMovingHeadline(title)

                StockFlashItem(
                    id = "em_$code",
                    title = title,
                    content = content,
                    publishTime = obj.stringField("showTime"),
                    source = SOURCE_EAST_MONEY,
                    tags = if (stockCodes.isNotEmpty()) stockCodes else listOf("7×24快讯"),
                    docUrl = "https://finance.eastmoney.com/a/$code.html",
                    important = important,
                )
            }

            val nextCursor = if (lastSort.isNotBlank()) "$CURSOR_PREFIX_EM$lastSort" else ""
            val hasMore = items.size >= pageSize && nextCursor.isNotBlank()

            return StockFlashPage(
                items = items,
                nextPage = page + 1,
                nextCursor = nextCursor,
                hasMore = hasMore,
                activeSource = SOURCE_EAST_MONEY,
            )
        }

        private fun isMarketMovingHeadline(title: String): Boolean =
            listOf("央行", "证监会", "沪深", "涨停", "跌停", "降准", "降息", "回购", "增持", "重大")
                .any { title.contains(it) }

        private fun JsonObject.stringField(key: String): String =
            (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

        private fun JsonObject.intField(key: String): Int =
            (this[key] as? JsonPrimitive)?.intOrNull
                ?: (this[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
                ?: 0
    }
}
