package com.playhm.android.feature.auth

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.designsystem.R as DesignR
import com.playhm.android.core.designsystem.theme.PlayHmThemeManager
import com.playhm.android.core.domain.repository.AuthRepository
import com.playhm.android.core.domain.repository.AuthSessionState
import com.playhm.android.core.domain.repository.SettingsRepository
import com.playhm.android.core.domain.usecase.CredentialValidationError
import com.playhm.android.core.domain.usecase.LoginUseCase
import com.playhm.android.core.domain.usecase.RegisterUseCase
import com.playhm.android.core.ui.ext.launchOnStarted
import com.playhm.android.core.ui.ext.openExternalBrowser
import com.playhm.android.core.ui.ext.toFriendlyMessage
import com.playhm.android.feature.auth.databinding.ActivityAuthBinding
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import javax.inject.Inject

enum class AuthMode {
    LOGIN,
    REGISTER,
}

data class AuthUiState(
    val mode: AuthMode = AuthMode.LOGIN,
    val isSubmitting: Boolean = false,
    val validationError: CredentialValidationError? = null,
    val networkError: Throwable? = null,
)

sealed interface AuthUiEvent {
    data class Authenticated(val mode: AuthMode) : AuthUiEvent
    data object AlreadyLoggedIn : AuthUiEvent
}

@HiltViewModel
class AuthViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val authRepository: AuthRepository,
    private val loginUseCase: LoginUseCase,
    private val registerUseCase: RegisterUseCase,
) : ViewModel() {

    private val initialMode = if (
        savedStateHandle.get<Boolean>(AuthActivity.EXTRA_REGISTER) == true
    ) {
        AuthMode.REGISTER
    } else {
        AuthMode.LOGIN
    }

    private val _uiState = MutableStateFlow(AuthUiState(mode = initialMode))
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    private val _events = Channel<AuthUiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    init {
        if (authRepository.sessionState.value is AuthSessionState.Authenticated) {
            viewModelScope.launch {
                _events.send(AuthUiEvent.AlreadyLoggedIn)
            }
        }
    }

    fun toggleMode() {
        _uiState.update {
            it.copy(
                mode = if (it.mode == AuthMode.LOGIN) AuthMode.REGISTER else AuthMode.LOGIN,
                validationError = null,
                networkError = null,
            )
        }
    }

    fun submit(username: String, password: String, confirmPassword: String) {
        if (_uiState.value.isSubmitting) return
        val mode = _uiState.value.mode

        val validation = if (mode == AuthMode.LOGIN) {
            loginUseCase.validate(username, password)
        } else {
            registerUseCase.validate(username, password, confirmPassword)
        }
        if (validation != null) {
            _uiState.update { it.copy(validationError = validation, networkError = null) }
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(isSubmitting = true, validationError = null, networkError = null)
            }
            val result = if (mode == AuthMode.LOGIN) {
                loginUseCase(username, password)
            } else {
                registerUseCase(username, password, confirmPassword)
            }
            when (result) {
                is AppResult.Success -> {
                    _uiState.update { it.copy(isSubmitting = false) }
                    _events.send(AuthUiEvent.Authenticated(mode))
                }
                is AppResult.Error -> {
                    _uiState.update {
                        it.copy(isSubmitting = false, networkError = result.error)
                    }
                }
            }
        }
    }
}

@AndroidEntryPoint
class AuthActivity : AppCompatActivity() {

    @Inject
    lateinit var settingsRepository: SettingsRepository

    private lateinit var binding: ActivityAuthBinding
    private val viewModel: AuthViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val settings = runBlocking { settingsRepository.userSettings.first() }
        theme.applyStyle(PlayHmThemeManager.skinOverlayResId(settings.skin), true)

        binding = ActivityAuthBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.skinDecorAuth.skin = settings.skin

        ViewCompat.setOnApplyWindowInsetsListener(binding.layoutAuthRoot) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.updatePadding(top = bars.top, bottom = bars.bottom)
            insets
        }

        binding.btnAuthBack.setOnClickListener { finish() }
        binding.btnAuthSwitchMode.setOnClickListener { viewModel.toggleMode() }
        binding.btnAuthSubmit.setOnClickListener {
            viewModel.submit(
                username = binding.etUsername.text?.toString().orEmpty(),
                password = binding.etPassword.text?.toString().orEmpty(),
                confirmPassword = binding.etConfirmPassword.text?.toString().orEmpty(),
            )
        }
        binding.footerAuth.tvFooterOfficialLink.setOnClickListener {
            openExternalBrowser("https://www.wanandroid.com")
        }

        launchOnStarted {
            viewModel.uiState.collect { state ->
                val isRegister = state.mode == AuthMode.REGISTER
                val modeTitle = getString(
                    if (isRegister) DesignR.string.auth_register else DesignR.string.auth_login,
                )
                binding.tvAuthHeaderTitle.text = modeTitle
                binding.tvAuthSubtitle.text = modeTitle
                binding.etConfirmPassword.isVisible = isRegister
                binding.btnAuthSubmit.isEnabled = !state.isSubmitting
                binding.btnAuthSubmit.alpha = if (state.isSubmitting) 0.65f else 1f
                binding.btnAuthSubmit.text = if (state.isSubmitting) {
                    getString(
                        if (isRegister) DesignR.string.auth_registering else DesignR.string.auth_signing_in,
                    )
                } else {
                    modeTitle
                }
                binding.btnAuthSwitchMode.text = getString(
                    if (isRegister) DesignR.string.auth_switch_to_login else DesignR.string.auth_switch_to_register,
                )

                val errMsg = when (state.validationError) {
                    CredentialValidationError.UsernameTooShort -> getString(DesignR.string.error_username_short)
                    CredentialValidationError.PasswordTooShort -> getString(DesignR.string.error_password_short)
                    CredentialValidationError.PasswordMismatch -> getString(DesignR.string.error_password_mismatch)
                    null -> state.networkError?.toFriendlyMessage(this@AuthActivity)
                }
                binding.tvAuthError.isVisible = !errMsg.isNullOrBlank()
                binding.tvAuthError.text = errMsg
            }
        }

        launchOnStarted {
            viewModel.events.collect { event ->
                when (event) {
                    is AuthUiEvent.Authenticated -> {
                        val msgRes = if (event.mode == AuthMode.REGISTER) {
                            DesignR.string.register_success
                        } else {
                            DesignR.string.login_success
                        }
                        Toast.makeText(this@AuthActivity, getString(msgRes), Toast.LENGTH_SHORT).show()
                        setResult(RESULT_OK)
                        finish()
                    }
                    AuthUiEvent.AlreadyLoggedIn -> {
                        Toast.makeText(
                            this@AuthActivity,
                            getString(DesignR.string.login_already_logged),
                            Toast.LENGTH_SHORT,
                        ).show()
                        finish()
                    }
                }
            }
        }
    }

    companion object {
        const val EXTRA_REGISTER = "extra_register"

        fun createIntent(context: Context, register: Boolean = false): Intent =
            Intent(context, AuthActivity::class.java).putExtra(EXTRA_REGISTER, register)
    }
}
