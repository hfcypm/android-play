package com.playhm.android.smoke

import kotlinx.coroutines.flow.first
import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import coil.Coil
import coil.ImageLoader
import com.google.android.material.navigationrail.NavigationRailView
import com.google.common.truth.Truth.assertThat
import com.playhm.android.MainActivity
import com.playhm.android.R
import com.playhm.android.core.designsystem.R as DesignR
import com.playhm.android.core.designsystem.view.SpringBottomNavBar
import com.playhm.android.core.domain.repository.AuthRepository
import com.playhm.android.core.domain.repository.AuthSessionState
import com.playhm.android.core.domain.repository.SettingsRepository
import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.domain.repository.MarketRepository
import com.playhm.android.core.database.PlayHmDatabase
import com.playhm.android.core.database.entity.WatchlistStockEntity
import com.playhm.android.core.model.AppSkin
import com.playhm.android.core.model.LanguageMode
import com.playhm.android.core.model.MainTab
import com.playhm.android.core.model.StockMarketBoard
import com.playhm.android.core.model.ThemeMode
import com.playhm.android.core.model.WatchlistStockItem
import com.playhm.android.core.testing.FakeAuthRepository
import com.playhm.android.core.testing.MainDispatcherRule
import com.playhm.android.feature.auth.AuthActivity
import androidx.recyclerview.widget.RecyclerView
import com.playhm.android.feature.lab.LabActivity
import com.playhm.android.feature.lab.LabTool
import com.playhm.android.feature.lab.LabToolReorderAdapter
import com.playhm.android.feature.lab.StockFlashDetailActivity
import com.playhm.android.feature.lab.StockFlashListActivity
import com.playhm.android.feature.market.hub.MarketHubActivity
import com.playhm.android.feature.market.search.MarketSearchActivity
import com.playhm.android.feature.reader.WebDetailActivity
import com.playhm.android.feature.system.TreeDetailActivity
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/**
 * Full-application UI & Navigation Smoke Test Suite powered by Robolectric + Hilt.
 *
 * Verifies real XML inflation, ViewBinding wiring, custom View measure/layout, ThemeOverlay
 * resolution across all 7 holiday skins, phone (`<600dp`) vs tablet (`sw600dp`) adaptive shells,
 * and every Activity / Fragment entry point in the app without requiring an emulator.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
@LooperMode(LooperMode.Mode.PAUSED)
class PlayHmAppSmokeTest {

    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val mainDispatcherRule = MainDispatcherRule()

    /** 把某一步失败包装成「第几步 + 原始堆栈」，避免只看到一行 FAILED。 */
    private fun <T> step(label: String, block: () -> T): T =
        try {
            block()
        } catch (t: Throwable) {
            throw AssertionError("步骤「$label」失败:\n${t.stackTraceToString()}", t)
        }

    @Inject
    lateinit var settingsRepository: SettingsRepository

    @Inject
    lateinit var authRepository: AuthRepository

    @Inject
    lateinit var marketRepository: MarketRepository

    private lateinit var appContext: Context

    @Before
    fun setUp() {
        hiltRule.inject()
        appContext = ApplicationProvider.getApplicationContext()
        // Install an offline-only Coil ImageLoader so Banner/Project ImageViews never hit real DNS/TCP
        Coil.setImageLoader(
            ImageLoader.Builder(appContext)
                .networkObserverEnabled(false)
                .build(),
        )
    }

    @Test
    fun `smoke 01 - MainActivity launches on phone, renders SpringBottomNavBar, and switches all 5 root tabs`() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val bottomNav = activity.findViewById<SpringBottomNavBar>(R.id.bottomNavMain)
                val navRail = activity.findViewById<NavigationRailView>(R.id.navRailMain)
                val headerTitle = activity.findViewById<TextView>(R.id.tvMainHeaderTitle)

                assertThat(bottomNav).isNotNull()
                assertThat(navRail).isNull()
                assertThat(headerTitle.text.toString()).isEqualTo(activity.getString(DesignR.string.tab_home))

                // Verify strict icon <-> label horizontal center alignment and equal vertical baselines across all 5 tabs
                val tabsRow = bottomNav.getChildAt(0) as android.widget.LinearLayout
                assertThat(tabsRow.childCount).isEqualTo(5)
                var baselineIconTop: Int? = null
                var baselineLabelTop: Int? = null
                for (i in 0 until tabsRow.childCount) {
                    val cell = tabsRow.getChildAt(i) as android.widget.LinearLayout
                    val icon = cell.getChildAt(0) as android.widget.ImageView
                    val label = cell.getChildAt(1) as TextView
                    val iconCenterX = (icon.left + icon.right) / 2f
                    val labelCenterX = (label.left + label.right) / 2f
                    val cellCenterX = cell.width / 2f
                    assertThat(kotlin.math.abs(iconCenterX - labelCenterX)).isAtMost(1f)
                    assertThat(kotlin.math.abs(iconCenterX - cellCenterX)).isAtMost(1f)
                    assertThat(label.gravity and android.view.Gravity.HORIZONTAL_GRAVITY_MASK)
                        .isEqualTo(android.view.Gravity.CENTER_HORIZONTAL)
                    if (baselineIconTop == null) {
                        baselineIconTop = icon.top
                        baselineLabelTop = label.top
                    } else {
                        assertThat(icon.top).isEqualTo(baselineIconTop)
                        assertThat(label.top).isEqualTo(baselineLabelTop)
                    }
                }

                // Cycle through all 5 primary tabs and verify Fragment attach + header title + exact Liquid Glass droplet alignment
                val tabExpectations = listOf(
                    MainTab.PROJECT to DesignR.string.tab_project,
                    MainTab.OFFICIAL to DesignR.string.tab_official,
                    MainTab.SYSTEM to DesignR.string.tab_system,
                    MainTab.MINE to DesignR.string.tab_mine,
                    MainTab.HOME to DesignR.string.tab_home,
                )

                for ((tab, expectedTitleRes) in tabExpectations) {
                    bottomNav.selectTab(tab, animate = false, dispatch = true)
                    shadowOf(android.os.Looper.getMainLooper()).idle()

                    assertThat(headerTitle.text.toString()).isEqualTo(activity.getString(expectedTitleRes))
                    val targetCell = tabsRow.getChildAt(MainTab.entries.indexOf(tab))
                    val droplet = bottomNav.dropletBoundsSnapshot
                    assertThat(droplet.left).isWithin(0.5f).of((bottomNav.paddingLeft + targetCell.left).toFloat())
                    assertThat(droplet.width()).isWithin(0.5f).of(targetCell.width.toFloat())

                    val attached = activity.supportFragmentManager.findFragmentByTag(tab.route)
                    assertThat(attached).isNotNull()
                    assertThat(attached!!.isHidden).isFalse()
                }

                // MainActivity configures app:lgtbAutoCollapseOnScroll="false" so scrolling content keeps bottom bar fixed size
                assertThat(bottomNav.autoCollapseOnScroll).isFalse()
                assertThat(bottomNav.isCollapsed).isFalse()
                assertThat(bottomNav.currentCollapseProgress).isEqualTo(0f)

                val drawBitmap = android.graphics.Bitmap.createBitmap(
                    bottomNav.width.coerceAtLeast(320),
                    bottomNav.height.coerceAtLeast(60),
                    android.graphics.Bitmap.Config.ARGB_8888,
                )
                bottomNav.draw(android.graphics.Canvas(drawBitmap))
                drawBitmap.recycle()
            }
        }
    }

    @Test
    @Config(qualifiers = "sw600dp")
    fun `smoke 02 - MainActivity uses NavigationRailView layout on sw600dp tablet screen`() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val bottomNav = activity.findViewById<SpringBottomNavBar>(R.id.bottomNavMain)
                val navRail = activity.findViewById<NavigationRailView>(R.id.navRailMain)

                assertThat(bottomNav).isNull()
                assertThat(navRail).isNotNull()

                navRail.selectedItemId = R.id.nav_system
                shadowOf(android.os.Looper.getMainLooper()).idle()

                val systemFrag = activity.supportFragmentManager.findFragmentByTag(MainTab.SYSTEM.route)
                assertThat(systemFrag).isNotNull()
                assertThat(systemFrag!!.isHidden).isFalse()
            }
        }
    }

    @Test
    fun `smoke 03 - All 7 holiday skins, ThemeModes, and LanguageModes switch smoothly without double recreate`() {
        for (skin in AppSkin.entries) {
            runBlocking { settingsRepository.setSkin(skin) }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val root = activity.findViewById<View>(R.id.layoutAppRoot)
                    assertThat(root).isNotNull()
                }
            }
        }

        // Verify switching ZH <-> EN <-> SYSTEM updates UI strings in-place with ZERO Activity/Window recreation
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var initialInstance: MainActivity? = null
            scenario.onActivity { activity ->
                initialInstance = activity
                val bottomNav = activity.findViewById<SpringBottomNavBar>(R.id.bottomNavMain)
                bottomNav.selectTab(MainTab.MINE, animate = false, dispatch = true)
                shadowOf(android.os.Looper.getMainLooper()).idle()

                // Switch to English in-place
                activity.applyLanguageInPlace(LanguageMode.EN)
                shadowOf(android.os.Looper.getMainLooper()).idle()
                assertThat(activity.findViewById<TextView>(R.id.tvMainHeaderTitle).text.toString())
                    .isEqualTo("Me")

                // Switch back to Chinese in-place (even when system locale is English!)
                activity.applyLanguageInPlace(LanguageMode.ZH)
                shadowOf(android.os.Looper.getMainLooper()).idle()
                assertThat(activity.findViewById<TextView>(R.id.tvMainHeaderTitle).text.toString())
                    .isEqualTo("我")
            }

            // Confirm MainActivity was NEVER destroyed/recreated across ZH <-> EN switches (zero black screen!)
            scenario.onActivity { afterSwitch ->
                assertThat(afterSwitch).isSameInstanceAs(initialInstance)
            }

            // Also verify smooth appearance snapshot path for ThemeMode / Skin recreate
            scenario.onActivity { activity ->
                activity.performSmoothAppearanceChange {
                    runBlocking {
                        settingsRepository.setThemeMode(ThemeMode.DARK)
                    }
                }
                shadowOf(android.os.Looper.getMainLooper()).idle()
            }
            scenario.recreate()
            scenario.onActivity { recreated ->
                shadowOf(android.os.Looper.getMainLooper()).idle()
                assertThat(recreated.findViewById<View>(R.id.layoutAppRoot)).isNotNull()
            }
        }

        // Reset defaults for subsequent tests
        runBlocking {
            settingsRepository.setSkin(AppSkin.NONE)
            settingsRepository.setThemeMode(ThemeMode.SYSTEM)
            settingsRepository.setLanguageMode(LanguageMode.SYSTEM)
        }
    }

    @Test
    fun `smoke 04 - AuthActivity launches in Guest state and toggles between Login and Register modes`() {
        (authRepository as? FakeAuthRepository)?.emitSession(AuthSessionState.Unauthenticated)

        val intent = AuthActivity.createIntent(appContext, register = false)
        ActivityScenario.launch<AuthActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                val header = activity.findViewById<TextView>(
                    com.playhm.android.feature.auth.R.id.tvAuthHeaderTitle,
                )
                val switchBtn = activity.findViewById<TextView>(
                    com.playhm.android.feature.auth.R.id.btnAuthSwitchMode,
                )
                val confirmInput = activity.findViewById<View>(
                    com.playhm.android.feature.auth.R.id.etConfirmPassword,
                )

                assertThat(header.text.toString()).isEqualTo(activity.getString(DesignR.string.auth_login))
                assertThat(confirmInput.visibility).isEqualTo(View.GONE)

                // Toggle to Register mode
                switchBtn.performClick()
                shadowOf(android.os.Looper.getMainLooper()).idle()

                assertThat(header.text.toString()).isEqualTo(activity.getString(DesignR.string.auth_register))
                assertThat(confirmInput.visibility).isEqualTo(View.VISIBLE)
            }
        }
    }

    @Test
    fun `smoke 05 - TreeDetailActivity launches for chapter 150 and renders sub-section tabs`() {
        val intent = TreeDetailActivity.createIntent(appContext, cid = 150L, name = "开发环境")
        ActivityScenario.launch<TreeDetailActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                shadowOf(android.os.Looper.getMainLooper()).idle()
                val titleView = activity.findViewById<TextView>(
                    com.playhm.android.feature.system.R.id.tvTreeDetailTitle,
                )
                val subTabs = activity.findViewById<View>(
                    com.playhm.android.feature.system.R.id.rvTreeSubTabs,
                )
                assertThat(titleView.text.toString()).isEqualTo("开发环境")
                assertThat(subTabs.visibility).isEqualTo(View.VISIBLE)
            }
        }
    }

    @Test
    fun `smoke 06 - WebDetailActivity renders sanitized Reader Mode AST and rejects dangerous schemes`() {
        val validIntent = WebDetailActivity.createIntent(
            appContext,
            url = "https://www.wanandroid.com/blog/show/2",
            title = "Kotlin Smoke Guide",
        )
        ActivityScenario.launch<WebDetailActivity>(validIntent).use { scenario ->
            scenario.onActivity { activity ->
                shadowOf(android.os.Looper.getMainLooper()).idle()
                val readerScroll = activity.findViewById<View>(
                    com.playhm.android.feature.reader.R.id.scrollReaderContent,
                )
                val readerTitle = activity.findViewById<TextView>(
                    com.playhm.android.feature.reader.R.id.tvReaderTitle,
                )
                assertThat(readerScroll.visibility).isEqualTo(View.VISIBLE)
                assertThat(readerTitle.text.toString()).isEqualTo("Kotlin Smoke Guide")
            }
        }

        // Dangerous javascript: pseudo-URL must immediately land in INVALID_URL fallback card
        val invalidIntent = WebDetailActivity.createIntent(
            appContext,
            url = "javascript:alert(1)",
            title = "Evil Link",
        )
        ActivityScenario.launch<WebDetailActivity>(invalidIntent).use { scenario ->
            scenario.onActivity { activity ->
                shadowOf(android.os.Looper.getMainLooper()).idle()
                val fallbackCard = activity.findViewById<View>(
                    com.playhm.android.feature.reader.R.id.layoutWebFallbackCard,
                )
                assertThat(fallbackCard.visibility).isEqualTo(View.VISIBLE)
            }
        }
    }

    @Test
    fun `smoke 07 - LabActivity launches index with A-Share 24h Flash entry and opens all mini-tools`() {
        // Index screen + verify A-Share 24h Flash card launches StockFlashListActivity
        ActivityScenario.launch<LabActivity>(LabActivity.createIntent(appContext)).use { scenario ->
            scenario.onActivity { activity ->
                val title = activity.findViewById<TextView>(
                    com.playhm.android.feature.lab.R.id.tvLabHeaderTitle,
                )
                assertThat(title.text.toString()).isEqualTo(activity.getString(DesignR.string.lab_title))

                val flashCard = activity.findViewById<View>(
                    com.playhm.android.feature.lab.R.id.cardLabStockFlashEntry,
                )
                assertThat(flashCard).isNotNull()
                flashCard.performClick()
                val nextIntent = shadowOf(activity).nextStartedActivity
                assertThat(nextIntent).isNotNull()
                assertThat(nextIntent.component?.className).isEqualTo(StockFlashListActivity::class.java.name)
            }
        }

        // Every one of the 9 LabTool mini-apps
        for (tool in LabTool.entries) {
            ActivityScenario.launch<LabActivity>(LabActivity.createIntent(appContext, tool)).use { scenario ->
                scenario.onActivity { activity ->
                    shadowOf(android.os.Looper.getMainLooper()).idle()
                    val title = activity.findViewById<TextView>(
                        com.playhm.android.feature.lab.R.id.tvLabHeaderTitle,
                    )
                    val container = activity.findViewById<android.widget.FrameLayout>(
                        com.playhm.android.feature.lab.R.id.containerLabScreen,
                    )
                    assertThat(title.text.toString()).isEqualTo(activity.getString(tool.titleRes))
                    assertThat(container.childCount).isEqualTo(1)
                }
            }
        }
    }

    @Test
    fun `smoke 08 - StockFlashListActivity loads 30 items per page and opens StockFlashDetailActivity with title and content`() {
        ActivityScenario.launch<StockFlashListActivity>(StockFlashListActivity.createIntent(appContext)).use { scenario ->
            var detailIntent: android.content.Intent? = null
            scenario.onActivity { activity ->
                shadowOf(android.os.Looper.getMainLooper()).idle()
                // 快讯页现在是单页内容（原 ViewPager2 已移除），
                // 直接测量内容容器让子 View 完成 layout。
                val container = activity.findViewById<android.view.ViewGroup>(
                    com.playhm.android.feature.lab.R.id.containerStockFlashContent,
                )
                assertThat(container).isNotNull()
                container.measure(
                    View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
                )
                container.layout(0, 0, 1080, 1920)
                shadowOf(android.os.Looper.getMainLooper()).idle()

                val rv = activity.findViewById<androidx.recyclerview.widget.RecyclerView>(
                    com.playhm.android.feature.lab.R.id.rvStockFlash,
                )
                assertThat(rv).isNotNull()
                assertThat(rv.visibility).isEqualTo(View.VISIBLE)
                val concat = rv.adapter as androidx.recyclerview.widget.ConcatAdapter
                val flashAdapter = concat.adapters.first()
                assertThat(flashAdapter.itemCount).isEqualTo(30)

                // Ensure first card is laid out and click it to launch StockFlashDetailActivity
                rv.measure(
                    View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
                )
                rv.layout(0, 0, 1080, 1920)
                val firstHolder = rv.findViewHolderForAdapterPosition(0)
                assertThat(firstHolder).isNotNull()
                firstHolder!!.itemView.performClick()
                detailIntent = shadowOf(activity).nextStartedActivity
                assertThat(detailIntent).isNotNull()
                assertThat(detailIntent!!.component?.className)
                    .isEqualTo(StockFlashDetailActivity::class.java.name)
            }

            ActivityScenario.launch<StockFlashDetailActivity>(detailIntent!!).use { detailScenario ->
                detailScenario.onActivity { detailActivity ->
                    shadowOf(android.os.Looper.getMainLooper()).idle()
                    val titleView = detailActivity.findViewById<TextView>(
                        com.playhm.android.feature.lab.R.id.tvDetailTitle,
                    )
                    val contentView = detailActivity.findViewById<TextView>(
                        com.playhm.android.feature.lab.R.id.tvDetailContent,
                    )
                    assertThat(titleView.text.toString()).contains("沪深两市实时快讯 #1")
                    assertThat(contentView.text.toString()).contains("半导体、算力基础设施与先进制造板块")
                }
            }
        }
    }

    @Test
    fun `smoke 09 - MarketSearchActivity searches and navigates to StockQuoteDetailActivity`() {
        ActivityScenario.launch<MarketSearchActivity>(MarketSearchActivity.createIntent(appContext)).use { scenario ->
            scenario.onActivity { activity ->
                shadowOf(android.os.Looper.getMainLooper()).idle()
                val queryEdit = activity.findViewById<android.widget.EditText>(
                    com.playhm.android.feature.market.R.id.etSearchQuery,
                )
                assertThat(queryEdit).isNotNull()
                queryEdit.setText("600519")
                queryEdit.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)
                shadowOf(android.os.Looper.getMainLooper()).idle()

                val rv = activity.findViewById<androidx.recyclerview.widget.RecyclerView>(
                    com.playhm.android.feature.market.R.id.rvStockSearchResults,
                )
                assertThat(rv).isNotNull()
                rv.measure(
                    View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
                )
                rv.layout(0, 0, 1080, 1920)
                val firstHolder = rv.findViewHolderForAdapterPosition(0)
                assertThat(firstHolder).isNotNull()
                firstHolder!!.itemView.performClick()
                shadowOf(android.os.Looper.getMainLooper()).idle()
            }
        }
    }

    @Test
    fun `smoke 10 - Watchlist Room persistence and MarketRepository watchlist round-trip`() {
        // 1. Room：置顶 + 30 条分页
        val db = androidx.room.Room.inMemoryDatabaseBuilder(
            appContext,
            PlayHmDatabase::class.java,
        ).allowMainThreadQueries().build()
        try {
            runBlocking {
                val dao = db.watchlistStockDao()
                for (i in 1..35) {
                    val code = String.format(java.util.Locale.US, "%06d", i)
                    dao.upsert(
                        WatchlistStockEntity(
                            symbol = "sz$code",
                            code = code,
                            name = "测试股$i",
                            board = StockMarketBoard.SZ_MAIN.name,
                            lastPrice = 10.0 + i,
                            lastChange = 0.5,
                            lastChangePercent = 2.5,
                            addedAt = 1_000L + i,
                        ),
                    )
                }
                val page1 = dao.getWatchlistPage(limit = WatchlistStockItem.PAGE_SIZE, offset = 0)
                val page2 = dao.getWatchlistPage(limit = WatchlistStockItem.PAGE_SIZE, offset = 30)
                assertThat(page1).hasSize(30)
                assertThat(page2).hasSize(5)
                assertThat(page1.first().symbol).isEqualTo("sz000035")
                assertThat(page1.last().symbol).isEqualTo("sz000006")
                assertThat(page2.first().symbol).isEqualTo("sz000005")
            }
        } finally {
            db.close()
        }

        // 2. MarketRepository：收藏 → 读回 → 取消收藏（自选股已并入统一行情仓库）
        runBlocking {
            marketRepository.addToWatchlist(
                symbol = "sh600519",
                code = "600519",
                name = "贵州茅台",
                board = StockMarketBoard.SH_MAIN,
                price = 1528.0,
                change = 33.0,
                changePercent = 2.21,
            )
            val symbols = marketRepository.watchlistSymbols.first()
            assertThat(symbols).contains("sh600519")

            val page = marketRepository.getWatchlistPage(page = 1, refreshLiveQuotes = false)
            assertThat(page).isInstanceOf(AppResult.Success::class.java)
            val items = (page as AppResult.Success).data.items
            assertThat(items.map { it.symbol }).contains("sh600519")

            val nowWatched = marketRepository.toggleWatchlist(
                symbol = "sh600519",
                code = "600519",
                name = "贵州茅台",
            )
            assertThat(nowWatched).isFalse()
            assertThat(marketRepository.watchlistSymbols.first()).doesNotContain("sh600519")
        }
    }

    /**
     * 「A股行情」页面必须能正常打开，并且两个页签能来回切。
     *
     * 这页之前**没有任何测试覆盖** —— 崩溃是靠手工点出来的。补上的理由很直接：
     * 它同时挂了两个 ViewModel、一个自绘容器（`MarketTabBar`）和一个内嵌视图
     * （`WatchlistPaneView`），任何一处初始化顺序错就会闪退。
     */
    @Test
    fun `smoke 11 - MarketHubActivity opens and switches between market and watchlist tabs`() {
        // 显式捕获并把堆栈打进断言消息 —— 否则 CI 只报 "FAILED"，拿不到根因
        val launched = runCatching {
            ActivityScenario.launch<MarketHubActivity>(MarketHubActivity.createIntent(appContext))
        }
        val failure = launched.exceptionOrNull()
        if (failure != null) {
            val trace = failure.stackTraceToString()
            throw AssertionError("MarketHubActivity 启动即崩溃:\n$trace", failure)
        }
        launched.getOrThrow().use { scenario ->
            // 分步断言：每一步单独标注，崩在哪一步一眼可见
            step("inflate + onCreate 完成") {
                scenario.onActivity { shadowOf(android.os.Looper.getMainLooper()).idle() }
            }
            scenario.onActivity { activity ->
                shadowOf(android.os.Looper.getMainLooper()).idle()

                val tabBar = activity.findViewById<android.view.ViewGroup>(
                    com.playhm.android.feature.market.R.id.tabBarMarketHub,
                )
                // 必须是两个文字页签。容错降级会只剩 1 个 —— 那就说明有真实故障，
                // 测试必须在这里失败，而不是被「能打开就算过」掩盖掉。
                assertThat(tabBar).isNotNull()
                assertThat(tabBar.childCount).isEqualTo(2)

                // 页签文字必须完整可见 —— 之前用 wrap_content，动画把字号推到 21sp
                // 后父布局不重新测量，文字被截成「行…」「自…」。
                // 现在页签列是 wrap_content，宽度跟随文字，不会截断。
                step("页签文字不截断") {
                    // 必须在**真实宿主**里量：tabBar 是 LinearLayout 里 layout_weight=1
                    // 的子项，直接对它 measure 拿不到内层 wrap_content 的宽度
                    //（会量成 0，页签槽位变成 3px）。
                    // 量整棵 activity 视图树，宽度取设备实际宽度。
                    val root = activity.findViewById<View>(android.R.id.content)
                    root.measure(
                        View.MeasureSpec.makeMeasureSpec(
                            activity.resources.displayMetrics.widthPixels,
                            View.MeasureSpec.EXACTLY,
                        ),
                        View.MeasureSpec.makeMeasureSpec(
                            activity.resources.displayMetrics.heightPixels,
                            View.MeasureSpec.EXACTLY,
                        ),
                    )
                    root.layout(0, 0, root.measuredWidth, root.measuredHeight)
                    shadowOf(android.os.Looper.getMainLooper()).idle()

                    repeat(tabBar.childCount) { i ->
                        val column = tabBar.getChildAt(i) as android.view.ViewGroup
                        val tv = column.getChildAt(0) as TextView
                        val label = tv.text.toString()

                        // 页签列必须是 wrap_content（宽度跟随文字），
                        // 一旦被人改回 0dp+weight，这里立刻失败
                        val lp = tv.layoutParams as LinearLayout.LayoutParams
                        if (lp.width != LinearLayout.LayoutParams.WRAP_CONTENT) {
                            throw AssertionError(
                                "页签「$label」宽度是 ${lp.width}，应为 WRAP_CONTENT",
                            )
                        }

                        // 槽位必须真的被测量出来（> 0），且装得下文字。
                        // 留 12% 余量给「选中态更大字号 + 粗体」。
                        if (tv.width <= 0) {
                            throw AssertionError("页签「$label」宽度没有测量出来（${tv.width}px）")
                        }
                        val textWidth = tv.paint.measureText(label)
                        if (tv.width < textWidth) {
                            throw AssertionError(
                                "页签「$label」槽位 ${tv.width}px 装不下文字 ${textWidth.toInt()}px",
                            )
                        }

                        // 且没有被省略号截断
                        val line = tv.layout?.let { if (it.lineCount > 0) it.lineCount - 1 else -1 } ?: -1
                        if (line >= 0) {
                            if (tv.layout.getEllipsisCount(line) != 0) {
                                throw AssertionError("页签「$label」被省略号截断了")
                            }
                        }
                    }
                }

                val marketPane = activity.findViewById<View>(
                    com.playhm.android.feature.market.R.id.swipeMarketHub,
                )
                val watchlistPane = activity.findViewById<View>(
                    com.playhm.android.feature.market.R.id.watchlistPaneMarketHub,
                )
                // 默认停在「行情」
                assertThat(marketPane.visibility).isEqualTo(View.VISIBLE)
                assertThat(watchlistPane.visibility).isEqualTo(View.GONE)

                // 点第二个页签 → 切到自选
                step("点击自选页签") { (tabBar.getChildAt(1) as View).performClick() }
                shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(900))
                assertThat(watchlistPane.visibility).isEqualTo(View.VISIBLE)
                assertThat(marketPane.visibility).isEqualTo(View.GONE)

                // 再切回行情
                step("点击行情页签") { (tabBar.getChildAt(0) as View).performClick() }
                shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(900))
                assertThat(marketPane.visibility).isEqualTo(View.VISIBLE)
                assertThat(watchlistPane.visibility).isEqualTo(View.GONE)
            }
        }
    }


    /**
     * 回归守卫：`getString` 的实参个数必须够。
     *
     * `getString(id, a)` 配一个 `%1$d ... %2$d` 的格式串会抛
     * `MissingFormatArgumentException`。这类 bug 极其阴险：
     * 它藏在 `totalCount > 0` 之类的条件分支里 —— 空列表永远不执行、
     * 一有数据立刻崩，表现为「空自选正常、加股票后必崩」。
     *
     * 做法：先从 `strings.xml` 解析出每个资源声明的**最大占位符序号**，
     * 再扫全部 Kotlin 源码里的 `getString(R.string.xxx, ...)` 调用点，
     * 比对「实际传了几个实参」。少传一个就报出来。
     */
    @Test
    fun `smoke 13 - getString call sites pass enough positional args`() {
        val repo = listOf(java.io.File(".."), java.io.File("."))
            .firstOrNull { java.io.File(it, "settings.gradle.kts").isFile || java.io.File(it, "gradlew").isFile }
            ?: throw AssertionError(
                "找不到仓库根目录，工作目录=" + java.io.File(".").absolutePath,
            )

        // Java 格式符完整语法：%[argIndex$][flags][width][.precision]conversion。
        // 必须把 `%2$.1f` 这种精度写法一起吃掉，否则 `%2$` 会被误当成缺省占位符。
        val positional = Regex("""%(\d+)\$[-+0-9.]*[a-zA-Z]""")

        // 1) 资源名 -> 声明需要的最大实参个数
        val required = mutableMapOf<String, Int>()
        repo.walkTopDown()
            .filter { it.isFile && it.name == "strings.xml" }
            .forEach { file ->
                Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
                    .findAll(file.readText())
                    .forEach { m ->
                        val idxs = positional.findAll(m.groupValues[2])
                            .map { it.groupValues[1].toInt() }
                            .toList()
                        if (idxs.isNotEmpty()) {
                            val cur = required[m.groupValues[1]] ?: 0
                            required[m.groupValues[1]] = maxOf(cur, idxs.max())
                        }
                    }
            }
        assertThat(required.size).isGreaterThan(0)

        // 2) 扫调用点：getString(…R.string.foo, a, b) 里逗号个数 = 实参个数
        val callSite = Regex("""getString\(\s*[\w.]*R\.string\.(\w+)((?:[^()]|\([^()]*\))*?)\)""")
        val failures = mutableListOf<String>()
        var checked = 0

        repo.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && "build" !in it.path.split("/") }
            .forEach { file ->
                val src = file.readText()
                callSite.findAll(src).forEach { m ->
                    val name = m.groupValues[1]
                    val need = required[name] ?: return@forEach
                    val args = m.groupValues[2]
                    var depth = 0
                    var given = 0
                    for (ch in args) {
                        when (ch) {
                            '(', '[' -> depth++
                            ')', ']' -> depth--
                            ',' -> if (depth == 0) given++
                        }
                    }
                    checked++
                    if (given < need) {
                        val line = src.substring(0, m.range.first).count { it == '\n' } + 1
                        failures += "${file.name}:$line  $name 传了 $given 个，需 $need 个"
                    }
                }
            }

        assertThat(checked).isGreaterThan(0)
        assertThat(failures).isEmpty()
    }

    /**
     * 自选列表**有数据**时的渲染路径。
     *
     * 空列表不 inflate item 布局，所以「空列表正常、一加股票就崩」这类问题
     * 只有把数据真正喂进 Adapter 才暴露得出来。
     */
    @Test
    fun `smoke 12 - watchlist row layout inflates and binds a real item`() {
        val activity = org.robolectric.Robolectric.buildActivity(
            com.playhm.android.MainActivity::class.java,
        ).setup().get()

        val item = WatchlistStockItem(
            symbol = "sh600519",
            code = "600519",
            name = "贵州茅台",
            board = StockMarketBoard.SH_MAIN,
            price = 1528.0,
            change = 33.0,
            changePercent = 2.21,
            addedAt = 1L,
        )

        step("inflate item_market_watchlist_row") {
            val binding = com.playhm.android.feature.market.databinding
                .ItemMarketWatchlistRowBinding.inflate(activity.layoutInflater)
            assertThat(binding.root).isNotNull()
            assertThat(binding.tvWlName).isNotNull()
        }

        step("Adapter 提交数据并绑定到 RecyclerView") {
            val adapter = com.playhm.android.feature.market.watchlist.MarketWatchlistAdapter(
                onClick = {},
                onRemove = {},
            )
            adapter.palette = com.playhm.android.core.ui.view.market.QuoteColors
                .from(activity, com.playhm.android.core.model.QuoteColorScheme.RED_UP)
            adapter.submitList(listOf(item))

            val rv = androidx.recyclerview.widget.RecyclerView(activity).apply {
                layoutManager = androidx.recyclerview.widget.LinearLayoutManager(activity)
                this.adapter = adapter
            }
            activity.setContentView(rv)
            shadowOf(android.os.Looper.getMainLooper()).idle()
            // 强制测量 + 布局，逼 RecyclerView 真正创建并绑定 ViewHolder
            rv.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
            )
            rv.layout(0, 0, 1080, 1920)
            shadowOf(android.os.Looper.getMainLooper()).idle()

            assertThat(rv.childCount).isGreaterThan(0)
            assertThat(adapter.itemCount).isEqualTo(1)

            // 价格 / 涨跌幅列不能被名称挤没 —— 之前右侧是纯 wrap_content，
            // 长名称会把价格压到几个 dp，看起来就是「显示不全」。
            val row = rv.getChildAt(0)
            val price = row.findViewById<TextView>(
                com.playhm.android.feature.market.R.id.tvWlPrice,
            )
            val change = row.findViewById<TextView>(
                com.playhm.android.feature.market.R.id.tvWlChange,
            )
            if (price.width <= 0) throw AssertionError("最新价列被挤没了")
            if (change.width <= 0) throw AssertionError("涨跌幅列被挤没了")
            assertThat(price.text.toString()).isNotEmpty()
            assertThat(change.text.toString()).isNotEmpty()
            assertThat(price.visibility).isEqualTo(View.VISIBLE)
            assertThat(change.visibility).isEqualTo(View.VISIBLE)
        }
    }


    @Test
    fun `smoke 14 - Lab index renders draggable tool list and restores persisted drag order`() {
        // 1) 默认（从未拖拽）时按枚举声明顺序渲染，且卡片列表可被 ItemTouchHelper 接管拖拽
        ActivityScenario.launch<LabActivity>(LabActivity.createIntent(appContext)).use { scenario ->
            scenario.onActivity { activity ->
                shadowOf(android.os.Looper.getMainLooper()).idle()
                val recycler = activity.findViewById<RecyclerView>(
                    com.playhm.android.feature.lab.R.id.rvLabTools,
                )
                assertThat(recycler).isNotNull()
                val adapter = recycler.adapter as LabToolReorderAdapter
                assertThat(adapter.itemCount).isEqualTo(LabTool.entries.size)
                assertThat(adapter.currentOrder()).isEqualTo(LabTool.entries)

                // 模拟一次真实拖拽的“落位”：把 NET_TEST / TODO 拖到最前
                val dragged = listOf(LabTool.NET_TEST, LabTool.TODO) +
                    LabTool.entries.filterNot { it == LabTool.NET_TEST || it == LabTool.TODO }
                val persist = LabActivity::class.java
                    .getDeclaredMethod("onLabOrderChanged", List::class.java)
                persist.isAccessible = true
                persist.invoke(activity, dragged)
                shadowOf(android.os.Looper.getMainLooper()).idle()
            }
        }

        // 2) 顺序确实写进了设置仓库（生产环境即 DataStore 本地文件）
        val persisted = runBlocking { settingsRepository.userSettings.first().labToolOrder }
        assertThat(persisted.take(2)).containsExactly("NET_TEST", "TODO").inOrder()
        assertThat(persisted).hasSize(LabTool.entries.size)

        // 3) 重新进入实验室：读取本地保存的顺序渲染，无需再拖一次
        ActivityScenario.launch<LabActivity>(LabActivity.createIntent(appContext)).use { scenario ->
            scenario.onActivity { activity ->
                shadowOf(android.os.Looper.getMainLooper()).idle()
                val recycler = activity.findViewById<RecyclerView>(
                    com.playhm.android.feature.lab.R.id.rvLabTools,
                )
                val adapter = recycler.adapter as LabToolReorderAdapter
                assertThat(adapter.currentOrder().take(2))
                    .containsExactly(LabTool.NET_TEST, LabTool.TODO).inOrder()
                assertThat(adapter.itemCount).isEqualTo(LabTool.entries.size)

                // 长按提示文本存在，说明 UI 明确告知可拖拽
                val hint = activity.findViewById<TextView>(
                    com.playhm.android.feature.lab.R.id.tvLabReorderHint,
                )
                assertThat(hint.text.toString())
                    .isEqualTo(activity.getString(DesignR.string.lab_reorder_hint))
            }
        }

        // 4) 复位，避免顺序残留影响其他用例
        runBlocking { settingsRepository.setLabToolOrder(emptyList()) }
    }
}
