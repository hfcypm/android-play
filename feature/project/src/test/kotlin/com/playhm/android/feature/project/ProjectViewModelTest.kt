package com.playhm.android.feature.project

import com.playhm.android.core.common.error.WanError
import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.domain.usecase.RecordArticleVisitUseCase
import com.playhm.android.core.testing.FakeHistoryRepository
import com.playhm.android.core.testing.FakeProjectRepository
import com.playhm.android.core.testing.MainDispatcherRule
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class ProjectViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `auto-selects first project tab and two-level retry distinguishes empty tabs vs list failure`() = runTest {
        val projectRepo = FakeProjectRepository().apply {
            tabsResult = AppResult.Error(WanError.network("tabs failed"))
        }
        val vm = ProjectViewModel(
            projectRepository = projectRepo,
            recordArticleVisitUseCase = RecordArticleVisitUseCase(FakeHistoryRepository()),
        )

        // Level 1 failure: tabs empty -> error shown
        assertEquals(-1L, vm.uiState.value.selectedCid)
        assertNotNull(vm.uiState.value.error)

        // Fix tabs, break first list fetch
        projectRepo.tabsResult = AppResult.Success(
            listOf(
                com.playhm.android.core.model.ProjectTab(294L, "完整项目"),
                com.playhm.android.core.model.ProjectTab(402L, "跨平台应用"),
            ),
        )
        projectRepo.pagesByCid[294L to 1] = AppResult.Error(WanError.timeout("list timeout"))
        vm.retry()

        // Tabs loaded (selectedCid = 294), list failed -> Level 2 retry reloads list only
        assertEquals(294L, vm.uiState.value.selectedCid)
        assertNotNull(vm.uiState.value.error)

        projectRepo.pagesByCid.remove(294L to 1)
        vm.retry()

        assertNull(vm.uiState.value.error)
        assertEquals(1, vm.uiState.value.projects.size)

        // Switching tab clears and loads new cid
        vm.selectTab(402L)
        assertEquals(402L, vm.uiState.value.selectedCid)
        assertEquals("Project-402-1", vm.uiState.value.projects.first().title)
    }
}
