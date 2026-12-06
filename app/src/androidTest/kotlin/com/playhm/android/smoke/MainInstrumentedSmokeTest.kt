package com.playhm.android.smoke

import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.playhm.android.MainActivity
import com.playhm.android.R
import com.playhm.android.core.data.di.DataModule
import com.playhm.android.core.designsystem.view.SpringBottomNavBar
import com.playhm.android.core.domain.repository.AuthRepository
import com.playhm.android.core.domain.repository.HistoryRepository
import com.playhm.android.core.domain.repository.HomeRepository
import com.playhm.android.core.domain.repository.MineRepository
import com.playhm.android.core.domain.repository.MarketRepository
import com.playhm.android.core.domain.repository.NetTestRepository
import com.playhm.android.core.domain.repository.OfficialRepository
import com.playhm.android.core.domain.repository.ProjectRepository
import com.playhm.android.core.domain.repository.SettingsRepository
import com.playhm.android.core.domain.repository.StockFlashRepository
import com.playhm.android.core.domain.repository.StockMarketRepository
import com.playhm.android.core.domain.repository.SystemRepository
import com.playhm.android.core.model.MainTab
import com.playhm.android.core.reader.ArticleReaderExtractor
import com.playhm.android.core.reader.ReaderExtractResult
import com.playhm.android.core.reader.ReaderModule
import com.playhm.android.core.testing.FakeAuthRepository
import com.playhm.android.core.testing.FakeHistoryRepository
import com.playhm.android.core.testing.FakeHomeRepository
import com.playhm.android.core.testing.FakeMineRepository
import com.playhm.android.core.testing.FakeMarketRepository
import com.playhm.android.core.testing.FakeNetTestRepository
import com.playhm.android.core.testing.FakeOfficialRepository
import com.playhm.android.core.testing.FakeProjectRepository
import com.playhm.android.core.testing.FakeSettingsRepository
import com.playhm.android.core.testing.FakeStockFlashRepository
import com.playhm.android.core.testing.FakeStockMarketRepository
import com.playhm.android.core.testing.FakeSystemRepository
import com.playhm.android.feature.lab.LabActivity
import dagger.Module
import dagger.Provides
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.components.SingletonComponent
import dagger.hilt.testing.TestInstallIn
import javax.inject.Singleton
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@Module
@TestInstallIn(
    components = [SingletonComponent::class],
    replaces = [DataModule::class, ReaderModule::class],
)
object InstrumentedSmokeTestModule {
    @Provides @Singleton fun provideHomeRepository(): HomeRepository = FakeHomeRepository()
    @Provides @Singleton fun provideProjectRepository(): ProjectRepository = FakeProjectRepository()
    @Provides @Singleton fun provideOfficialRepository(): OfficialRepository = FakeOfficialRepository()
    @Provides @Singleton fun provideSystemRepository(): SystemRepository = FakeSystemRepository()
    @Provides @Singleton fun provideAuthRepository(): AuthRepository = FakeAuthRepository()
    @Provides @Singleton fun provideMineRepository(): MineRepository = FakeMineRepository()
    @Provides @Singleton fun provideHistoryRepository(): HistoryRepository = FakeHistoryRepository()
    @Provides @Singleton fun provideSettingsRepository(): SettingsRepository = FakeSettingsRepository()
    @Provides @Singleton fun provideNetTestRepository(): NetTestRepository = FakeNetTestRepository()
    @Provides @Singleton fun provideStockFlashRepository(): StockFlashRepository = FakeStockFlashRepository()
    @Provides @Singleton fun provideStockMarketRepository(): StockMarketRepository = FakeStockMarketRepository()
    @Provides @Singleton fun provideMarketRepository(): MarketRepository = FakeMarketRepository()
    @Provides @Singleton fun provideReaderExtractor(): ArticleReaderExtractor =
        object : ArticleReaderExtractor {
            override suspend fun extractArticle(
                url: String,
                forceRefresh: Boolean,
            ): ReaderExtractResult = ReaderExtractResult.Fallback("instrumented-smoke")
        }
}

/**
 * On-device / emulator Espresso Instrumentation Smoke Test (`./gradlew :app:connectedDebugAndroidTest`).
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class MainInstrumentedSmokeTest {

    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    @Test
    fun appLaunchesAndNavigatesAcrossAllTabsAndLab() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            onView(withId(R.id.layoutAppRoot)).check(matches(isDisplayed()))
            onView(withId(R.id.tvMainHeaderTitle)).check(matches(isDisplayed()))

            scenario.onActivity { activity ->
                val bottomNav = activity.findViewById<SpringBottomNavBar>(R.id.bottomNavMain)
                if (bottomNav != null && bottomNav.visibility == View.VISIBLE) {
                    MainTab.entries.forEach { tab ->
                        bottomNav.selectTab(tab, animate = false, dispatch = true)
                    }
                }
            }
        }

        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        ActivityScenario.launch<LabActivity>(LabActivity.createIntent(ctx)).use {
            onView(withId(com.playhm.android.feature.lab.R.id.layoutLabRoot))
                .check(matches(isDisplayed()))
        }
    }
}
