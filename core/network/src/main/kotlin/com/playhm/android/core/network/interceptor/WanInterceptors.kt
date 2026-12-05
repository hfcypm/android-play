package com.playhm.android.core.network.interceptor

import com.playhm.android.core.datastore.PlayHmPreferencesDataSource
import com.playhm.android.core.network.cookie.WanCookieMerger
import com.playhm.android.core.network.policy.UpstreamPolicy
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Interceptor
import okhttp3.Response
import timber.log.Timber

/**
 * Injects `x-request-id` correlation header and emits structured observability logs
 * without leaking cookies, request bodies, or sensitive query tokens
 * (1:1 parity with `next-play-hm/src/proxy.ts` & `src/lib/observability/logger.ts`).
 */
@Singleton
class RequestTraceInterceptor @Inject constructor() : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val requestId = original.header(HEADER_REQUEST_ID) ?: UUID.randomUUID().toString()
        val request = original.newBuilder()
            .header(HEADER_REQUEST_ID, requestId)
            .header("Accept", original.header("Accept") ?: "application/json")
            .build()

        val startedNs = System.nanoTime()
        return try {
            val response = chain.proceed(request)
            val costMs = (System.nanoTime() - startedNs) / 1_000_000L
            Timber.tag("wan.http").d(
                """{"event":"wan.fetch","requestId":"%s","method":"%s","path":"%s","status":%d,"costMs":%d}""",
                requestId,
                request.method,
                request.url.encodedPath,
                response.code,
                costMs,
            )
            response
        } catch (t: Throwable) {
            val costMs = (System.nanoTime() - startedNs) / 1_000_000L
            Timber.tag("wan.http").w(
                """{"event":"wan.fetch.error","requestId":"%s","method":"%s","path":"%s","error":"%s","costMs":%d}""",
                requestId,
                request.method,
                request.url.encodedPath,
                t.javaClass.simpleName,
                costMs,
            )
            throw t
        }
    }

    companion object {
        const val HEADER_REQUEST_ID = "x-request-id"
    }
}

/**
 * WanAndroid Cookie Session Interceptor
 * (1:1 parity with HarmonyOS `CookieInterceptor` & `next-play-hm` `/api/wan` session bridge).
 *
 * - Attaches stored cookie jar ONLY on session-scoped paths (`/user/...`, `/lg/...`) so public
 *   endpoints (`/article/...`, `/banner/...`, `/coin/rank/...`, `/tree/...`, etc.) stay session-free.
 * - Merges `Set-Cookie` headers atomically under a [Mutex], supporting empty-value deletion on logout.
 * - Never logs raw cookie values.
 */
@Singleton
class WanSessionCookieInterceptor @Inject constructor(
    private val preferencesDataSource: PlayHmPreferencesDataSource,
) : Interceptor {

    private val cookieMutex = Mutex()

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val policy = UpstreamPolicy.classifyUpstreamPath(original.url.encodedPath)

        val outboundRequest = if (policy.session) {
            val jar = runBlocking { preferencesDataSource.getSessionCookieJar() }
            if (!jar.isNullOrBlank()) {
                original.newBuilder()
                    .header("Cookie", jar)
                    .build()
            } else {
                original
            }
        } else {
            original
        }

        val response = chain.proceed(outboundRequest)
        val setCookies = response.headers("Set-Cookie")
        if (setCookies.isNotEmpty() && policy.session) {
            runBlocking {
                cookieMutex.withLock {
                    val current = preferencesDataSource.getSessionCookieJar()
                    when (val update = WanCookieMerger.resolveSessionUpdate(current, setCookies)) {
                        WanCookieMerger.SessionUpdate.NoChange -> Unit
                        WanCookieMerger.SessionUpdate.Clear -> preferencesDataSource.clearSessionCookieJar()
                        is WanCookieMerger.SessionUpdate.Write -> preferencesDataSource.setSessionCookieJar(update.cookieJar)
                    }
                }
            }
        }
        return response
    }
}
