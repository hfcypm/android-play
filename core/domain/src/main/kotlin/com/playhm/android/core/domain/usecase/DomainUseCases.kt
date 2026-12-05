package com.playhm.android.core.domain.usecase

import com.playhm.android.core.common.error.WanError
import com.playhm.android.core.common.error.WanErrorKind
import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.common.url.UrlPolicy
import com.playhm.android.core.domain.repository.AuthRepository
import com.playhm.android.core.domain.repository.HistoryRepository
import com.playhm.android.core.domain.repository.MineRepository
import com.playhm.android.core.model.User
import javax.inject.Inject

/**
 * Domain UseCases encapsulating strict validation & business invariants
 * (1:1 parity with `login-form.tsx`, `register-form.tsx`, `content-tabs.tsx`, `history.ts`).
 */

sealed interface CredentialValidationError {
    data object UsernameTooShort : CredentialValidationError
    data object PasswordTooShort : CredentialValidationError
    data object PasswordMismatch : CredentialValidationError
}

class LoginUseCase @Inject constructor(
    private val authRepository: AuthRepository,
) {
    fun validate(username: String, password: String): CredentialValidationError? {
        if (username.trim().length < MIN_USERNAME_LEN) return CredentialValidationError.UsernameTooShort
        if (password.length < MIN_PASSWORD_LEN) return CredentialValidationError.PasswordTooShort
        return null
    }

    suspend operator fun invoke(username: String, password: String): AppResult<User> {
        val trimmed = username.trim()
        validate(trimmed, password)?.let { err ->
            return AppResult.Error(WanError(WanErrorKind.CLIENT, -1, err.toString()))
        }
        return authRepository.login(trimmed, password)
    }

    companion object {
        const val MIN_USERNAME_LEN = 3
        const val MIN_PASSWORD_LEN = 6
    }
}

class RegisterUseCase @Inject constructor(
    private val authRepository: AuthRepository,
) {
    fun validate(
        username: String,
        password: String,
        repassword: String,
    ): CredentialValidationError? {
        if (username.trim().length < LoginUseCase.MIN_USERNAME_LEN) {
            return CredentialValidationError.UsernameTooShort
        }
        if (password.length < LoginUseCase.MIN_PASSWORD_LEN) {
            return CredentialValidationError.PasswordTooShort
        }
        if (password != repassword) {
            return CredentialValidationError.PasswordMismatch
        }
        return null
    }

    suspend operator fun invoke(
        username: String,
        password: String,
        repassword: String,
    ): AppResult<User> {
        val trimmed = username.trim()
        validate(trimmed, password, repassword)?.let { err ->
            return AppResult.Error(WanError(WanErrorKind.CLIENT, -1, err.toString()))
        }
        return authRepository.register(trimmed, password, repassword)
    }
}

sealed interface ShareValidationResult {
    data class Valid(val title: String, val normalizedLink: String) : ShareValidationResult
    data class Invalid(
        val titleMissing: Boolean,
        val linkInvalid: Boolean,
    ) : ShareValidationResult
}

class AddShareUseCase @Inject constructor(
    private val mineRepository: MineRepository,
) {
    fun validate(rawTitle: String, rawLink: String): ShareValidationResult {
        val trimmedTitle = rawTitle.trim()
        val normalizedLink = UrlPolicy.normalizeHttpLink(rawLink)
        val titleMissing = trimmedTitle.isEmpty()
        val linkInvalid = normalizedLink == null
        return if (!titleMissing && normalizedLink != null) {
            ShareValidationResult.Valid(title = trimmedTitle, normalizedLink = normalizedLink)
        } else {
            ShareValidationResult.Invalid(titleMissing = titleMissing, linkInvalid = linkInvalid)
        }
    }

    suspend operator fun invoke(rawTitle: String, rawLink: String): AppResult<Unit> {
        val checked = validate(rawTitle, rawLink)
        if (checked !is ShareValidationResult.Valid) {
            return AppResult.Error(WanError(WanErrorKind.CLIENT, -1, "Invalid share input"))
        }
        return mineRepository.addShare(title = checked.title, link = checked.normalizedLink)
    }
}

class RecordArticleVisitUseCase @Inject constructor(
    private val historyRepository: HistoryRepository,
) {
    suspend operator fun invoke(link: String, title: String) {
        historyRepository.recordVisit(link = link, title = title)
    }
}
