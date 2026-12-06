package com.playhm.android.core.data.repository

import com.playhm.android.core.common.clock.Clock
import com.playhm.android.core.common.dispatcher.Dispatcher
import com.playhm.android.core.common.dispatcher.PlayHmDispatchers
import com.playhm.android.core.common.error.WanError
import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.common.result.runWanCatching
import com.playhm.android.core.common.url.UrlPolicy
import com.playhm.android.core.data.cache.PublicCacheCoordinator
import com.playhm.android.core.database.dao.HistoryDao
import com.playhm.android.core.database.entity.HistoryEntity
import com.playhm.android.core.datastore.PlayHmPreferencesDataSource
import com.playhm.android.core.domain.repository.AuthRepository
import com.playhm.android.core.domain.repository.AuthSessionState
import com.playhm.android.core.domain.repository.HistoryRepository
import com.playhm.android.core.domain.repository.HttpBinRawEcho
import com.playhm.android.core.domain.repository.HttpBinTypedEcho
import com.playhm.android.core.domain.repository.MineRepository
import com.playhm.android.core.domain.repository.NetTestRepository
import com.playhm.android.core.domain.repository.SettingsRepository
import com.playhm.android.core.domain.repository.StockFlashRepository
import com.playhm.android.core.domain.repository.StockMarketRepository
import com.playhm.android.core.model.AppSkin
import com.playhm.android.core.model.Article
import com.playhm.android.core.model.CoinRankEntry
import com.playhm.android.core.model.CoinRecord
import com.playhm.android.core.model.CollectArticle
import com.playhm.android.core.model.HistoryEntry
import com.playhm.android.core.model.LanguageMode
import com.playhm.android.core.model.PageData
import com.playhm.android.core.model.ReaderFontRatio
import com.playhm.android.core.model.StockChartPeriod
import com.playhm.android.core.model.StockFlashPage
import com.playhm.android.core.model.StockIntradaySeries
import com.playhm.android.core.model.StockKlineSeries
import com.playhm.android.core.model.StockQuoteDetail
import com.playhm.android.core.model.StockSearchCandidate
import com.playhm.android.core.model.ThemeMode
import com.playhm.android.core.model.User
import com.playhm.android.core.model.UserSettings
import com.playhm.android.core.network.client.StockFlashNetworkDataSource
import com.playhm.android.core.network.client.StockMarketNetworkDataSource
import com.playhm.android.core.network.client.WanHttpClient
import com.playhm.android.core.network.dto.CoinPageDto
import com.playhm.android.core.network.dto.CoinRankPageDto
import com.playhm.android.core.network.dto.CollectPageDto
import com.playhm.android.core.network.dto.HttpBinEchoDto
import com.playhm.android.core.network.dto.MySharePageDto
import com.playhm.android.core.network.dto.UserDto
import com.playhm.android.core.network.dto.UserInfoPageDto
import com.playhm.android.core.network.mapper.WanMappers.toDomain
import com.playhm.android.core.network.policy.WanEndpoints
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Auth & global user state repository
 * (1:1 parity with `useUser` / `useLogin` / `useRegister` / `useLogout` in `next-play-hm`).
 *
 * Preserves exact 3-state semantics:
 * - Loading -> Skeleton
 * - Unauthenticated (`-1001` or empty cookie) -> Not signed in card
 * - Authenticated (`User`) -> Avatar + stats + coin/content sections
 * - Network/server error -> Error state with retry (preserves `cachedUser` if refreshing, never
 *   falsely tells a signed-in user on flaky network that they are logged out).
 */
