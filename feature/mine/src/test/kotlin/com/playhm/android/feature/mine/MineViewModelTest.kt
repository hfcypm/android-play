package com.playhm.android.feature.mine

import com.playhm.android.core.common.error.WanError
import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.domain.repository.AuthSessionState
import com.playhm.android.core.domain.usecase.AddShareUseCase
import com.playhm.android.core.domain.usecase.RecordArticleVisitUseCase
import com.playhm.android.core.model.PageData
import com.playhm.android.core.model.User
import com.playhm.android.core.testing.FakeAuthRepository
import com.playhm.android.core.testing.FakeHistoryRepository
import com.playhm.android.core.testing.FakeMineRepository
import com.playhm.android.core.testing.FakeSettingsRepository
import com.playhm.android.core.testing.MainDispatcherRule
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MineViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val sampleUser = User(
        id = 7L,
        username = "playhm",
        nickname = "PlayHM",
        email = "",
        icon = "",
        coinCount = 360,
        level = 4,
        rank = 12,
    )

    @Test
    fun `coin panels are mutually exclusive and -1001 hides coin section cleanly`() = runTest {
        val authRepo = FakeAuthRepository(AuthSessionState.Authenticated(sampleUser))
        val mineRepo = FakeMineRepository()
        val historyRepo = FakeHistoryRepository()
        val settingsRepo = FakeSettingsRepository()

        val vm = MineViewModel(
            authRepository = authRepo,
            mineRepository = mineRepo,
            historyRepository = historyRepo,
            settingsRepository = settingsRepo,
            addShareUseCase = AddShareUseCase(mineRepo),
            recordArticleVisitUseCase = RecordArticleVisitUseCase(historyRepo),
        )

        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.uiState.collect {}
        }

        // Toggle RECORDS -> RANK -> RANK(close)
        assertEquals(CoinPanelMode.NONE, vm.uiState.value.internal.coinPanelMode)
        vm.toggleCoinPanel(CoinPanelMode.RECORDS)
        assertEquals(CoinPanelMode.RECORDS, vm.uiState.value.internal.coinPanelMode)
        vm.toggleCoinPanel(CoinPanelMode.RANK)
        assertEquals(CoinPanelMode.RANK, vm.uiState.value.internal.coinPanelMode)
        vm.toggleCoinPanel(CoinPanelMode.RANK)
        assertEquals(CoinPanelMode.NONE, vm.uiState.value.internal.coinPanelMode)

        // -1001 on coin records marks coinHiddenBy401 = true
        mineRepo.coinRecordsResult = AppResult.Error(WanError.business(-1001, "未登录"))
        vm.refreshProfileAndAuthedData()
        assertTrue(vm.uiState.value.internal.coinHiddenBy401)

        // Transient profile error preserves cached user in AuthSessionState.Error
        authRepo.emitSession(AuthSessionState.Error(WanError.timeout("timeout"), cachedUser = sampleUser))
        assertEquals(
            sampleUser,
            (vm.uiState.value.session as AuthSessionState.Error).cachedUser,
        )

        // Logout resets session to Unauthenticated
        vm.logout()
        assertFalse(vm.uiState.value.session is AuthSessionState.Authenticated)

        collector.cancel()
    }
}
