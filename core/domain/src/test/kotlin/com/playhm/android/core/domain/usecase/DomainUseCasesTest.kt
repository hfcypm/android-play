package com.playhm.android.core.domain.usecase

import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.testing.FakeAuthRepository
import com.playhm.android.core.testing.FakeHistoryRepository
import com.playhm.android.core.testing.FakeMineRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainUseCasesTest {

    @Test
    fun `LoginUseCase validates username and password lengths`() = runTest {
        val authRepo = FakeAuthRepository()
        val loginUseCase = LoginUseCase(authRepo)

        assertEquals(CredentialValidationError.UsernameTooShort, loginUseCase.validate("ab", "123456"))
        assertEquals(CredentialValidationError.PasswordTooShort, loginUseCase.validate("alice", "12345"))
        assertNull(loginUseCase.validate("alice", "123456"))

        val shortUser = loginUseCase("ab", "123456")
        assertTrue(shortUser is AppResult.Error)

        val ok = loginUseCase("alice", "123456")
        assertTrue(ok is AppResult.Success)
    }

    @Test
    fun `RegisterUseCase rejects mismatched confirmation password`() = runTest {
        val registerUseCase = RegisterUseCase(FakeAuthRepository())
        assertEquals(
            CredentialValidationError.PasswordMismatch,
            registerUseCase.validate("alice", "123456", "654321"),
        )
        val mismatch = registerUseCase("alice", "123456", "654321")
        assertTrue(mismatch is AppResult.Error)
    }

    @Test
    fun `AddShareUseCase validates title and http link`() = runTest {
        val mineRepo = FakeMineRepository()
        val addShare = AddShareUseCase(mineRepo)

        val bad = addShare.validate("", "ftp://example.com")
        assertTrue(bad is ShareValidationResult.Invalid)

        val ok = addShare("Kotlin Flow Guide", "https://www.wanandroid.com/blog/show/2")
        assertTrue(ok is AppResult.Success)
        assertEquals(1, mineRepo.addedShares.size)
    }

    @Test
    fun `RecordArticleVisitUseCase deduplicates by link and moves revisited item to top`() = runTest {
        val historyRepo = FakeHistoryRepository()
        val record = RecordArticleVisitUseCase(historyRepo)

        record("https://wanandroid.com/1", "First")
        record("https://wanandroid.com/2", "Second")
        record("https://wanandroid.com/1", "First Updated")

        val list = historyRepo.historyEntries.first()
        assertEquals(2, list.size)
        assertEquals("https://wanandroid.com/1", list.first().link)
        assertEquals("First Updated", list.first().title)
    }
}