@Singleton
class DefaultAuthRepository @Inject constructor(
    private val wanHttpClient: WanHttpClient,
    private val preferencesDataSource: PlayHmPreferencesDataSource,
    @Dispatcher(PlayHmDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : AuthRepository {

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val _sessionState = MutableStateFlow<AuthSessionState>(AuthSessionState.Loading)
    override val sessionState: StateFlow<AuthSessionState> = _sessionState.asStateFlow()

    override val hasSessionCookie: Flow<Boolean> = preferencesDataSource.sessionCookieJar
        .map { !it.isNullOrBlank() }
        .distinctUntilChanged()

    init {
        scope.launch {
            val cookie = preferencesDataSource.getSessionCookieJar()
            if (cookie.isNullOrBlank()) {
                _sessionState.value = AuthSessionState.Unauthenticated
            } else {
                refreshUserInfo()
            }
        }
    }

    override suspend fun refreshUserInfo(): AppResult<User?> {
        val currentCookie = preferencesDataSource.getSessionCookieJar()
        if (currentCookie.isNullOrBlank()) {
            _sessionState.value = AuthSessionState.Unauthenticated
            return AppResult.Success(null)
        }

        val previousUser = (_sessionState.value as? AuthSessionState.Authenticated)?.user
            ?: (_sessionState.value as? AuthSessionState.Error)?.cachedUser
        if (previousUser == null) {
            _sessionState.value = AuthSessionState.Loading
        }

        val path = WanEndpoints.userInfo()
        val result = runWanCatching {
            val envelope = wanHttpClient.requestEnvelope(
                path = path,
                acceptBusinessCodes = setOf(WanError.WAN_ERROR_NOT_LOGIN),
            )
            if (envelope.errorCode == WanError.WAN_ERROR_NOT_LOGIN) {
                preferencesDataSource.clearSessionCookieJar()
                return@runWanCatching null
            }
            val dto = wanHttpClient.decodeElement(UserInfoPageDto.serializer(), envelope.data, path)
            val userInfo = dto.userInfo ?: return@runWanCatching null
            userInfo.toDomain(dto.coinInfo)
        }

        when (result) {
            is AppResult.Success -> {
                val user = result.data
                _sessionState.value = if (user != null) {
                    AuthSessionState.Authenticated(user)
                } else {
                    AuthSessionState.Unauthenticated
                }
            }
            is AppResult.Error -> {
                if (result.error.isNotLoggedIn) {
                    preferencesDataSource.clearSessionCookieJar()
                    _sessionState.value = AuthSessionState.Unauthenticated
                } else {
                    _sessionState.value = AuthSessionState.Error(
                        error = result.error,
                        cachedUser = previousUser,
                    )
                }
            }
        }
        return result
    }

    override suspend fun login(username: String, password: String): AppResult<User> {
        val path = WanEndpoints.login()
        val result = runWanCatching {
            val dto = wanHttpClient.requestData(
                serializer = UserDto.serializer(),
                path = path,
                method = "POST",
                form = mapOf("username" to username, "password" to password),
            )
            dto.toDomain()
        }
        if (result is AppResult.Success) {
            // Immediately set initial user and fetch full coinInfo/level/rank from userInfo
            _sessionState.value = AuthSessionState.Authenticated(result.data)
            refreshUserInfo()
        }
        return result
    }

    override suspend fun register(
        username: String,
        password: String,
        repassword: String,
    ): AppResult<User> {
        val path = WanEndpoints.register()
        val result = runWanCatching {
            val dto = wanHttpClient.requestData(
                serializer = UserDto.serializer(),
                path = path,
                method = "POST",
                form = mapOf(
                    "username" to username,
                    "password" to password,
                    "repassword" to repassword,
                ),
            )
            dto.toDomain()
        }
        if (result is AppResult.Success) {
            _sessionState.value = AuthSessionState.Authenticated(result.data)
            refreshUserInfo()
        }
        return result
    }

    /**
     * Logout always clears local session state & cookie jar even if upstream network request fails
     * (1:1 parity with `useLogout.onSettled` in `next-play-hm`).
     */
    override suspend fun logout(): AppResult<Unit> {
        val result = runWanCatching {
            wanHttpClient.requestEnvelope(path = WanEndpoints.logout(), method = "GET")
            Unit
        }
        preferencesDataSource.clearSessionCookieJar()
        _sessionState.value = AuthSessionState.Unauthenticated
        return AppResult.Success(Unit).also {
            // Intentionally swallow transport failure on logout after clearing local state
            result.toString()
        }
    }
}

@Singleton
class DefaultMineRepository @Inject constructor(
    private val wanHttpClient: WanHttpClient,
    private val cache: PublicCacheCoordinator,
) : MineRepository {

    override suspend fun getCoinRecords(page: Int): AppResult<PageData<CoinRecord>> = runWanCatching {
        val dto = wanHttpClient.requestData(
            serializer = CoinPageDto.serializer(),
            path = WanEndpoints.coinList(page),
        )
        PageData(
            items = dto.datas.map { it.toDomain() },
            over = dto.over,
            total = dto.total,
        )
    }

    override suspend fun getCoinRank(
        page: Int,
        forceRefresh: Boolean,
    ): AppResult<PageData<CoinRankEntry>> {
        val path = WanEndpoints.coinRank(page)
        return cache.fetchCached(
            cacheKey = "wan:$path",
            tag = "wan:coin-rank",
            ttlMillis = PublicCacheCoordinator.PUBLIC_TTL_MS,
            forceRefresh = forceRefresh,
            serializer = CoinRankPageDto.serializer(),
            networkFetch = { wanHttpClient.requestData(CoinRankPageDto.serializer(), path) },
            mapper = { dto ->
                PageData(
                    items = dto.datas.map { it.toDomain() },
                    over = dto.over,
                    total = dto.total,
                )
            },
        )
    }

    override suspend fun getCollectedArticles(page: Int): AppResult<PageData<CollectArticle>> =
        runWanCatching {
            val dto = wanHttpClient.requestData(
                serializer = CollectPageDto.serializer(),
                path = WanEndpoints.collectList(page),
            )
            PageData(
                items = dto.datas.map { it.toDomain() },
                over = dto.over,
                total = dto.total,
            )
        }

    override suspend fun collectArticle(articleId: Long): AppResult<Unit> = runWanCatching {
        wanHttpClient.requestEnvelope(
            path = WanEndpoints.collectInsideArticle(articleId),
            method = "POST",
            form = emptyMap(),
        )
        Unit
    }

    override suspend fun uncollectFromFeed(articleId: Long): AppResult<Unit> = runWanCatching {
        wanHttpClient.requestEnvelope(
            path = WanEndpoints.uncollectOriginId(articleId),
            method = "POST",
            form = emptyMap(),
        )
        Unit
    }

    override suspend fun uncollect(id: Long, originId: Long): AppResult<Unit> = runWanCatching {
        val normalizedOrigin = if (originId > 0L) originId else -1L
        wanHttpClient.requestEnvelope(
            path = WanEndpoints.uncollect(id),
            method = "POST",
            form = mapOf("originId" to normalizedOrigin.toString()),
        )
        Unit
    }

    override suspend fun getMyShares(page: Int): AppResult<PageData<Article>> = runWanCatching {
        val dto = wanHttpClient.requestData(
            serializer = MySharePageDto.serializer(),
            path = WanEndpoints.myShares(page),
        )
        PageData(
            items = dto.shareArticles.datas.map { it.toDomain() },
            over = dto.shareArticles.over,
            total = dto.shareArticles.total,
        )
    }

    override suspend fun addShare(title: String, link: String): AppResult<Unit> = runWanCatching {
        wanHttpClient.requestEnvelope(
            path = WanEndpoints.addShare(),
            method = "POST",
            form = mapOf("title" to title, "link" to link),
        )
        Unit
    }

    override suspend fun deleteShare(id: Long): AppResult<Unit> = runWanCatching {
        wanHttpClient.requestEnvelope(
            path = WanEndpoints.deleteShare(id),
            method = "POST",
            form = emptyMap(),
        )
        Unit
    }
}

@Singleton
class DefaultHistoryRepository @Inject constructor(
    private val historyDao: HistoryDao,
    private val clock: Clock,
) : HistoryRepository {

    override val historyEntries: Flow<List<HistoryEntry>> = historyDao
        .observeHistory(HistoryDao.HISTORY_LIMIT)
        .map { entities -> entities.map { it.asExternalModel() } }
        .distinctUntilChanged()

    override suspend fun recordVisit(link: String, title: String) {
        val normalizedLink = UrlPolicy.normalizeHttpLink(link) ?: return
        val normalizedTitle = title.trim().take(TITLE_MAX_LENGTH).ifEmpty {
            UrlPolicy.linkHostname(normalizedLink).ifEmpty { normalizedLink }
        }
        val now = clock.nowMillis().coerceAtLeast(1L)
        historyDao.recordVisitAndTrim(
            entity = HistoryEntity(
                link = normalizedLink,
                title = normalizedTitle,
                visitedAt = now,
            ),
            maxEntries = HistoryDao.HISTORY_LIMIT,
        )
    }

    override suspend fun removeVisit(link: String) {
        val normalized = UrlPolicy.normalizeHttpLink(link) ?: link
        historyDao.deleteByLink(normalized)
    }

    override suspend fun clearAllVisits() {
        historyDao.clearAll()
    }

    companion object {
        const val TITLE_MAX_LENGTH = 200
    }
}

@Singleton
class DefaultSettingsRepository @Inject constructor(
    private val preferencesDataSource: PlayHmPreferencesDataSource,
) : SettingsRepository {

    override val userSettings: Flow<UserSettings> = preferencesDataSource.userSettings

    override suspend fun setThemeMode(mode: ThemeMode) {
        preferencesDataSource.setThemeMode(mode)
    }

    override suspend fun setLanguageMode(mode: LanguageMode) {
        preferencesDataSource.setLanguageMode(mode)
    }

    override suspend fun setSkin(skin: AppSkin) {
        preferencesDataSource.setSkin(skin)
    }

    override suspend fun setReaderFontRatio(ratio: ReaderFontRatio) {
        preferencesDataSource.setReaderFontRatio(ratio)
    }
}

@Singleton
class DefaultNetTestRepository @Inject constructor(
    private val wanHttpClient: WanHttpClient,
) : NetTestRepository {

    override suspend fun runGetRaw(): AppResult<HttpBinRawEcho> = runWanCatching {
        val raw = wanHttpClient.fetchRaw(
            path = "/get?platform=Android&module=android-play",
            method = "GET",
            customBaseUrl = WanEndpoints.HTTPBIN_BASE_URL,
            enforceUpstreamAllowlist = false,
            retriesOverride = 0,
        )
        HttpBinRawEcho(status = raw.status, costMs = raw.costMs, body = raw.text)
    }

    override suspend fun runGetTyped(): AppResult<HttpBinTypedEcho> = runWanCatching {
        val raw = wanHttpClient.fetchRaw(
            path = "/get?q=test",
            method = "GET",
            customBaseUrl = WanEndpoints.HTTPBIN_BASE_URL,
            enforceUpstreamAllowlist = false,
            retriesOverride = 0,
        )
        if (!raw.ok) throw WanError.fromStatus(raw.status)
        val dto = wanHttpClient.json.decodeFromString(HttpBinEchoDto.serializer(), raw.text)
        HttpBinTypedEcho(url = dto.url, origin = dto.origin)
    }

    override suspend fun runPostJson(name: String, framework: String): AppResult<HttpBinRawEcho> =
        runWanCatching {
            val payload = buildJsonObject {
                put("name", name)
                put("framework", framework)
            }.toString()
            val raw = wanHttpClient.fetchRaw(
                path = "/post",
                method = "POST",
                jsonBody = payload,
                customBaseUrl = WanEndpoints.HTTPBIN_BASE_URL,
                enforceUpstreamAllowlist = false,
                retriesOverride = 0,
            )
            HttpBinRawEcho(status = raw.status, costMs = raw.costMs, body = raw.text)
        }
}

@Singleton
class DefaultStockFlashRepository @Inject constructor(
    private val dataSource: StockFlashNetworkDataSource,
) : StockFlashRepository {

    override suspend fun getFlashPage(
        page: Int,
        cursor: String,
        pageSize: Int,
    ): AppResult<StockFlashPage> = runWanCatching {
        dataSource.fetchFlashPage(
            page = page,
            cursor = cursor,
            pageSize = pageSize,
        )
    }
}

@Singleton
class DefaultStockMarketRepository @Inject constructor(
    private val dataSource: StockMarketNetworkDataSource,
) : StockMarketRepository {

    override suspend fun searchStocks(keyword: String): AppResult<List<StockSearchCandidate>> =
        runWanCatching {
            dataSource.searchStocks(keyword)
        }

    override suspend fun getBatchQuotes(symbols: List<String>): AppResult<List<StockQuoteDetail>> =
        runWanCatching {
            dataSource.fetchBatchQuotes(symbols)
        }

    override suspend fun getStockQuote(symbol: String): AppResult<StockQuoteDetail> =
        runWanCatching {
            dataSource.fetchStockQuote(symbol)
        }

    override suspend fun getIntradaySeries(symbol: String, days: Int): AppResult<StockIntradaySeries> =
        runWanCatching {
            dataSource.fetchIntradaySeries(symbol, days)
        }

    override suspend fun getKlineSeries(
        symbol: String,
        period: StockChartPeriod,
        count: Int,
    ): AppResult<StockKlineSeries> = runWanCatching {
        dataSource.fetchKlineSeries(symbol, period, count)
    }
}

