package com.playhm.android.smoke

import com.playhm.android.core.data.di.DataModule
import com.playhm.android.core.domain.repository.AuthRepository
import com.playhm.android.core.domain.repository.AuthSessionState
import com.playhm.android.core.domain.repository.HistoryRepository
import com.playhm.android.core.domain.repository.HomeRepository
import com.playhm.android.core.domain.repository.MarketRepository
import com.playhm.android.core.domain.repository.MineRepository
import com.playhm.android.core.domain.repository.NetTestRepository
import com.playhm.android.core.domain.repository.OfficialRepository
import com.playhm.android.core.domain.repository.ProjectRepository
import com.playhm.android.core.domain.repository.SettingsRepository
import com.playhm.android.core.domain.repository.StockFlashRepository
import com.playhm.android.core.domain.repository.StockMarketRepository
import com.playhm.android.core.domain.repository.SystemRepository
import com.playhm.android.core.model.User
import com.playhm.android.core.reader.ArticleReaderExtractor
import com.playhm.android.core.reader.ReaderExtractResult
import com.playhm.android.core.reader.ReaderModule
import com.playhm.android.core.reader.ReaderNode
import com.playhm.android.core.reader.ReaderSanitizer
import com.playhm.android.core.testing.FakeAuthRepository
import com.playhm.android.core.testing.FakeHistoryRepository
import com.playhm.android.core.testing.FakeHomeRepository
import com.playhm.android.core.testing.FakeMarketRepository
import com.playhm.android.core.testing.FakeMineRepository
import com.playhm.android.core.testing.FakeNetTestRepository
import com.playhm.android.core.testing.FakeOfficialRepository
import com.playhm.android.core.testing.FakeProjectRepository
import com.playhm.android.core.testing.FakeSettingsRepository
import com.playhm.android.core.testing.FakeStockFlashRepository
import com.playhm.android.core.testing.FakeStockMarketRepository
import com.playhm.android.core.testing.FakeSystemRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.components.SingletonComponent
import dagger.hilt.testing.TestInstallIn
import javax.inject.Singleton

/**
 * Replaces real network/database repository bindings with deterministic in-memory fakes
 * during Hilt + Robolectric UI smoke tests so full-app Activity/Fragment journeys run
 * hermetically and deterministically in CI without external network access.
 */
@Module
@TestInstallIn(
    components = [SingletonComponent::class],
    replaces = [DataModule::class, ReaderModule::class],
)
object SmokeTestDataModule {

    @Provides
    @Singleton
    fun provideHomeRepository(): HomeRepository = FakeHomeRepository()

    @Provides
    @Singleton
    fun provideProjectRepository(): ProjectRepository = FakeProjectRepository()

    @Provides
    @Singleton
    fun provideOfficialRepository(): OfficialRepository = FakeOfficialRepository()

    @Provides
    @Singleton
    fun provideSystemRepository(): SystemRepository = FakeSystemRepository()

    @Provides
    @Singleton
    fun provideAuthRepository(): AuthRepository = FakeAuthRepository(
        initialState = AuthSessionState.Authenticated(
            User(
                id = 88L,
                username = "smoke_user",
                nickname = "PlayHM Smoke",
                email = "",
                icon = "",
                coinCount = 520,
                level = 5,
                rank = 18,
            ),
        ),
    )

    @Provides
    @Singleton
    fun provideMineRepository(): MineRepository = FakeMineRepository()

    @Provides
    @Singleton
    fun provideHistoryRepository(): HistoryRepository = FakeHistoryRepository()

    @Provides
    @Singleton
    fun provideSettingsRepository(): SettingsRepository = FakeSettingsRepository()

    @Provides
    @Singleton
    fun provideNetTestRepository(): NetTestRepository = FakeNetTestRepository()

    @Provides
    @Singleton
    fun provideStockFlashRepository(): StockFlashRepository = FakeStockFlashRepository()

    @Provides
    @Singleton
    fun provideStockMarketRepository(): StockMarketRepository = FakeStockMarketRepository()

    @Provides
    @Singleton
    fun provideMarketRepository(): MarketRepository = FakeMarketRepository()

    @Provides
    @Singleton
    fun provideArticleReaderExtractor(): ArticleReaderExtractor =
        object : ArticleReaderExtractor {
            override suspend fun extractArticle(
                url: String,
                forceRefresh: Boolean,
            ): ReaderExtractResult = ReaderExtractResult.Success(
                listOf(
                    ReaderNode(
                        tag = "h2",
                        children = listOf(ReaderNode(tag = ReaderSanitizer.TEXT_TAG, text = "Smoke Extracted Heading")),
                    ),
                    ReaderNode(
                        tag = "p",
                        children = listOf(
                            ReaderNode(
                                tag = ReaderSanitizer.TEXT_TAG,
                                text = "This article body was rendered by the sanitized AST ReaderView during smoke testing.",
                            ),
                        ),
                    ),
                ),
            )
        }
}
