package com.playhm.android.feature.home

import com.playhm.android.core.common.error.WanError
import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.domain.usecase.RecordArticleVisitUseCase
import com.playhm.android.core.testing.FakeAuthRepository
import com.playhm.android.core.testing.FakeHistoryRepository
import com.playhm.android.core.testing.FakeHomeRepository
import com.playhm.android.core.testing.FakeMineRepository
import com.playhm.android.core.testing.MainDispatcherRule
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class HomeViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `initial load fetches page 0 and loadMore merges page 1 with deduplication`() = runTest {
        val homeRepo = FakeHomeRepository()
        val mineRepo = FakeMineRepository()
        val authRepo = FakeAuthRepository()
        val historyRepo = FakeHistoryRepository()

        val vm = HomeViewModel(
            homeRepository = homeRepo,
            mineRepository = mineRepo,
            authRepository = authRepo,
            recordArticleVisitUseCase = RecordArticleVisitUseCase(historyRepo),
        )

        val state0 = vm.uiState.value
        assertFalse(state0.isInitialLoading)
        assertEquals(1, state0.banners.size)
        assertEquals(1, state0.articles.size)
        assertTrue(state0.hasMore)

        vm.loadMore()
        val state1 = vm.uiState.value
        assertEquals(2, state1.articles.size)
        assertFalse(state1.hasMore)
    }

    @Test
    fun `toggleCollect updates article collect flag or emits RequireLogin on -1001`() = runTest {
        val homeRepo = FakeHomeRepository()
        val mineRepo = FakeMineRepository()
        val authRepo = FakeAuthRepository()
        val vm = HomeViewModel(
            homeRepository = homeRepo,
            mineRepository = mineRepo,
            authRepository = authRepo,
            recordArticleVisitUseCase = RecordArticleVisitUseCase(FakeHistoryRepository()),
        )

        val firstArticle = vm.uiState.value.articles.first()
        assertFalse(firstArticle.collect)

        vm.toggleCollect(firstArticle)
        assertTrue(vm.uiState.value.articles.first().collect)

        // Simulate -1001 session expiry on uncollect
        mineRepo.uncollectFeedResult = AppResult.Error(WanError.business(-1001, "请先登录"))
        vm.toggleCollect(vm.uiState.value.articles.first())
        val event = vm.events.first()
        assertEquals(HomeUiEvent.RequireLogin, event)
    }
}
