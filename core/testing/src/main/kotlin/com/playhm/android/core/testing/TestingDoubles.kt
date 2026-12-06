package com.playhm.android.core.testing

import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.common.url.UrlPolicy
import com.playhm.android.core.domain.repository.AuthRepository
import com.playhm.android.core.domain.repository.AuthSessionState
import com.playhm.android.core.domain.repository.HistoryRepository
import com.playhm.android.core.domain.repository.HomeRepository
import com.playhm.android.core.domain.repository.HttpBinRawEcho
import com.playhm.android.core.domain.repository.HttpBinTypedEcho
import com.playhm.android.core.domain.repository.MineRepository
import com.playhm.android.core.domain.repository.NetTestRepository
import com.playhm.android.core.domain.repository.OfficialRepository
import com.playhm.android.core.domain.repository.ProjectRepository
import com.playhm.android.core.domain.repository.SettingsRepository
import com.playhm.android.core.domain.repository.StockFlashRepository
import com.playhm.android.core.domain.repository.SystemRepository
import com.playhm.android.core.model.AppSkin
import com.playhm.android.core.model.Article
import com.playhm.android.core.model.Banner
import com.playhm.android.core.model.CoinRankEntry
import com.playhm.android.core.model.CoinRecord
import com.playhm.android.core.model.CollectArticle
import com.playhm.android.core.model.HistoryEntry
import com.playhm.android.core.model.LanguageMode
import com.playhm.android.core.model.PageData
import com.playhm.android.core.model.ProjectItem
import com.playhm.android.core.model.ProjectTab
import com.playhm.android.core.model.ReaderFontRatio
import com.playhm.android.core.model.StockFlashItem
import com.playhm.android.core.model.StockFlashPage
import com.playhm.android.core.model.ThemeMode
import com.playhm.android.core.model.TreeChapter
import com.playhm.android.core.model.TreeSection
import com.playhm.android.core.model.User
import com.playhm.android.core.model.UserSettings
import com.playhm.android.core.model.WxChapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(
    val testDispatcher: TestDispatcher = UnconfinedTestDispatcher(),
) : TestWatcher() {
    override fun starting(description: Description) {
        Dispatchers.setMain(testDispatcher)
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }
}

class FakeAuthRepository(
    initialState: AuthSessionState = AuthSessionState.Unauthenticated,
) : AuthRepository {
    private val _session = MutableStateFlow(initialState)
    override val sessionState: StateFlow<AuthSessionState> = _session.asStateFlow()

    override val hasSessionCookie: Flow<Boolean> = _session.map { it is AuthSessionState.Authenticated }

    var nextRefreshResult: AppResult<User?>? = null
    var nextLoginResult: AppResult<User> = AppResult.Success(
        User(
            id = 1L,
            username = "playhm_tester",
            nickname = "PlayHM Tester",
            email = "",
            icon = "",
            coinCount = 120,
            level = 2,
            rank = 99,
        ),
    )
    var nextRegisterResult: AppResult<User> = nextLoginResult

    fun emitSession(state: AuthSessionState) {
        _session.value = state
    }

    override suspend fun refreshUserInfo(): AppResult<User?> {
        nextRefreshResult?.let { custom ->
            if (custom is AppResult.Error && custom.error.code == -1001) {
                _session.value = AuthSessionState.Unauthenticated
            }
            return custom
        }
        return when (val current = _session.value) {
            is AuthSessionState.Authenticated -> AppResult.Success(current.user)
            is AuthSessionState.Error -> AppResult.Success(current.cachedUser)
            else -> AppResult.Success(null)
        }
    }

    override suspend fun login(username: String, password: String): AppResult<User> {
        if (nextLoginResult is AppResult.Success) {
            _session.value = AuthSessionState.Authenticated((nextLoginResult as AppResult.Success).data)
        }
        return nextLoginResult
    }

    override suspend fun register(username: String, password: String, repassword: String): AppResult<User> {
        if (nextRegisterResult is AppResult.Success) {
            _session.value = AuthSessionState.Authenticated((nextRegisterResult as AppResult.Success).data)
        }
        return nextRegisterResult
    }

    override suspend fun logout(): AppResult<Unit> {
        _session.value = AuthSessionState.Unauthenticated
        return AppResult.Success(Unit)
    }
}

class FakeHistoryRepository : HistoryRepository {
    private val entries = MutableStateFlow<List<HistoryEntry>>(emptyList())

    override val historyEntries: Flow<List<HistoryEntry>> = entries.asStateFlow()

