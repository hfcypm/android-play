package com.playhm.android.core.network.smoke

import com.playhm.android.core.common.clock.Clock
import com.playhm.android.core.common.error.WanError
import com.playhm.android.core.common.error.WanErrorKind
import com.playhm.android.core.datastore.PlayHmPreferencesDataSource
import com.playhm.android.core.model.AppSkin
import com.playhm.android.core.model.LanguageMode
import com.playhm.android.core.model.ReaderFontRatio
import com.playhm.android.core.model.ThemeMode
import com.playhm.android.core.model.UserSettings
import com.playhm.android.core.network.client.WanHttpClient
import com.playhm.android.core.network.dto.ArticlePageDto
import com.playhm.android.core.network.dto.UserDto
import com.playhm.android.core.network.interceptor.RequestTraceInterceptor
import com.playhm.android.core.network.interceptor.WanSessionCookieInterceptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class InMemoryPrefsDataSource : PlayHmPreferencesDataSource {
    private val settingsState = MutableStateFlow(UserSettings())
    private val cookieState = MutableStateFlow<String?>(null)

    override val userSettings: Flow<UserSettings> = settingsState.asStateFlow()
    override val sessionCookieJar: Flow<String?> = cookieState.asStateFlow()

    override suspend fun getSessionCookieJar(): String? = cookieState.value
    override suspend fun setSessionCookieJar(cookieJar: String?) {
        cookieState.value = cookieJar
    }
    override suspend fun clearSessionCookieJar() {
        cookieState.value = null
    }
    override suspend fun setThemeMode(mode: ThemeMode) = Unit
    override suspend fun setLanguageMode(mode: LanguageMode) = Unit
    override suspend fun setSkin(skin: AppSkin) = Unit
    override suspend fun setReaderFontRatio(ratio: ReaderFontRatio) = Unit
    override suspend fun setQuoteColorScheme(scheme: com.playhm.android.core.model.QuoteColorScheme) = Unit
    override suspend fun setLabToolOrder(order: List<String>) = Unit
}

/**
 * Network integration smoke test exercising the real OkHttp interceptor chain +
 * [WanHttpClient] against a local [MockWebServer].
 */
class WanHttpClientSmokeTest {

    private lateinit var server: MockWebServer
    private lateinit var prefs: InMemoryPrefsDataSource
    private lateinit var client: WanHttpClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        prefs = InMemoryPrefsDataSource()

        val okHttp = OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .addInterceptor(RequestTraceInterceptor())
            .addInterceptor(WanSessionCookieInterceptor(prefs))
            .build()

        client = WanHttpClient(
            okHttpClient = okHttp,
            json = Json {
                ignoreUnknownKeys = true
                isLenient = true
                coerceInputValues = true
                explicitNulls = false
            },
            ioDispatcher = Dispatchers.IO,
            baseUrl = server.url("/").toString(),
            clock = Clock.System,
            baseRetryDelayMs = 10L,
            jitterMaxMs = 5L,
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `smoke - login persists cookies, public feed strips cookies, userinfo sends cookies, logout clears jar`() = runTest {
        // 1. POST /user/login returns Set-Cookie headers
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json; charset=utf-8")
                .addHeader("Set-Cookie", "loginUserName=playhm; Path=/; HttpOnly")
                .addHeader("Set-Cookie", "token_pass=tok_abc123; Path=/; Secure")
                .setBody("""{"errorCode":0,"errorMsg":"","data":{"id":9,"username":"playhm","nickname":"PlayHM"}}"""),
        )

        val user = client.requestData(
            serializer = UserDto.serializer(),
            path = "/user/login",
            method = "POST",
            form = mapOf("username" to "playhm", "password" to "123456"),
        )
        assertEquals("playhm", user.username)
        assertNotNull(prefs.getSessionCookieJar())
        assertTrue(prefs.getSessionCookieJar()!!.contains("token_pass=tok_abc123"))

        val loginReq = server.takeRequest()
        assertEquals("POST", loginReq.method)
        assertNotNull(loginReq.getHeader(RequestTraceInterceptor.HEADER_REQUEST_ID))

        // 2. Public GET /article/list/0/json MUST NOT attach session Cookie header
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"errorCode":0,"errorMsg":"","data":{"curPage":1,"datas":[{"id":101,"title":"Smoke Article","link":"https://www.wanandroid.com/a"}],"over":true,"total":1}}"""),
        )
        val page = client.requestData(
            serializer = ArticlePageDto.serializer(),
            path = "/article/list/0/json",
        )
        assertEquals(1, page.datas.size)
        val publicReq = server.takeRequest()
        assertNull(publicReq.getHeader("Cookie"))

        // 3. Session GET /lg/collect/list/0/json MUST attach stored session Cookie header
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"errorCode":0,"errorMsg":"","data":{"curPage":1,"datas":[],"over":true,"total":0}}"""),
        )
        client.requestEnvelope(path = "/lg/collect/list/0/json")
        val sessionReq = server.takeRequest()
        val sentCookie = sessionReq.getHeader("Cookie").orEmpty()
        assertTrue(sentCookie.contains("loginUserName=playhm"))
        assertTrue(sentCookie.contains("token_pass=tok_abc123"))

        // 4. GET /user/logout/json with empty Set-Cookie values clears the persisted jar
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .addHeader("Set-Cookie", "loginUserName=; Path=/")
                .addHeader("Set-Cookie", "token_pass=; Path=/")
                .setBody("""{"errorCode":0,"errorMsg":"","data":null}"""),
        )
        client.requestEnvelope(path = "/user/logout/json")
        assertNull(prefs.getSessionCookieJar())
    }

    @Test
    fun `smoke - blocks disallowed upstream paths and normalizes -1001 business error`() = runTest {
        // Disallowed path rejected before hitting network
        val blocked = runCatching {
            client.fetchRaw(path = "/admin/internal/secret")
        }.exceptionOrNull() as? WanError
        assertNotNull(blocked)
        assertEquals(WanErrorKind.CLIENT, blocked!!.kind)
        assertEquals(0, server.requestCount)

        // -1001 business error normalized to WanErrorKind.BUSINESS
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"errorCode":-1001,"errorMsg":"请先登录！","data":null}"""),
        )
        val authErr = runCatching {
            client.requestEnvelope(path = "/lg/collect/100/json", method = "POST")
        }.exceptionOrNull() as? WanError
        assertNotNull(authErr)
        assertEquals(WanErrorKind.BUSINESS, authErr!!.kind)
        assertEquals(-1001, authErr.code)
        assertFalse(authErr.isRetryable)
    }
}
