package com.playhm.android.core.network.policy

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * WanAndroid endpoint registry & upstream path allowlist/session classifier
 * (1:1 parity with `next-play-hm/src/lib/wan/endpoints.ts` and `upstream-policy.ts`).
 */
object WanEndpoints {
    const val BASE_URL = "https://www.wanandroid.com"
    const val HTTPBIN_BASE_URL = "https://httpbin.org"

    const val ARTICLE_PAGE_SIZE = 30
    const val PROJECT_PAGE_SIZE = 30
    const val WX_PAGE_SIZE = 30
    const val TREE_PAGE_SIZE = 30
    const val COLLECT_PAGE_SIZE = 30
    const val SHARE_PAGE_SIZE = 30

    /** Home article feed: page starts at 0 */
    fun articleList(page: Int): String = "/article/list/$page/json?page_size=$ARTICLE_PAGE_SIZE"

    /** System secondary chapter articles: page starts at 0 */
    fun treeArticles(cid: Long, page: Int): String =
        "/article/list/$page/json?cid=$cid&page_size=$TREE_PAGE_SIZE"

    /** Home banners */
    fun banners(): String = "/banner/json"

    /** Project category tabs */
    fun projectTabs(): String = "/project/tree/json"

    /** Project list: page starts at 1 */
    fun projectList(cid: Long, page: Int): String =
        "/project/list/$page/json?cid=$cid&page_size=$PROJECT_PAGE_SIZE"

    /** Official WeChat account chapters */
    fun wxChapters(): String = "/wxarticle/chapters/json"

    /** Official WeChat account articles: page starts at 1 */
    fun wxArticleList(id: Long, page: Int): String =
        "/wxarticle/list/$id/$page/json?page_size=$WX_PAGE_SIZE"

    /** Knowledge system tree */
    fun tree(): String = "/tree/json"

    /** Logged-in user info (`-1001` = not logged in) */
    fun userInfo(): String = "/user/lg/userinfo/json"

    /** Coin history: page starts at 1 (uses upstream default page size) */
    fun coinList(page: Int): String = "/lg/coin/list/$page/json"

    /** Public coin leaderboard: page starts at 1 */
    fun coinRank(page: Int): String = "/coin/rank/$page/json"

    /** My favorites/collections: page starts at 0 */
    fun collectList(page: Int): String = "/lg/collect/list/$page/json?page_size=$COLLECT_PAGE_SIZE"

    /** Uncollect from My Favorites (`id` = collect record id, form `originId` = original article id or -1) */
    fun uncollect(id: Long): String = "/lg/uncollect/$id/json"

    /** Collect an in-site article (`id` = article id) */
    fun collectInsideArticle(id: Long): String = "/lg/collect/$id/json"

    /** Uncollect from article list (`id` = article id) */
    fun uncollectOriginId(id: Long): String = "/lg/uncollect_originId/$id/json"

    /** My shared articles: page starts at 1 */
    fun myShares(page: Int): String = "/user/lg/private_articles/$page/json?page_size=$SHARE_PAGE_SIZE"

    /** Add shared article (form `title` + `link`) */
    fun addShare(): String = "/lg/user_article/add/json"

    /** Delete shared article */
    fun deleteShare(id: Long): String = "/lg/user_article/delete/$id/json"

    fun login(): String = "/user/login"
    fun register(): String = "/user/register"
    fun logout(): String = "/user/logout/json"
}

data class UpstreamPathPolicy(
    val segment: String,
    val allowed: Boolean,
    val session: Boolean,
)

object UpstreamPolicy {
    val ALLOWED_UPSTREAM_PREFIXES: Set<String> = setOf(
        "article",
        "banner",
        "coin",
        "tree",
        "project",
        "user",
        "lg",
        "wxarticle",
    )

    private val SESSION_PREFIXES: Set<String> = setOf("user", "lg")
    private const val NORMALIZE_BASE = "https://upstream.invalid"

    private fun hasUnsafeSegment(rawPath: String): Boolean {
        for (raw in rawPath.split('/')) {
            if (raw == "." || raw == "..") return true
            val decoded = try {
                // Preserve '+' literal while decoding %XX
                URLDecoder.decode(raw.replace("+", "%2B"), StandardCharsets.UTF_8.name())
            } catch (_: IllegalArgumentException) {
                return true
            }
            if (decoded == "." || decoded == ".." || decoded.contains('/') || decoded.contains('\\')) {
                return true
            }
        }
        return false
    }

    fun classifyUpstreamPath(upstreamPath: String): UpstreamPathPolicy {
        val pathOnly = upstreamPath.substringBefore('?')
        if (pathOnly.startsWith("//") || pathOnly.contains("://")) {
            return UpstreamPathPolicy(segment = "", allowed = false, session = false)
        }
        return try {
            val baseUri = URI(NORMALIZE_BASE)
            val resolved = baseUri.resolve(if (pathOnly.startsWith('/')) pathOnly else "/$pathOnly")
            val sameOrigin = resolved.scheme == "https" && resolved.host == "upstream.invalid"
            val rawPath = resolved.rawPath ?: ""
            val unsafe = hasUnsafeSegment(pathOnly) || hasUnsafeSegment(rawPath)
            val normalizedPath = resolved.normalize().path ?: ""
            val segment = normalizedPath.trimStart('/').substringBefore('/')
            UpstreamPathPolicy(
                segment = segment,
                allowed = sameOrigin && !unsafe && segment in ALLOWED_UPSTREAM_PREFIXES,
                session = segment in SESSION_PREFIXES,
            )
        } catch (_: Exception) {
            UpstreamPathPolicy(segment = "", allowed = false, session = false)
        }
    }
}
