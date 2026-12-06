package com.playhm.android.core.domain.usecase

import com.playhm.android.core.common.error.WanError
import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.common.url.UrlPolicy
import com.playhm.android.core.domain.repository.AuthRepository
import com.playhm.android.core.domain.repository.AuthSessionState
import com.playhm.android.core.domain.repository.HistoryRepository
import com.playhm.android.core.domain.repository.MineRepository
import com.playhm.android.core.model.Article
import com.playhm.android.core.model.CoinRankEntry
import com.playhm.android.core.model.CoinRecord
import com.playhm.android.core.model.CollectArticle
import com.playhm.android.core.model.HistoryEntry
import com.playhm.android.core.model.PageData
import com.playhm.android.core.model.User
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class LocalAuthRepository : AuthRepository {
    private val _session = MutableStateFlow<AuthSessionState>(AuthSessionState.Unauthenticated)
    override val sessionState: StateFlow<AuthSessionState> = _session.asStateFlow()
    override val hasSessionCookie: Flow<Boolean> = _session.map { it is AuthSessionState.Authenticated }

    private val demoUser = User(1L, "alice", "Alice", "", "", 100, 1, 1)

    override suspend fun refreshUserInfo(): AppResult<User?> = AppResult.Success(null)
    override suspend fun login(username: String, password: String): AppResult<User> =
        AppResult.Success(demoUser)
    override suspend fun register(username: String, password: String, repassword: String): AppResult<User> =
        AppResult.Success(demoUser)
    override suspend fun logout(): AppResult<Unit> = AppResult.Success(Unit)
}

private class LocalHistoryRepository : HistoryRepository {
    private val state = MutableStateFlow<List<HistoryEntry>>(emptyList())
    override val historyEntries: Flow<List<HistoryEntry>> = state.asStateFlow()

    override suspend fun recordVisit(link: String, title: String) {
        val clean = UrlPolicy.normalizeHttpLink(link) ?: return
        state.value = listOf(HistoryEntry(clean, title, 1L)) + state.value.filterNot { it.link == clean }
    }

    override suspend fun removeVisit(link: String) {
        state.value = state.value.filterNot { it.link == link }
    }

    override suspend fun clearAllVisits() {
        state.value = emptyList()
    }
}

private class LocalMineRepository : MineRepository {
    val addedShares = mutableListOf<Pair<String, String>>()
    override suspend fun getCoinRecords(page: Int) = AppResult.Success(PageData<CoinRecord>(emptyList(), true))
    override suspend fun getCoinRank(page: Int, forceRefresh: Boolean) = AppResult.Success(PageData<CoinRankEntry>(emptyList(), true))
    override suspend fun getCollectedArticles(page: Int) = AppResult.Success(PageData<CollectArticle>(emptyList(), true))
    override suspend fun collectArticle(articleId: Long) = AppResult.Success(Unit)
    override suspend fun uncollectFromFeed(articleId: Long) = AppResult.Success(Unit)
    override suspend fun uncollect(id: Long, originId: Long) = AppResult.Success(Unit)
    override suspend fun getMyShares(page: Int) = AppResult.Success(PageData<Article>(emptyList(), true))
    override suspend fun addShare(title: String, link: String): AppResult<Unit> {
        addedShares += title to link
        return AppResult.Success(Unit)
    }
    override suspend fun deleteShare(id: Long) = AppResult.Success(Unit)
}

class DomainUseCasesTest {

    @Test
    fun `LoginUseCase validates username and password lengths`() = runTest {
        val authRepo = LocalAuthRepository()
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
        val registerUseCase = RegisterUseCase(LocalAuthRepository())
        assertEquals(
            CredentialValidationError.PasswordMismatch,
            registerUseCase.validate("alice", "123456", "654321"),
        )
        val mismatch = registerUseCase("alice", "123456", "654321")
        assertTrue(mismatch is AppResult.Error)
    }

    @Test
    fun `AddShareUseCase validates title and http link`() = runTest {
        val mineRepo = LocalMineRepository()
        val addShare = AddShareUseCase(mineRepo)

        val bad = addShare.validate("", "ftp://example.com")
        assertTrue(bad is ShareValidationResult.Invalid)

        val ok = addShare("Kotlin Flow Guide", "https://www.wanandroid.com/blog/show/2")
        assertTrue(ok is AppResult.Success)
        assertEquals(1, mineRepo.addedShares.size)
    }

    @Test
    fun `RecordArticleVisitUseCase deduplicates by link and moves revisited item to top`() = runTest {
        val historyRepo = LocalHistoryRepository()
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
