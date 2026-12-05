package com.playhm.android.feature.system

import androidx.lifecycle.SavedStateHandle
import com.playhm.android.core.domain.usecase.RecordArticleVisitUseCase
import com.playhm.android.core.testing.FakeHistoryRepository
import com.playhm.android.core.testing.FakeSystemRepository
import com.playhm.android.core.testing.MainDispatcherRule
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class TreeDetailViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `TreeDetailViewModel caches articles per section cid across sub-tab switches`() = runTest {
        val systemRepo = FakeSystemRepository()
        val savedState = SavedStateHandle(
            mapOf(
                TreeDetailActivity.EXTRA_CID to 150L,
                TreeDetailActivity.EXTRA_NAME to "开发环境",
            ),
        )
        val vm = TreeDetailViewModel(
            savedStateHandle = savedState,
            systemRepository = systemRepo,
            recordArticleVisitUseCase = RecordArticleVisitUseCase(FakeHistoryRepository()),
        )

        // Initial load fetches section 60L once
        assertEquals(60L, vm.uiState.value.selectedCid)
        assertEquals(1, systemRepo.fetchCalls)
        assertEquals("Sec-60-0", vm.uiState.value.articles.first().title)

        // Switch to section 169L -> fetches once (total = 2)
        vm.selectSection(169L)
        assertEquals(169L, vm.uiState.value.selectedCid)
        assertEquals(2, systemRepo.fetchCalls)
        assertEquals("Sec-169-0", vm.uiState.value.articles.first().title)

        // Switch back to section 60L -> served from in-memory per-cid cache (total remains 2!)
        vm.selectSection(60L)
        assertEquals(60L, vm.uiState.value.selectedCid)
        assertEquals(2, systemRepo.fetchCalls)
        assertEquals("Sec-60-0", vm.uiState.value.articles.first().title)
    }
}
