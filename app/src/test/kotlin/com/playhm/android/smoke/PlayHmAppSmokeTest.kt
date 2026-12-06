package com.playhm.android.smoke

import android.content.Context
import android.view.View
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
import com.playhm.android.core.domain.repository.StockMarketRepository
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
import com.playhm.android.feature.lab.LabActivity
import com.playhm.android.feature.lab.LabTool
import com.playhm.android.feature.lab.StockDetailActivity
import com.playhm.android.feature.lab.StockFlashDetailActivity
import com.playhm.android.feature.lab.StockFlashListActivity
import com.playhm.android.feature.lab.StockSearchActivity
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

    @Inject
    lateinit var settingsRepository: SettingsRepository

    @Inject
    lateinit var authRepository: AuthRepository

    @Inject
    lateinit var stockMarketRepository: StockMarketRepository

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
                val vp = activity.findViewById<androidx.viewpager2.widget.ViewPager2>(
                    com.playhm.android.feature.lab.R.id.vpStockHub,
                )
                vp.measure(
                    View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
                )
                vp.layout(0, 0, 1080, 1920)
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
    fun `smoke 09 - Both top-right A-Share search entries open StockSearchActivity and navigate to StockDetailActivity with Pankou and Intraday K-Line switching`() {
        // Entry 1: LabActivity flash card top-right search capsule
        ActivityScenario.launch<LabActivity>(LabActivity.createIntent(appContext)).use { scenario ->
            scenario.onActivity { activity ->
                val searchBtn = activity.findViewById<View>(
                    com.playhm.android.feature.lab.R.id.btnLabStockSearch,
                )
                assertThat(searchBtn).isNotNull()
                searchBtn.performClick()
                val next = shadowOf(activity).nextStartedActivity
                assertThat(next).isNotNull()
                assertThat(next.component?.className).isEqualTo(StockSearchActivity::class.java.name)
            }
        }

        // Entry 2: StockFlashListActivity toolbar top-right search capsule
        ActivityScenario.launch<StockFlashListActivity>(StockFlashListActivity.createIntent(appContext)).use { scenario ->
            scenario.onActivity { activity ->
                val toolbarSearchBtn = activity.findViewById<View>(
                    com.playhm.android.feature.lab.R.id.btnFlashStockSearch,
                )
                assertThat(toolbarSearchBtn).isNotNull()
                toolbarSearchBtn.performClick()
                val next = shadowOf(activity).nextStartedActivity
                assertThat(next).isNotNull()
                assertThat(next.component?.className).isEqualTo(StockSearchActivity::class.java.name)
            }
        }

        // StockSearchActivity -> query "600519" -> click result -> StockDetailActivity -> switch Intraday / K-Line
        var detailIntent: android.content.Intent? = null
        ActivityScenario.launch<StockSearchActivity>(StockSearchActivity.createIntent(appContext)).use { searchScenario ->
            searchScenario.onActivity { searchActivity ->
                shadowOf(android.os.Looper.getMainLooper()).idle()
                val indicesContainer = searchActivity.findViewById<android.widget.LinearLayout>(
                    com.playhm.android.feature.lab.R.id.containerCoreIndices,
                )
                assertThat(indicesContainer.childCount).isEqualTo(3)

                val queryEdit = searchActivity.findViewById<android.widget.EditText>(
                    com.playhm.android.feature.lab.R.id.etStockSearchQuery,
                )
                queryEdit.setText("600519")
                queryEdit.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)
                shadowOf(android.os.Looper.getMainLooper()).idle()

                val rv = searchActivity.findViewById<androidx.recyclerview.widget.RecyclerView>(
                    com.playhm.android.feature.lab.R.id.rvStockSearchResults,
                )
                assertThat(rv.visibility).isEqualTo(View.VISIBLE)
                assertThat(rv.adapter?.itemCount).isGreaterThan(0)

                rv.measure(
                    View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
                )
                rv.layout(0, 0, 1080, 1920)
                val firstHolder = rv.findViewHolderForAdapterPosition(0)
                assertThat(firstHolder).isNotNull()
                firstHolder!!.itemView.performClick()

                detailIntent = shadowOf(searchActivity).nextStartedActivity
                assertThat(detailIntent).isNotNull()
                assertThat(detailIntent!!.component?.className).isEqualTo(StockDetailActivity::class.java.name)
            }
        }

        ActivityScenario.launch<StockDetailActivity>(detailIntent!!).use { detailScenario ->
            detailScenario.onActivity { detailActivity ->
                shadowOf(android.os.Looper.getMainLooper()).idle()
                val stockName = detailActivity.findViewById<TextView>(
                    com.playhm.android.feature.lab.R.id.tvStockDetailName,
                )
                val latestPrice = detailActivity.findViewById<TextView>(
                    com.playhm.android.feature.lab.R.id.tvHeroLatestPrice,
                )
                val pankouGrid = detailActivity.findViewById<android.widget.LinearLayout>(
                    com.playhm.android.feature.lab.R.id.containerPankouGrid,
                )
                val orderBookCard = detailActivity.findViewById<View>(
                    com.playhm.android.feature.lab.R.id.cardStockOrderBook,
                )
                val qfqBadge = detailActivity.findViewById<View>(
                    com.playhm.android.feature.lab.R.id.tvChartQfqBadge,
                )
                assertThat(stockName.text.toString()).isEqualTo("贵州茅台")
                assertThat(latestPrice.text.toString()).isEqualTo("1528.00")
                assertThat(pankouGrid.childCount).isEqualTo(5) // 15 metrics across 5 rows of 3
                assertThat(orderBookCard.visibility).isEqualTo(View.VISIBLE)
                assertThat(qfqBadge.visibility).isEqualTo(View.GONE)

                // Switch from Intraday 1D -> Day K -> Week K -> Month K -> 5D
                detailActivity.findViewById<View>(
                    com.playhm.android.feature.lab.R.id.tabPeriodKlineDay,
                ).performClick()
                shadowOf(android.os.Looper.getMainLooper()).idle()
                assertThat(qfqBadge.visibility).isEqualTo(View.VISIBLE)

                detailActivity.findViewById<View>(
                    com.playhm.android.feature.lab.R.id.tabPeriodKlineWeek,
                ).performClick()
                shadowOf(android.os.Looper.getMainLooper()).idle()
                assertThat(qfqBadge.visibility).isEqualTo(View.VISIBLE)

                detailActivity.findViewById<View>(
                    com.playhm.android.feature.lab.R.id.tabPeriodIntraday5d,
                ).performClick()
                shadowOf(android.os.Looper.getMainLooper()).idle()
                assertThat(qfqBadge.visibility).isEqualTo(View.GONE)
            }
        }
    }

    @Test
    fun `smoke 10 - Watchlist add from Search right button and Detail top-right buttons, Room DB persistence, and dual-tab 30-per-page Hub`() {
        // 1. Real Room SQLite Database verification: newest added at position 0 + 30-per-page pagination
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
                            addedAt = 1_000L + i, // sz000035 has largest addedAt (1035)
                        ),
                    )
                }
                val page1 = dao.getWatchlistPage(limit = WatchlistStockItem.PAGE_SIZE, offset = 0)
                val page2 = dao.getWatchlistPage(limit = WatchlistStockItem.PAGE_SIZE, offset = 30)
                assertThat(page1).hasSize(30)
                assertThat(page2).hasSize(5)
                // Newest added item must be at index 0 (first position)
                assertThat(page1.first().symbol).isEqualTo("sz000035")
                assertThat(page1.last().symbol).isEqualTo("sz000006")
                assertThat(page2.first().symbol).isEqualTo("sz000005")
            }
        } finally {
            db.close()
        }

        // 2. Add stock #1 ("sh600519" 贵州茅台) via Search list right-side button (`btnItemToggleWatchlist`)
        ActivityScenario.launch<StockSearchActivity>(StockSearchActivity.createIntent(appContext)).use { searchScenario ->
            searchScenario.onActivity { searchActivity ->
                shadowOf(android.os.Looper.getMainLooper()).idle()
                val queryEdit = searchActivity.findViewById<android.widget.EditText>(
                    com.playhm.android.feature.lab.R.id.etStockSearchQuery,
                )
                queryEdit.setText("600519")
                queryEdit.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)
                shadowOf(android.os.Looper.getMainLooper()).idle()

                val rv = searchActivity.findViewById<androidx.recyclerview.widget.RecyclerView>(
                    com.playhm.android.feature.lab.R.id.rvStockSearchResults,
                )
                rv.measure(
                    View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
                )
                rv.layout(0, 0, 1080, 1920)
                val firstHolder = rv.findViewHolderForAdapterPosition(0)
                assertThat(firstHolder).isNotNull()

                val rightWatchBtn = firstHolder!!.itemView.findViewById<TextView>(
                    com.playhm.android.feature.lab.R.id.btnItemToggleWatchlist,
                )
                assertThat(rightWatchBtn).isNotNull()
                rightWatchBtn.performClick()
                shadowOf(android.os.Looper.getMainLooper()).idle()
            }
        }

        // 3. Add stock #2 ("sz300750" 宁德时代) via StockDetailActivity Pankou top-right button (`btnPankouWatchlist`)
        ActivityScenario.launch<StockDetailActivity>(
            StockDetailActivity.createIntent(appContext, symbol = "sz300750", initialName = "宁德时代"),
        ).use { detailScenario ->
            detailScenario.onActivity { detailActivity ->
                shadowOf(android.os.Looper.getMainLooper()).idle()
                val topRightBtn = detailActivity.findViewById<TextView>(
                    com.playhm.android.feature.lab.R.id.btnStockDetailWatchlist,
                )
                val pankouRightBtn = detailActivity.findViewById<TextView>(
                    com.playhm.android.feature.lab.R.id.btnPankouWatchlist,
                )
                assertThat(topRightBtn).isNotNull()
                assertThat(pankouRightBtn).isNotNull()

                pankouRightBtn.performClick()
                shadowOf(android.os.Looper.getMainLooper()).idle()
                assertThat(topRightBtn.text.toString()).contains("✓")
                assertThat(pankouRightBtn.text.toString()).contains("✓")
            }
        }

        // 4. Populate 32 more stocks before adding a brand-new stock ("sz002594" 比亚迪) so total > 30,
        //    verifying 30-per-page initial load, upward loadMore(), newest-at-index-0, and dual-tab switching
        runBlocking {
            for (i in 1..32) {
                val code = String.format(java.util.Locale.US, "601%03d", i)
                stockMarketRepository.addToWatchlist(
                    symbol = "sh$code",
                    code = code,
                    name = "样本A股$i",
                    board = StockMarketBoard.SH_MAIN,
                    price = 20.0 + i,
                    change = 0.35,
                    changePercent = 1.65,
                )
            }
            // Newly added stock must rank #1 (index 0)
            stockMarketRepository.addToWatchlist(
                symbol = "sz002594",
                code = "002594",
                name = "比亚迪",
                board = StockMarketBoard.SZ_MAIN,
                price = 296.80,
                change = 8.30,
                changePercent = 2.88,
            )
        }

        ActivityScenario.launch<StockFlashListActivity>(
            StockFlashListActivity.createIntent(appContext, initialTab = StockFlashListActivity.TAB_WATCHLIST),
        ).use { hubScenario ->
            hubScenario.onActivity { hubActivity ->
                shadowOf(android.os.Looper.getMainLooper()).idle()
                val vp = hubActivity.findViewById<androidx.viewpager2.widget.ViewPager2>(
                    com.playhm.android.feature.lab.R.id.vpStockHub,
                )
                val tabWatchlist = hubActivity.findViewById<TextView>(
                    com.playhm.android.feature.lab.R.id.tabStockHubWatchlist,
                )
                val tabFlash = hubActivity.findViewById<TextView>(
                    com.playhm.android.feature.lab.R.id.tabStockHubFlash,
                )
                assertThat(vp.currentItem).isEqualTo(StockFlashListActivity.TAB_WATCHLIST)
                assertThat(tabWatchlist.text.toString()).contains("35")

                vp.measure(
                    View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
                )
                vp.layout(0, 0, 1080, 1920)
                shadowOf(android.os.Looper.getMainLooper()).idle()

                val rvWatch = hubActivity.findViewById<androidx.recyclerview.widget.RecyclerView>(
                    com.playhm.android.feature.lab.R.id.rvWatchlistStocks,
                )
                assertThat(rvWatch).isNotNull()
                val watchConcat = rvWatch.adapter as androidx.recyclerview.widget.ConcatAdapter
                val watchAdapter = watchConcat.adapters.first()
                // Page 1 strictly loads 30 items
                assertThat(watchAdapter.itemCount).isEqualTo(30)

                rvWatch.measure(
                    View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
                )
                rvWatch.layout(0, 0, 1080, 1920)
                val topHolder = rvWatch.findViewHolderForAdapterPosition(0)
                assertThat(topHolder).isNotNull()
                val topName = topHolder!!.itemView.findViewById<TextView>(
                    com.playhm.android.feature.lab.R.id.tvWatchlistStockName,
                )
                // Most recently added stock ("比亚迪") is at index 0
                assertThat(topName.text.toString()).isEqualTo("比亚迪")

                // Scroll downward to trigger upward pagination (`loadMore`) -> loads remaining 5 items (total 35)
                rvWatch.measure(
                    View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY),
                )
                rvWatch.layout(0, 0, 1080, 600)
                repeat(8) {
                    rvWatch.scrollBy(0, 800)
                }
                shadowOf(android.os.Looper.getMainLooper()).idle()
                assertThat(watchAdapter.itemCount).isEqualTo(35)

                // Switch between Watchlist Tab (0) and 24h Flash Tab (1)
                tabFlash.performClick()
                shadowOf(android.os.Looper.getMainLooper()).idle()
                assertThat(vp.currentItem).isEqualTo(StockFlashListActivity.TAB_FLASH)

                tabWatchlist.performClick()
                shadowOf(android.os.Looper.getMainLooper()).idle()
                assertThat(vp.currentItem).isEqualTo(StockFlashListActivity.TAB_WATCHLIST)
            }
        }
    }
}