    override suspend fun recordVisit(link: String, title: String) {
        val clean = UrlPolicy.normalizeHttpLink(link) ?: return
        val normalizedTitle = title.trim().ifEmpty { clean }
        val next = listOf(
            HistoryEntry(
                link = clean,
                title = normalizedTitle,
                visitedAt = System.currentTimeMillis(),
            ),
        ) + entries.value.filterNot { it.link == clean }
        entries.value = next.take(100)
    }

    override suspend fun removeVisit(link: String) {
        val clean = UrlPolicy.normalizeHttpLink(link) ?: link
        entries.value = entries.value.filterNot { it.link == clean }
    }

    override suspend fun clearAllVisits() {
        entries.value = emptyList()
    }
}

class FakeMineRepository : MineRepository {
    val addedShares = mutableListOf<Pair<String, String>>()
    var collectArticleResult: AppResult<Unit> = AppResult.Success(Unit)
    var uncollectFeedResult: AppResult<Unit> = AppResult.Success(Unit)
    var coinRecordsResult: AppResult<PageData<CoinRecord>> = AppResult.Success(PageData(emptyList(), over = true))
    var collectedArticlesResult: AppResult<PageData<CollectArticle>> =
        AppResult.Success(PageData(emptyList(), over = true))

    override suspend fun getCoinRecords(page: Int): AppResult<PageData<CoinRecord>> = coinRecordsResult

    override suspend fun getCoinRank(page: Int, forceRefresh: Boolean): AppResult<PageData<CoinRankEntry>> =
        AppResult.Success(PageData(emptyList(), over = true))

    override suspend fun getCollectedArticles(page: Int): AppResult<PageData<CollectArticle>> =
        collectedArticlesResult

    override suspend fun collectArticle(articleId: Long): AppResult<Unit> = collectArticleResult

    override suspend fun uncollectFromFeed(articleId: Long): AppResult<Unit> = uncollectFeedResult

    override suspend fun uncollect(id: Long, originId: Long): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun getMyShares(page: Int): AppResult<PageData<Article>> =
        AppResult.Success(PageData(emptyList(), over = true))

    override suspend fun addShare(title: String, link: String): AppResult<Unit> {
        addedShares += title to link
        return AppResult.Success(Unit)
    }

    override suspend fun deleteShare(id: Long): AppResult<Unit> = AppResult.Success(Unit)
}

class FakeHomeRepository : HomeRepository {
    var bannersResult: AppResult<List<Banner>> = AppResult.Success(
        listOf(Banner(1L, "HarmonyOS Banner", "", "https://wanandroid.com")),
    )
    val pages = mutableMapOf<Int, AppResult<PageData<Article>>>()

    override suspend fun getBanners(forceRefresh: Boolean): AppResult<List<Banner>> = bannersResult

    override suspend fun getHomeArticles(page: Int, forceRefresh: Boolean): AppResult<PageData<Article>> =
        pages[page] ?: AppResult.Success(
            PageData(
                items = listOf(PlayHmTestFixtures.sampleArticle(id = page * 10L + 1L)),
                over = page >= 1,
                total = 2,
            ),
        )
}

class FakeProjectRepository : ProjectRepository {
    var tabsResult: AppResult<List<ProjectTab>> = AppResult.Success(
        listOf(ProjectTab(294L, "完整项目"), ProjectTab(402L, "跨平台应用")),
    )
    val pagesByCid = mutableMapOf<Pair<Long, Int>, AppResult<PageData<ProjectItem>>>()

    override suspend fun getProjectTabs(forceRefresh: Boolean): AppResult<List<ProjectTab>> = tabsResult

    override suspend fun getProjectArticles(
        cid: Long,
        page: Int,
        forceRefresh: Boolean,
    ): AppResult<PageData<ProjectItem>> =
        pagesByCid[cid to page] ?: AppResult.Success(
            PageData(
                items = listOf(
                    ProjectItem(
                        id = cid * 100 + page,
                        title = "Project-$cid-$page",
                        desc = "Clean Architecture",
                        cover = "",
                        author = "playhm",
                        time = "2026-12-05",
                        link = "https://www.wanandroid.com/p/$cid/$page",
                    ),
                ),
                over = true,
                total = 1,
            ),
        )
}

class FakeSystemRepository : SystemRepository {
    var chapters: List<TreeChapter> = listOf(
        TreeChapter(
            id = 150L,
            name = "开发环境",
            sections = listOf(
                TreeSection(60L, "Android Studio相关"),
                TreeSection(169L, "gradle"),
            ),
        ),
    )
    var fetchCalls = 0
    val articlesByCidPage = mutableMapOf<Pair<Long, Int>, AppResult<PageData<Article>>>()

