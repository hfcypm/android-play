package com.playhm.android

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.os.SystemClock
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnPreDraw
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import com.playhm.android.core.designsystem.R as DesignR
import com.playhm.android.core.designsystem.theme.PlayHmThemeManager
import com.playhm.android.core.domain.repository.SettingsRepository
import com.playhm.android.core.model.AppSkin
import com.playhm.android.core.model.LanguageMode
import com.playhm.android.core.model.MainTab
import com.playhm.android.core.ui.ext.dp
import com.playhm.android.core.ui.ext.launchOnStarted
import com.playhm.android.core.ui.navigation.PlayHmNavigator
import com.playhm.android.databinding.ActivityMainBinding
import com.playhm.android.feature.auth.AuthActivity
import com.playhm.android.feature.home.HomeFragment
import com.playhm.android.feature.lab.LabActivity
import com.playhm.android.feature.mine.MineFragment
import com.playhm.android.feature.official.OfficialFragment
import com.playhm.android.feature.project.ProjectFragment
import com.playhm.android.feature.reader.WebDetailActivity
import com.playhm.android.feature.system.SystemFragment
import com.playhm.android.feature.system.TreeDetailActivity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : AppCompatActivity(), PlayHmNavigator {

    @Inject
    lateinit var settingsRepository: SettingsRepository

    private lateinit var binding: ActivityMainBinding
    private var appliedSkin: AppSkin = AppSkin.NONE
    private var appliedLocaleTags: String = ""
    private var currentTab: MainTab = MainTab.HOME
    private var snapshotCapturedThisTurn: Boolean = false
    private var handlingExplicitLanguageChange: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val initialSettings = runBlocking { settingsRepository.userSettings.first() }
        appliedSkin = initialSettings.skin
        PlayHmThemeManager.applyThemeMode(initialSettings.themeMode)
        PlayHmThemeManager.applyLanguageMode(initialSettings.languageMode)
        PlayHmThemeManager.syncContextResourcesLocale(this, initialSettings.languageMode)
        appliedLocaleTags = resources.configuration.locales.toLanguageTags()
        theme.applyStyle(PlayHmThemeManager.skinOverlayResId(appliedSkin), true)

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.skinDecorMain.skin = appliedSkin

        attachPendingTransitionCrossfadeIfAny()
        setupWindowInsets()

        currentTab = savedInstanceState?.getString(KEY_SELECTED_TAB)
            ?.let { name -> MainTab.entries.find { it.name == name } }
            ?: MainTab.HOME

        setupNavigationControls()
        switchTab(currentTab, animateNav = false)

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (currentTab != MainTab.HOME) {
                        switchTab(MainTab.HOME, animateNav = true)
                    } else {
                        finish()
                    }
                }
            },
        )

        // Recreate smoothly with crossfade overlay when Holiday Skin changes from Mine settings
        launchOnStarted {
            settingsRepository.userSettings
                .map { it.skin }
                .distinctUntilChanged()
                .collect { skin ->
                    if (skin != appliedSkin) {
                        performSmoothAppearanceChange {
                            recreate()
                        }
                    }
                }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!::binding.isInitialized) return
        val newTags = newConfig.locales.toLanguageTags()
        if (!handlingExplicitLanguageChange && newTags != appliedLocaleTags) {
            appliedLocaleTags = newTags
            refreshLocalizedUiInPlace()
        } else {
            appliedLocaleTags = newTags
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_SELECTED_TAB, currentTab.name)
    }

    override fun performSmoothAppearanceChange(action: () -> Unit) {
        if (!snapshotCapturedThisTurn) {
            captureRootSnapshotForCrossfade()
            snapshotCapturedThisTurn = true
        }
        action()
    }

    /**
     * Updates UI language 100% in-place without Activity or OS Window/Surface recreation:
     * 1. Mounts an in-window snapshot overlay onto `layoutAppRoot` on the live GPU surface.
     * 2. Applies `AppCompatDelegate.setApplicationLocales` + syncs `resources.configuration`
     *    (`android:configChanges="locale|layoutDirection"` keeps the Window alive — zero black flash).
     * 3. Refreshes header, bottom tab bar, navigation rail, and Fragment views (preserving
     *    ViewModels and `MineFragment` scroll offset), then smoothly fades out the snapshot overlay.
     */
    override fun applyLanguageInPlace(mode: LanguageMode) {
        val overlaySnapshot = captureLiveBitmap()
        val overlayView = overlaySnapshot?.let { mountInPlaceCrossfadeOverlay(it) }

        handlingExplicitLanguageChange = true
        try {
            PlayHmThemeManager.applyLanguageMode(mode)
            PlayHmThemeManager.syncContextResourcesLocale(this, mode)
            appliedLocaleTags = resources.configuration.locales.toLanguageTags()
            refreshLocalizedUiInPlace()
        } finally {
            handlingExplicitLanguageChange = false
        }

        if (overlayView != null && overlaySnapshot != null) {
            binding.layoutAppRoot.doOnPreDraw {
                overlayView.animate()
                    .alpha(0f)
                    .setDuration(IN_PLACE_LANGUAGE_FADE_MS)
                    .setInterpolator(DecelerateInterpolator())
                    .withEndAction {
                        binding.layoutAppRoot.removeView(overlayView)
                        if (!overlaySnapshot.isRecycled) {
                            overlaySnapshot.recycle()
                        }
                    }
                    .start()
            }
        }
    }

    private fun refreshLocalizedUiInPlace() {
        binding.tvMainHeaderTitle.setText(tabTitleRes(currentTab))
        binding.bottomNavMain?.refreshLocalizedLabels()
        binding.navRailMain?.menu?.let { menu ->
            MainTab.entries.forEach { tab ->
                menu.findItem(tabMenuId(tab))?.setTitle(tabTitleRes(tab))
            }
        }

        val fm = supportFragmentManager
        if (fm.isStateSaved) return

        val mineFragment = fm.findFragmentByTag(MainTab.MINE.route) as? MineFragment
        val savedMineScrollY = mineFragment?.snapshotScrollPosition()
        if (savedMineScrollY != null && savedMineScrollY > 0) {
            mineFragment.scheduleScrollPositionRestore(savedMineScrollY)
        }

        val detachTx = fm.beginTransaction().setReorderingAllowed(true)
        val attachedTabs = mutableListOf<Pair<MainTab, Fragment>>()
        MainTab.entries.forEach { tab ->
            val fragment = fm.findFragmentByTag(tab.route)
            if (fragment != null && !fragment.isDetached) {
                attachedTabs += tab to fragment
                detachTx.detach(fragment)
            }
        }
        if (attachedTabs.isEmpty()) return
        detachTx.commitNowAllowingStateLoss()

        val attachTx = fm.beginTransaction().setReorderingAllowed(true)
        attachedTabs.forEach { (tab, fragment) ->
            attachTx.attach(fragment)
            if (tab != currentTab) {
                attachTx.hide(fragment)
            } else {
                attachTx.show(fragment)
            }
        }
        attachTx.commitNowAllowingStateLoss()
    }

    private fun captureLiveBitmap(): Bitmap? {
        if (!::binding.isInitialized) return null
        val root = binding.layoutAppRoot
        val w = root.width
        val h = root.height
        if (w <= 0 || h <= 0) return null
        return runCatching {
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            root.draw(canvas)
            bitmap
        }.getOrNull()
    }

    private fun mountInPlaceCrossfadeOverlay(bitmap: Bitmap): ImageView {
        val overlay = ImageView(this).apply {
            setImageBitmap(bitmap)
            scaleType = ImageView.ScaleType.FIT_XY
            isClickable = false
            isFocusable = false
            importantForAccessibility = ImageView.IMPORTANT_FOR_ACCESSIBILITY_NO
            elevation = dp(32).toFloat()
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        binding.layoutAppRoot.addView(overlay)
        return overlay
    }

    private fun captureRootSnapshotForCrossfade() {
        val bitmap = captureLiveBitmap() ?: return
        pendingTransitionSnapshot?.recycle()
        pendingTransitionSnapshot = bitmap
        pendingTransitionAtMs = SystemClock.uptimeMillis()
    }

    private fun attachPendingTransitionCrossfadeIfAny() {
        val snapshot = pendingTransitionSnapshot ?: return
        pendingTransitionSnapshot = null
        val ageMs = SystemClock.uptimeMillis() - pendingTransitionAtMs
        if (snapshot.isRecycled || ageMs > MAX_SNAPSHOT_AGE_MS) {
            if (!snapshot.isRecycled) snapshot.recycle()
            return
        }

        val overlay = mountInPlaceCrossfadeOverlay(snapshot)
        binding.layoutAppRoot.doOnPreDraw {
            overlay.animate()
                .alpha(0f)
                .setDuration(CROSSFADE_DURATION_MS)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction {
                    binding.layoutAppRoot.removeView(overlay)
                    if (!snapshot.isRecycled) {
                        snapshot.recycle()
                    }
                }
                .start()
        }
    }

    private fun setupWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.layoutAppRoot) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.layoutMainColumn.updatePadding(top = bars.top)
            binding.bottomNavMain?.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = bars.bottom + dp(12)
            }
            binding.navRailMain?.updatePadding(top = bars.top, bottom = bars.bottom)
            insets
        }
    }

    private fun setupNavigationControls() {
        binding.layoutAppRoot.bindTabBar(binding.bottomNavMain)
        binding.bottomNavMain?.setOnTabSelectedListener { tab ->
            switchTab(tab, animateNav = true)
        }
        binding.navRailMain?.setOnItemSelectedListener { item ->
            val target = when (item.itemId) {
                R.id.nav_home -> MainTab.HOME
                R.id.nav_project -> MainTab.PROJECT
                R.id.nav_official -> MainTab.OFFICIAL
                R.id.nav_system -> MainTab.SYSTEM
                R.id.nav_mine -> MainTab.MINE
                else -> MainTab.HOME
            }
            switchTab(target, animateNav = true)
            true
        }
    }

    /**
     * Preserves scroll position and ViewModel state across all 5 root tabs via `show`/`hide`
     * transactions (lazy-creating each Fragment on first visit).
     */
    private fun switchTab(tab: MainTab, animateNav: Boolean) {
        currentTab = tab
        binding.tvMainHeaderTitle.setText(tabTitleRes(tab))
        binding.bottomNavMain?.setCollapsed(false, animate = animateNav)
        binding.bottomNavMain?.selectTab(tab, animate = animateNav, dispatch = false)
        binding.navRailMain?.menu?.findItem(tabMenuId(tab))?.isChecked = true

        val fm = supportFragmentManager
        val tx = fm.beginTransaction().setReorderingAllowed(true)

        MainTab.entries.forEach { candidate ->
            val existing = fm.findFragmentByTag(candidate.route)
            if (candidate != tab && existing != null && !existing.isHidden) {
                tx.hide(existing)
            }
        }

        val targetTag = tab.route
        val target = fm.findFragmentByTag(targetTag)
        if (target == null) {
            tx.add(R.id.containerMainFragments, createTabFragment(tab), targetTag)
        } else {
            tx.show(target)
        }
        tx.commitNowAllowingStateLoss()
    }

    private fun createTabFragment(tab: MainTab): Fragment = when (tab) {
        MainTab.HOME -> HomeFragment()
        MainTab.PROJECT -> ProjectFragment()
        MainTab.OFFICIAL -> OfficialFragment()
        MainTab.SYSTEM -> SystemFragment()
        MainTab.MINE -> MineFragment()
    }

    private fun tabTitleRes(tab: MainTab): Int = when (tab) {
        MainTab.HOME -> DesignR.string.tab_home
        MainTab.PROJECT -> DesignR.string.tab_project
        MainTab.OFFICIAL -> DesignR.string.tab_official
        MainTab.SYSTEM -> DesignR.string.tab_system
        MainTab.MINE -> DesignR.string.tab_mine
    }

    private fun tabMenuId(tab: MainTab): Int = when (tab) {
        MainTab.HOME -> R.id.nav_home
        MainTab.PROJECT -> R.id.nav_project
        MainTab.OFFICIAL -> R.id.nav_official
        MainTab.SYSTEM -> R.id.nav_system
        MainTab.MINE -> R.id.nav_mine
    }

    // PlayHmNavigator implementation
    override fun openArticleDetail(url: String, title: String) {
        startActivity(WebDetailActivity.createIntent(this, url, title))
    }

    override fun openTreeDetail(chapterId: Long, chapterName: String) {
        startActivity(TreeDetailActivity.createIntent(this, chapterId, chapterName))
    }

    override fun openLogin() {
        startActivity(AuthActivity.createIntent(this, register = false))
    }

    override fun openRegister() {
        startActivity(AuthActivity.createIntent(this, register = true))
    }

    override fun openLabIndex() {
        startActivity(LabActivity.createIntent(this))
    }

    companion object {
        private const val KEY_SELECTED_TAB = "key_selected_tab"
        private const val IN_PLACE_LANGUAGE_FADE_MS = 180L
        private const val CROSSFADE_DURATION_MS = 220L
        private const val MAX_SNAPSHOT_AGE_MS = 2_500L

        @Volatile
        private var pendingTransitionSnapshot: Bitmap? = null

        @Volatile
        private var pendingTransitionAtMs: Long = 0L
    }
}