    override suspend fun getTreeChapters(forceRefresh: Boolean): AppResult<List<TreeChapter>> =
        AppResult.Success(chapters)

    override suspend fun getChapterById(chapterId: Long, forceRefresh: Boolean): AppResult<TreeChapter?> =
        AppResult.Success(chapters.firstOrNull { it.id == chapterId })

    override suspend fun getTreeArticles(
        cid: Long,
        page: Int,
        forceRefresh: Boolean,
    ): AppResult<PageData<Article>> {
        fetchCalls += 1
        return articlesByCidPage[cid to page] ?: AppResult.Success(
            PageData(
                items = listOf(PlayHmTestFixtures.sampleArticle(id = cid * 10 + page, title = "Sec-$cid-$page")),
                over = true,
                total = 1,
            ),
        )
    }
}

class FakeSettingsRepository : SettingsRepository {
    private val state = MutableStateFlow(UserSettings())
    override val userSettings: Flow<UserSettings> = state.asStateFlow()

    override suspend fun setThemeMode(mode: ThemeMode) {
        state.update { it.copy(themeMode = mode) }
    }

    override suspend fun setLanguageMode(mode: LanguageMode) {
        state.update { it.copy(languageMode = mode) }
    }

    override suspend fun setSkin(skin: AppSkin) {
        state.update { it.copy(skin = skin) }
    }

    override suspend fun setReaderFontRatio(ratio: ReaderFontRatio) {
        state.update { it.copy(readerFontRatio = ratio) }
    }
}

class FakeOfficialRepository : OfficialRepository {
    var chapters: List<WxChapter> = listOf(
        WxChapter(408L, "鸿洋"),
        WxChapter(409L, "郭霖"),
    )

    override suspend fun getWxChapters(forceRefresh: Boolean): AppResult<List<WxChapter>> =
        AppResult.Success(chapters)

    override suspend fun getWxArticles(
        chapterId: Long,
        page: Int,
        forceRefresh: Boolean,
    ): AppResult<PageData<Article>> = AppResult.Success(
        PageData(
            items = listOf(PlayHmTestFixtures.sampleArticle(id = chapterId * 10 + page, title = "Wx-$chapterId-$page")),
            over = true,
            total = 1,
        ),
    )
}

class FakeNetTestRepository : NetTestRepository {
    override suspend fun runGetRaw(): AppResult<HttpBinRawEcho> =
        AppResult.Success(HttpBinRawEcho(status = 200, costMs = 24L, body = """{"url":"https://httpbin.org/get"}"""))

    override suspend fun runGetTyped(): AppResult<HttpBinTypedEcho> =
        AppResult.Success(HttpBinTypedEcho(url = "https://httpbin.org/get", origin = "203.0.113.10"))

    override suspend fun runPostJson(name: String, framework: String): AppResult<HttpBinRawEcho> =
        AppResult.Success(HttpBinRawEcho(status = 200, costMs = 31L, body = """{"json":{"name":"$name"}}"""))
}

class FakeStockFlashRepository : StockFlashRepository {
    val pages = mutableMapOf<Int, AppResult<StockFlashPage>>()

    override suspend fun getFlashPage(
        page: Int,
        cursor: String,
        pageSize: Int,
    ): AppResult<StockFlashPage> {
        pages[page]?.let { return it }
        val start = (page - 1) * pageSize + 1
        val items = (start until (start + pageSize)).map { idx ->
            StockFlashItem(
                id = "sina_$idx",
                title = "沪深两市实时快讯 #$idx：硬科技板块持续活跃",
                content = "据市场实时监测数据显示，第 $idx 条 A 股快讯详情：半导体、算力基础设施与先进制造板块成交额显著放大，机构资金延续净流入态势。",
                publishTime = String.format(java.util.Locale.US, "2026-12-05 14:%02d:18", idx % 60),
                source = "新浪7×24",
                tags = listOf("A股", if (idx % 3 == 0) "焦点" else "市场"),
                docUrl = "https://finance.sina.com.cn/7x24/?id=$idx",
                important = idx % 4 == 1,
            )
        }
        return AppResult.Success(
            StockFlashPage(
                items = items,
                nextPage = page + 1,
                nextCursor = "",
                hasMore = page < 3,
                activeSource = "新浪7×24",
            ),
        )
    }
}

object PlayHmTestFixtures {
    fun sampleArticle(id: Long = 100L, title: String = "Kotlin Coroutines Deep Dive") = Article(
        id = id,
        title = title,
        author = "hongyang",
        chapter = "Kotlin/Coroutines",
        time = "2026-12-05",
        desc = "",
        link = "https://www.wanandroid.com/blog/show/$id",
        collect = false,
    )
}
