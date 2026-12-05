package com.playhm.android.feature.mine

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.playhm.android.core.common.clock.PlayHmTime
import com.playhm.android.core.common.error.isNotLoggedInError
import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.common.url.UrlPolicy
import com.playhm.android.core.designsystem.R as DesignR
import com.playhm.android.core.designsystem.theme.PlayHmThemeManager
import com.playhm.android.core.domain.repository.AuthRepository
import com.playhm.android.core.domain.repository.AuthSessionState
import com.playhm.android.core.domain.repository.HistoryRepository
import com.playhm.android.core.domain.repository.MineRepository
import com.playhm.android.core.domain.repository.SettingsRepository
import com.playhm.android.core.domain.usecase.AddShareUseCase
import com.playhm.android.core.domain.usecase.RecordArticleVisitUseCase
import com.playhm.android.core.domain.usecase.ShareValidationResult
import com.playhm.android.core.model.AppSkin
import com.playhm.android.core.model.Article
import com.playhm.android.core.model.CoinRankEntry
import com.playhm.android.core.model.CoinRecord
import com.playhm.android.core.model.CollectArticle
import com.playhm.android.core.model.HistoryEntry
import com.playhm.android.core.model.LanguageMode
import com.playhm.android.core.model.ThemeMode
import com.playhm.android.core.model.TrendAnalytics
import com.playhm.android.core.model.TrendBarPoint
import com.playhm.android.core.model.UserSettings
import com.playhm.android.core.ui.ext.dp
import com.playhm.android.core.ui.ext.launchOnStarted
import com.playhm.android.core.ui.ext.openExternalBrowser
import com.playhm.android.core.ui.ext.showToast
import com.playhm.android.core.ui.ext.toFriendlyMessage
import com.playhm.android.core.ui.navigation.findNavigator
import com.playhm.android.core.ui.view.ConfirmDialogHelper
import com.playhm.android.core.ui.view.SegmentedTabsView
import com.playhm.android.feature.mine.databinding.FragmentMineBinding
import com.playhm.android.feature.mine.databinding.ItemMineCompactRowBinding
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import javax.inject.Inject

enum class MineContentTab {
    COLLECT,
    SHARE,
    HISTORY,
}

enum class CoinPanelMode {
    NONE,
    RECORDS,
    RANK,
}

data class MineInternalState(
    val activeTab: MineContentTab = MineContentTab.COLLECT,
    val expandedTabs: Set<MineContentTab> = emptySet(),
    val collectItems: List<CollectArticle> = emptyList(),
    val collectHasMore: Boolean = false,
    val collectCurrentPage: Int = 0,
    val collectSearchQuery: String = "",
    val shareItems: List<Article> = emptyList(),
    val shareHasMore: Boolean = false,
    val shareCurrentPage: Int = 1,
    val showShareForm: Boolean = false,
    val coinRecords: List<CoinRecord> = emptyList(),
    val coinRecordsHasMore: Boolean = false,
    val coinRecordsCurrentPage: Int = 1,
    val coinRecordsExpanded: Boolean = false,
    val coinRanks: List<CoinRankEntry> = emptyList(),
    val coinRanksHasMore: Boolean = false,
    val coinRanksCurrentPage: Int = 1,
    val coinRanksExpanded: Boolean = false,
    val coinPanelMode: CoinPanelMode = CoinPanelMode.NONE,
    val coinHiddenBy401: Boolean = false,
)

data class MineUiState(
    val session: AuthSessionState = AuthSessionState.Loading,
    val settings: UserSettings = UserSettings(),
    val history: List<HistoryEntry> = emptyList(),
    val readTrend: List<TrendBarPoint> = emptyList(),
    val readTodayCount: Int = 0,
    val readWeekCount: Int = 0,
    val internal: MineInternalState = MineInternalState(),
)

sealed interface MineUiEvent {
    data class ToastRes(val resId: Int) : MineUiEvent
    data class ToastError(val error: Throwable) : MineUiEvent
    data object RequireLogin : MineUiEvent
}

@HiltViewModel
class MineViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val mineRepository: MineRepository,
    private val historyRepository: HistoryRepository,
    private val settingsRepository: SettingsRepository,
    private val addShareUseCase: AddShareUseCase,
    private val recordArticleVisitUseCase: RecordArticleVisitUseCase,
) : ViewModel() {

    private val internalState = MutableStateFlow(MineInternalState())
    private var lastAutoRefreshMs: Long = 0L

    private val _events = Channel<MineUiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private val currentSettingsSnapshot: UserSettings =
        runCatching { runBlocking { settingsRepository.userSettings.first() } }
            .getOrDefault(UserSettings())

    val uiState: StateFlow<MineUiState> = combine(
        authRepository.sessionState,
        settingsRepository.userSettings,
        historyRepository.historyEntries,
        internalState,
    ) { session, settings, history, internal ->
        val nowMs = System.currentTimeMillis()
        val readTrend = TrendAnalytics.buildReadTrend(history, anchorMs = nowMs, days = 7)
        MineUiState(
            session = session,
            settings = settings,
            history = history,
            readTrend = readTrend,
            readTodayCount = readTrend.lastOrNull()?.value ?: 0,
            readWeekCount = TrendAnalytics.sumTrend(readTrend),
            internal = internal,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MineUiState(
            session = authRepository.sessionState.value,
            settings = currentSettingsSnapshot,
        ),
    )

    init {
        refreshProfileAndAuthedData(force = true)
    }

    fun refreshProfileAndAuthedData(force: Boolean = true) {
        val now = System.currentTimeMillis()
        if (!force && now - lastAutoRefreshMs < AUTO_REFRESH_COOLDOWN_MS) {
            return
        }
        lastAutoRefreshMs = now
        viewModelScope.launch {
            val result = authRepository.refreshUserInfo()
            if (result is AppResult.Success && result.data != null) {
                internalState.update { it.copy(coinHiddenBy401 = false) }
                loadCollectFirstPage()
                loadShareFirstPage()
                loadCoinRecordsFirstPage()
            }
        }
    }

    fun selectContentTab(tab: MineContentTab) {
        internalState.update { it.copy(activeTab = tab) }
        val authed = isSessionUserPresent()
        if (tab == MineContentTab.COLLECT && authed && internalState.value.collectItems.isEmpty()) {
            viewModelScope.launch { loadCollectFirstPage() }
        } else if (tab == MineContentTab.SHARE && authed && internalState.value.shareItems.isEmpty()) {
            viewModelScope.launch { loadShareFirstPage() }
        }
    }

    fun setCollectSearchQuery(query: String) {
        internalState.update { it.copy(collectSearchQuery = query) }
    }

    fun toggleShareForm(visible: Boolean) {
        internalState.update { it.copy(showShareForm = visible) }
    }

    fun toggleTabExpandOrLoadMore() {
        val state = internalState.value
        val tab = state.activeTab
        if (tab !in state.expandedTabs) {
            internalState.update { it.copy(expandedTabs = it.expandedTabs + tab) }
            return
        }
        when (tab) {
            MineContentTab.COLLECT -> if (state.collectHasMore) viewModelScope.launch { loadMoreCollect() }
            MineContentTab.SHARE -> if (state.shareHasMore) viewModelScope.launch { loadMoreShares() }
            MineContentTab.HISTORY -> {
                internalState.update { it.copy(expandedTabs = it.expandedTabs - tab) }
            }
        }
    }

    fun toggleCoinPanel(target: CoinPanelMode) {
        val next = if (internalState.value.coinPanelMode == target) CoinPanelMode.NONE else target
        internalState.update { it.copy(coinPanelMode = next) }
        if (next == CoinPanelMode.RECORDS && internalState.value.coinRecords.isEmpty()) {
            viewModelScope.launch { loadCoinRecordsFirstPage() }
        } else if (next == CoinPanelMode.RANK && internalState.value.coinRanks.isEmpty()) {
            viewModelScope.launch { loadCoinRankFirstPage() }
        }
    }

    fun expandOrLoadMoreCoinPanel() {
        val state = internalState.value
        when (state.coinPanelMode) {
            CoinPanelMode.RECORDS -> {
                if (!state.coinRecordsExpanded) {
                    internalState.update { it.copy(coinRecordsExpanded = true) }
                } else if (state.coinRecordsHasMore) {
                    viewModelScope.launch { loadMoreCoinRecords() }
                }
            }
            CoinPanelMode.RANK -> {
                if (!state.coinRanksExpanded) {
                    internalState.update { it.copy(coinRanksExpanded = true) }
                } else if (state.coinRanksHasMore) {
                    viewModelScope.launch { loadMoreCoinRanks() }
                }
            }
            CoinPanelMode.NONE -> Unit
        }
    }

    private suspend fun loadCollectFirstPage() {
        when (val res = mineRepository.getCollectedArticles(page = 0)) {
            is AppResult.Success -> {
                val p = res.data
                internalState.update {
                    it.copy(
                        collectItems = p.items,
                        collectHasMore = p.hasNextPage,
                        collectCurrentPage = 0,
                    )
                }
            }
            is AppResult.Error -> handlePossible401(res.error)
        }
    }

    private suspend fun loadMoreCollect() {
        val nextPage = internalState.value.collectCurrentPage + 1
        when (val res = mineRepository.getCollectedArticles(page = nextPage)) {
            is AppResult.Success -> {
                val p = res.data
                internalState.update {
                    it.copy(
                        collectItems = (it.collectItems + p.items).distinctBy { item -> item.id },
                        collectHasMore = p.hasNextPage,
                        collectCurrentPage = nextPage,
                    )
                }
            }
            is AppResult.Error -> _events.send(MineUiEvent.ToastError(res.error))
        }
    }

    private suspend fun loadShareFirstPage() {
        when (val res = mineRepository.getMyShares(page = 1)) {
            is AppResult.Success -> {
                val p = res.data
                internalState.update {
                    it.copy(
                        shareItems = p.items,
                        shareHasMore = p.hasNextPage,
                        shareCurrentPage = 1,
                    )
                }
            }
            is AppResult.Error -> handlePossible401(res.error)
        }
    }

    private suspend fun loadMoreShares() {
        val nextPage = internalState.value.shareCurrentPage + 1
        when (val res = mineRepository.getMyShares(page = nextPage)) {
            is AppResult.Success -> {
                val p = res.data
                internalState.update {
                    it.copy(
                        shareItems = (it.shareItems + p.items).distinctBy { item -> item.id },
                        shareHasMore = p.hasNextPage,
                        shareCurrentPage = nextPage,
                    )
                }
            }
            is AppResult.Error -> _events.send(MineUiEvent.ToastError(res.error))
        }
    }

    private suspend fun loadCoinRecordsFirstPage() {
        when (val res = mineRepository.getCoinRecords(page = 1)) {
            is AppResult.Success -> {
                val p = res.data
                internalState.update {
                    it.copy(
                        coinRecords = p.items,
                        coinRecordsHasMore = p.hasNextPage,
                        coinRecordsCurrentPage = 1,
                    )
                }
            }
            is AppResult.Error -> {
                if (res.error.isNotLoggedInError()) {
                    internalState.update { it.copy(coinHiddenBy401 = true) }
                }
            }
        }
    }

    private suspend fun loadMoreCoinRecords() {
        val nextPage = internalState.value.coinRecordsCurrentPage + 1
        when (val res = mineRepository.getCoinRecords(page = nextPage)) {
            is AppResult.Success -> {
                val p = res.data
                internalState.update {
                    it.copy(
                        coinRecords = (it.coinRecords + p.items).distinctBy { r -> r.id },
                        coinRecordsHasMore = p.hasNextPage,
                        coinRecordsCurrentPage = nextPage,
                    )
                }
            }
            is AppResult.Error -> _events.send(MineUiEvent.ToastError(res.error))
        }
    }

    private suspend fun loadCoinRankFirstPage() {
        when (val res = mineRepository.getCoinRank(page = 1, forceRefresh = false)) {
            is AppResult.Success -> {
                val p = res.data
                internalState.update {
                    it.copy(
                        coinRanks = p.items,
                        coinRanksHasMore = p.hasNextPage,
                        coinRanksCurrentPage = 1,
                    )
                }
            }
            is AppResult.Error -> _events.send(MineUiEvent.ToastError(res.error))
        }
    }

    private suspend fun loadMoreCoinRanks() {
        val nextPage = internalState.value.coinRanksCurrentPage + 1
        when (val res = mineRepository.getCoinRank(page = nextPage, forceRefresh = false)) {
            is AppResult.Success -> {
                val p = res.data
                internalState.update {
                    it.copy(
                        coinRanks = (it.coinRanks + p.items).distinctBy { r -> r.userId },
                        coinRanksHasMore = p.hasNextPage,
                        coinRanksCurrentPage = nextPage,
                    )
                }
            }
            is AppResult.Error -> _events.send(MineUiEvent.ToastError(res.error))
        }
    }

    fun uncollectFromFavorites(item: CollectArticle) {
        viewModelScope.launch {
            when (val res = mineRepository.uncollect(item.id, item.originId)) {
                is AppResult.Success -> {
                    internalState.update {
                        it.copy(collectItems = it.collectItems.filterNot { c -> c.id == item.id })
                    }
                    _events.send(MineUiEvent.ToastRes(DesignR.string.mine_uncollected))
                }
                is AppResult.Error -> _events.send(MineUiEvent.ToastError(res.error))
            }
        }
    }

    fun submitNewShare(title: String, link: String): Boolean {
        val validation = addShareUseCase.validate(title, link)
        if (validation is ShareValidationResult.Invalid) {
            viewModelScope.launch {
                val msgRes = if (validation.titleMissing) {
                    DesignR.string.mine_share_title_required
                } else {
                    DesignR.string.mine_share_invalid_link
                }
                _events.send(MineUiEvent.ToastRes(msgRes))
            }
            return false
        }
        viewModelScope.launch {
            when (val res = addShareUseCase(title, link)) {
                is AppResult.Success -> {
                    internalState.update { it.copy(showShareForm = false) }
                    _events.send(MineUiEvent.ToastRes(DesignR.string.mine_share_added))
                    loadShareFirstPage()
                }
                is AppResult.Error -> {
                    _events.send(MineUiEvent.ToastError(res.error))
                }
            }
        }
        return true
    }

    fun deleteShare(articleId: Long) {
        viewModelScope.launch {
            when (val res = mineRepository.deleteShare(articleId)) {
                is AppResult.Success -> {
                    internalState.update {
                        it.copy(shareItems = it.shareItems.filterNot { s -> s.id == articleId })
                    }
                    _events.send(MineUiEvent.ToastRes(DesignR.string.mine_share_deleted))
                }
                is AppResult.Error -> _events.send(MineUiEvent.ToastError(res.error))
            }
        }
    }

    fun removeHistoryItem(link: String) {
        viewModelScope.launch {
            historyRepository.removeVisit(link)
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            historyRepository.clearAllVisits()
        }
    }

    fun recordClick(link: String, title: String) {
        viewModelScope.launch {
            recordArticleVisitUseCase(link, title)
        }
    }

    fun setThemeMode(mode: ThemeMode, onPersisted: (() -> Unit)? = null) {
        viewModelScope.launch {
            settingsRepository.setThemeMode(mode)
            onPersisted?.invoke()
        }
    }

    fun setLanguageMode(mode: LanguageMode, onPersisted: (() -> Unit)? = null) {
        viewModelScope.launch {
            settingsRepository.setLanguageMode(mode)
            onPersisted?.invoke()
        }
    }

    fun setSkin(skin: AppSkin) {
        if (skin == uiState.value.settings.skin) return
        viewModelScope.launch {
            settingsRepository.setSkin(skin)
        }
    }

    fun logout() {
        viewModelScope.launch {
            when (val res = authRepository.logout()) {
                is AppResult.Success -> {
                    internalState.update {
                        MineInternalState(activeTab = it.activeTab)
                    }
                    _events.send(MineUiEvent.ToastRes(DesignR.string.mine_logout_success))
                }
                is AppResult.Error -> _events.send(MineUiEvent.ToastError(res.error))
            }
        }
    }

    private suspend fun handlePossible401(error: Throwable) {
        if (error.isNotLoggedInError()) {
            authRepository.refreshUserInfo()
        }
    }

    private fun isSessionUserPresent(): Boolean = when (val s = authRepository.sessionState.value) {
        is AuthSessionState.Authenticated -> true
        is AuthSessionState.Error -> s.cachedUser != null
        else -> false
    }

    companion object {
        const val PREVIEW_COUNT = 5
        private const val AUTO_REFRESH_COOLDOWN_MS = 10_000L
    }
}

@AndroidEntryPoint
class MineFragment : Fragment() {

    private var _binding: FragmentMineBinding? = null
    private val binding get() = _binding!!

    private val viewModel: MineViewModel by viewModels()
    private var renderedSkinKey: String? = null

    private var pendingScrollYRestore: Int? = null

    fun snapshotScrollPosition(): Int? = _binding?.scrollMineRoot?.scrollY

    fun scheduleScrollPositionRestore(scrollY: Int) {
        pendingScrollYRestore = scrollY
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentMineBinding.inflate(inflater, container, false)
        renderedSkinKey = null
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setupStaticControls()

        val restoreY = pendingScrollYRestore
        if (restoreY != null && restoreY > 0) {
            pendingScrollYRestore = null
            binding.scrollMineRoot.doOnLayout {
                binding.scrollMineRoot.scrollTo(0, restoreY)
            }
        }

        viewLifecycleOwner.launchOnStarted {
            viewModel.uiState.collect { state ->
                renderUserCard(state.session)
                renderCoinCard(state)
                renderReadingStats(state)
                renderContentCard(state)
                binding.segmentedLanguage.selectKey(state.settings.languageMode, animate = false)
                binding.segmentedTheme.selectKey(state.settings.themeMode, animate = false)
                binding.segmentedMineContent.selectKey(state.internal.activeTab, animate = false)
                val nextSkinKey =
                    "${state.settings.skin.name}_${resources.configuration.uiMode}_${resources.configuration.screenWidthDp}"
                if (renderedSkinKey != nextSkinKey) {
                    renderedSkinKey = nextSkinKey
                    renderSkinSwatches(state.settings.skin)
                }
            }
        }

        viewLifecycleOwner.launchOnStarted {
            viewModel.events.collect { event ->
                when (event) {
                    is MineUiEvent.ToastRes -> showToast(getString(event.resId))
                    is MineUiEvent.ToastError -> showToast(event.error.toFriendlyMessage(requireContext()))
                    MineUiEvent.RequireLogin -> requireContext().findNavigator()?.openLogin()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshProfileAndAuthedData(force = false)
    }

    private fun setupStaticControls() {
        binding.btnGuestSignIn.setOnClickListener {
            requireContext().findNavigator()?.openLogin()
        }
        binding.btnUserRefresh.setOnClickListener { viewModel.refreshProfileAndAuthedData() }
        binding.btnUserAlertRetry.setOnClickListener { viewModel.refreshProfileAndAuthedData() }
        binding.btnUserErrorRetry.setOnClickListener { viewModel.refreshProfileAndAuthedData() }

        binding.btnToggleCoinRecords.setOnClickListener {
            viewModel.toggleCoinPanel(CoinPanelMode.RECORDS)
        }
        binding.btnToggleCoinRank.setOnClickListener {
            viewModel.toggleCoinPanel(CoinPanelMode.RANK)
        }
        binding.btnCoinPanelAction.setOnClickListener {
            viewModel.expandOrLoadMoreCoinPanel()
        }

        binding.segmentedMineContent.setSegments(
            segments = listOf(
                SegmentedTabsView.Segment(MineContentTab.COLLECT, getString(DesignR.string.mine_tab_collect)),
                SegmentedTabsView.Segment(MineContentTab.SHARE, getString(DesignR.string.mine_tab_share)),
                SegmentedTabsView.Segment(MineContentTab.HISTORY, getString(DesignR.string.mine_tab_history)),
            ),
            selectedKey = viewModel.uiState.value.internal.activeTab,
            onSelected = { viewModel.selectContentTab(it) },
        )

        binding.etCollectSearch.addTextChangedListener(
            object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    viewModel.setCollectSearchQuery(s?.toString().orEmpty())
                }
            },
        )

        binding.btnAddShare.setOnClickListener {
            viewModel.toggleShareForm(!viewModel.uiState.value.internal.showShareForm)
        }
        binding.btnShareCancel.setOnClickListener { viewModel.toggleShareForm(false) }
        binding.btnShareSubmit.setOnClickListener {
            val accepted = viewModel.submitNewShare(
                title = binding.etShareTitle.text?.toString().orEmpty(),
                link = binding.etShareLink.text?.toString().orEmpty(),
            )
            if (accepted) {
                binding.etShareTitle.text?.clear()
                binding.etShareLink.text?.clear()
            }
        }

        binding.btnClearHistory.setOnClickListener {
            ConfirmDialogHelper.show(
                context = requireContext(),
                title = getString(DesignR.string.mine_clear_history_title),
                message = getString(DesignR.string.mine_clear_history_message),
                onConfirm = { viewModel.clearHistory() },
            )
        }

        binding.btnMineContentExpandOrMore.setOnClickListener {
            viewModel.toggleTabExpandOrLoadMore()
        }

        val currentSettings = viewModel.uiState.value.settings
        binding.segmentedLanguage.setSegments(
            segments = listOf(
                SegmentedTabsView.Segment(LanguageMode.SYSTEM, getString(DesignR.string.settings_lang_system)),
                SegmentedTabsView.Segment(LanguageMode.ZH, getString(DesignR.string.settings_lang_zh)),
                SegmentedTabsView.Segment(LanguageMode.EN, getString(DesignR.string.settings_lang_en)),
            ),
            selectedKey = currentSettings.languageMode,
            onSelected = { mode ->
                if (mode == viewModel.uiState.value.settings.languageMode) return@setSegments
                viewModel.setLanguageMode(mode) {
                    val hostNav = context?.findNavigator()
                    if (hostNav != null) {
                        hostNav.applyLanguageInPlace(mode)
                    } else {
                        PlayHmThemeManager.applyLanguageMode(mode)
                    }
                }
            },
        )

        binding.segmentedTheme.setSegments(
            segments = listOf(
                SegmentedTabsView.Segment(ThemeMode.SYSTEM, getString(DesignR.string.settings_theme_system)),
                SegmentedTabsView.Segment(ThemeMode.LIGHT, getString(DesignR.string.settings_theme_light)),
                SegmentedTabsView.Segment(ThemeMode.DARK, getString(DesignR.string.settings_theme_dark)),
            ),
            selectedKey = currentSettings.themeMode,
            onSelected = { mode ->
                if (mode == viewModel.uiState.value.settings.themeMode) return@setSegments
                viewModel.setThemeMode(mode) {
                    val hostNav = context?.findNavigator()
                    if (hostNav != null) {
                        hostNav.performSmoothAppearanceChange {
                            PlayHmThemeManager.applyThemeMode(mode)
                        }
                    } else {
                        PlayHmThemeManager.applyThemeMode(mode)
                    }
                }
            },
        )

        binding.btnOpenLab.setOnClickListener {
            requireContext().findNavigator()?.openLabIndex()
        }

        binding.btnLogout.setOnClickListener {
            ConfirmDialogHelper.show(
                context = requireContext(),
                title = getString(DesignR.string.mine_logout_confirm_title),
                message = getString(DesignR.string.mine_logout_confirm_message),
                onConfirm = { viewModel.logout() },
            )
        }

        binding.footerMine.tvFooterOfficialLink.setOnClickListener {
            requireContext().openExternalBrowser("https://www.wanandroid.com")
        }
    }

    private fun renderUserCard(session: AuthSessionState) {
        binding.groupUserLoading.isVisible = session is AuthSessionState.Loading
        binding.groupUserGuest.isVisible = session is AuthSessionState.Unauthenticated

        val user = when (session) {
            is AuthSessionState.Authenticated -> session.user
            is AuthSessionState.Error -> session.cachedUser
            else -> null
        }

        binding.groupUserAuthed.isVisible = user != null
        binding.groupUserError.isVisible = session is AuthSessionState.Error && user == null
        binding.btnLogout.isVisible = user != null

        if (user != null) {
            val name = user.displayName
            binding.tvUsername.text = name
            binding.tvUserAvatarInitial.text = name.firstOrNull()?.uppercaseChar()?.toString() ?: "U"
            binding.tvUserIdSub.text = user.username
            binding.tvStatCoins.text = user.coinCount.toString()
            binding.tvStatLevel.text = "Lv.${user.level}"
            binding.tvStatRank.text = if (user.rank > 0) "#${user.rank}" else "-"

            val refreshError = (session as? AuthSessionState.Error)?.error
            binding.layoutUserRefreshAlert.isVisible = refreshError != null
            if (refreshError != null) {
                binding.tvUserRefreshAlert.text = refreshError.toFriendlyMessage(requireContext())
            }
        } else if (session is AuthSessionState.Error) {
            binding.tvUserErrorMsg.text = session.error.toFriendlyMessage(requireContext())
        }
    }

    private fun renderCoinCard(state: MineUiState) {
        val user = (state.session as? AuthSessionState.Authenticated)?.user
            ?: (state.session as? AuthSessionState.Error)?.cachedUser
        val visible = user != null && !state.internal.coinHiddenBy401
        binding.cardCoinSection.isVisible = visible
        if (!visible || user == null) return

        val coinTrend = TrendAnalytics.buildCoinTrend(
            records = state.internal.coinRecords,
            anchorMs = System.currentTimeMillis(),
            days = 7,
        )
        val delta7d = TrendAnalytics.sumTrend(coinTrend)
        binding.tvCoin7dDelta.text = TrendAnalytics.signedCoin(delta7d)
        binding.trendBarsCoin.setData(coinTrend)

        val panel = state.internal.coinPanelMode
        styleTogglePill(binding.btnToggleCoinRecords, panel == CoinPanelMode.RECORDS)
        styleTogglePill(binding.btnToggleCoinRank, panel == CoinPanelMode.RANK)

        binding.layoutCoinPanelBody.isVisible = panel != CoinPanelMode.NONE
        binding.containerCoinRows.removeAllViews()
        if (panel == CoinPanelMode.NONE) return

        val ctx = requireContext()
        if (panel == CoinPanelMode.RECORDS) {
            binding.tvCoinMyRankPinned.isVisible = false
            val all = state.internal.coinRecords
            val slice = if (state.internal.coinRecordsExpanded) {
                all
            } else {
                all.take(MineViewModel.PREVIEW_COUNT)
            }
            if (slice.isEmpty()) {
                addInfoRow(getString(DesignR.string.mine_no_coin_records))
            } else {
                slice.forEach { rec ->
                    val sign = TrendAnalytics.signedCoin(rec.coinCount)
                    val reason = rec.reason.ifBlank { getString(DesignR.string.mine_coin_unknown_reason) }
                    val timeLabel = if (rec.date > 0L) PlayHmTime.formatMonthDayTime(rec.date) else ""
                    addCoinRow(
                        title = "$reason ($sign)",
                        subtitle = listOf(timeLabel, rec.desc).filter { it.isNotBlank() }.joinToString(" · "),
                        highlight = false,
                    )
                }
            }
            val needExpand = !state.internal.coinRecordsExpanded && all.size > MineViewModel.PREVIEW_COUNT
            binding.btnCoinPanelAction.isVisible =
                needExpand || (state.internal.coinRecordsExpanded && state.internal.coinRecordsHasMore)
            binding.btnCoinPanelAction.text = if (needExpand) {
                getString(DesignR.string.mine_view_all_count, all.size)
            } else {
                getString(DesignR.string.mine_load_more)
            }
        } else if (panel == CoinPanelMode.RANK) {
            binding.tvCoinMyRankPinned.isVisible = user.rank > 0
            if (user.rank > 0) {
                binding.tvCoinMyRankPinned.text =
                    "${getString(DesignR.string.mine_coin_rank_mine, user.rank)} · ${user.coinCount} ${getString(DesignR.string.mine_coins)}"
            }

            val all = state.internal.coinRanks
            val slice = if (state.internal.coinRanksExpanded) {
                all
            } else {
                all.take(MineViewModel.PREVIEW_COUNT)
            }
            slice.forEach { entry ->
                val badge = when (entry.rank) {
                    1 -> "🥇 #1"
                    2 -> "🥈 #2"
                    3 -> "🥉 #3"
                    else -> "#${entry.rank}"
                }
                val meSuffix = if (entry.userId == user.id) " (${getString(DesignR.string.mine_coin_rank_me)})" else ""
                addCoinRow(
                    title = "$badge  ${entry.displayName}$meSuffix",
                    subtitle = "Lv.${entry.level} · ${entry.coinCount} ${ctx.getString(DesignR.string.mine_coins)}",
                    highlight = entry.rank <= 3 || entry.userId == user.id,
                )
            }
            val needExpand = !state.internal.coinRanksExpanded && all.size > MineViewModel.PREVIEW_COUNT
            binding.btnCoinPanelAction.isVisible =
                needExpand || (state.internal.coinRanksExpanded && state.internal.coinRanksHasMore)
            binding.btnCoinPanelAction.text = if (needExpand) {
                getString(DesignR.string.mine_view_all_count, all.size)
            } else {
                getString(DesignR.string.mine_load_more)
            }
        }
    }

    private fun styleTogglePill(tv: TextView, active: Boolean) {
        val ctx = requireContext()
        tv.setBackgroundResource(
            if (active) DesignR.drawable.bg_pill_selected else DesignR.drawable.bg_pill_unselected,
        )
        tv.setTextColor(
            PlayHmThemeManager.resolveAttrColor(
                ctx,
                if (active) DesignR.attr.palAccent else DesignR.attr.palTextSecondary,
            ),
        )
        tv.paint.isFakeBoldText = active
    }

    private fun addInfoRow(message: String) {
        val tv = TextView(requireContext()).apply {
            text = message
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(12))
            setTextColor(PlayHmThemeManager.resolveAttrColor(requireContext(), DesignR.attr.palTextTertiary))
            textSize = 12f
        }
        binding.containerCoinRows.addView(tv)
    }

    private fun addCoinRow(title: String, subtitle: String, highlight: Boolean) {
        val ctx = requireContext()
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        row.addView(
            TextView(ctx).apply {
                text = title
                textSize = 13f
                paint.isFakeBoldText = highlight
                setTextColor(
                    PlayHmThemeManager.resolveAttrColor(
                        ctx,
                        if (highlight) DesignR.attr.palAccent else DesignR.attr.palTextPrimary,
                    ),
                )
            },
        )
        if (subtitle.isNotBlank()) {
            row.addView(
                TextView(ctx).apply {
                    text = subtitle
                    textSize = 11f
                    setTextColor(PlayHmThemeManager.resolveAttrColor(ctx, DesignR.attr.palTextTertiary))
                },
            )
        }
        binding.containerCoinRows.addView(row)
    }

    private fun renderReadingStats(state: MineUiState) {
        binding.tvReadStatsSummary.text =
            "${getString(DesignR.string.mine_read_today, state.readTodayCount)} · ${getString(DesignR.string.mine_read_week, state.readWeekCount)}"
        binding.trendBarsReading.setData(state.readTrend)
    }

    private fun renderContentCard(state: MineUiState) {
        val authed = state.session is AuthSessionState.Authenticated ||
            (state.session as? AuthSessionState.Error)?.cachedUser != null
        val tab = state.internal.activeTab
        val expanded = tab in state.internal.expandedTabs

        binding.etCollectSearch.isVisible = tab == MineContentTab.COLLECT && authed
        binding.btnAddShare.isVisible = tab == MineContentTab.SHARE && authed
        binding.btnClearHistory.isVisible = tab == MineContentTab.HISTORY && state.history.isNotEmpty()
        binding.spacerTabToolbar.isVisible = (tab == MineContentTab.SHARE && authed) ||
            (tab == MineContentTab.HISTORY && state.history.isNotEmpty())
        binding.layoutShareForm.isVisible = tab == MineContentTab.SHARE && authed && state.internal.showShareForm

        binding.containerMineContentRows.removeAllViews()

        when (tab) {
            MineContentTab.COLLECT -> {
                if (!authed) {
                    showContentEmpty(getString(DesignR.string.mine_sign_in_for_collect))
                    binding.btnMineContentExpandOrMore.isVisible = false
                    return
                }
                val q = state.internal.collectSearchQuery.trim().lowercase()
                val filtered = if (q.isEmpty()) {
                    state.internal.collectItems
                } else {
                    state.internal.collectItems.filter {
                        it.title.lowercase().contains(q) ||
                            it.author.lowercase().contains(q) ||
                            it.chapter.lowercase().contains(q)
                    }
                }
                if (filtered.isEmpty()) {
                    showContentEmpty(
                        getString(
                            if (q.isNotEmpty()) DesignR.string.mine_no_search_results else DesignR.string.mine_no_collects,
                        ),
                    )
                    binding.btnMineContentExpandOrMore.isVisible = false
                    return
                }
                binding.tvMineContentEmpty.isVisible = false
                val visibleItems = if (expanded || q.isNotEmpty()) {
                    filtered
                } else {
                    filtered.take(MineViewModel.PREVIEW_COUNT)
                }
                visibleItems.forEach { item ->
                    addCompactArticleRow(
                        title = item.title,
                        subtitle = listOf(item.author, item.chapter, item.time)
                            .filter { it.isNotBlank() }
                            .joinToString(" · "),
                        actionIconRes = DesignR.drawable.ic_heart_off,
                        onRowClick = {
                            viewModel.recordClick(item.link, item.title)
                            requireContext().findNavigator()?.openArticleDetail(item.link, item.title)
                        },
                        onActionClick = {
                            ConfirmDialogHelper.show(
                                context = requireContext(),
                                title = getString(DesignR.string.mine_uncollect_title),
                                message = getString(DesignR.string.mine_uncollect_message),
                                onConfirm = { viewModel.uncollectFromFavorites(item) },
                            )
                        },
                    )
                }
                updateExpandButton(
                    expanded = expanded,
                    totalLoaded = filtered.size,
                    hasMoreRemote = state.internal.collectHasMore && q.isEmpty(),
                )
            }

            MineContentTab.SHARE -> {
                if (!authed) {
                    showContentEmpty(getString(DesignR.string.mine_sign_in_for_share))
                    binding.btnMineContentExpandOrMore.isVisible = false
                    return
                }
                val items = state.internal.shareItems
                if (items.isEmpty()) {
                    showContentEmpty(getString(DesignR.string.mine_no_shares))
                    binding.btnMineContentExpandOrMore.isVisible = false
                    return
                }
                binding.tvMineContentEmpty.isVisible = false
                val slice = if (expanded) items else items.take(MineViewModel.PREVIEW_COUNT)
                slice.forEach { article ->
                    addCompactArticleRow(
                        title = article.title,
                        subtitle = listOf(article.author, article.chapter, article.time)
                            .filter { it.isNotBlank() }
                            .joinToString(" · "),
                        actionIconRes = DesignR.drawable.ic_delete,
                        onRowClick = {
                            viewModel.recordClick(article.link, article.title)
                            requireContext().findNavigator()?.openArticleDetail(article.link, article.title)
                        },
                        onActionClick = {
                            ConfirmDialogHelper.show(
                                context = requireContext(),
                                title = getString(DesignR.string.mine_share_delete_title),
                                message = getString(DesignR.string.mine_share_delete_message),
                                onConfirm = { viewModel.deleteShare(article.id) },
                            )
                        },
                    )
                }
                updateExpandButton(
                    expanded = expanded,
                    totalLoaded = items.size,
                    hasMoreRemote = state.internal.shareHasMore,
                )
            }

            MineContentTab.HISTORY -> {
                val items = state.history
                if (items.isEmpty()) {
                    showContentEmpty(getString(DesignR.string.mine_no_history))
                    binding.btnMineContentExpandOrMore.isVisible = false
                    return
                }
                binding.tvMineContentEmpty.isVisible = false
                val slice = if (expanded) items else items.take(MineViewModel.PREVIEW_COUNT)
                slice.forEach { entry ->
                    val host = UrlPolicy.linkHostname(entry.link)
                    val timeStr = if (entry.visitedAt > 0L) PlayHmTime.formatMonthDayTime(entry.visitedAt) else ""
                    addCompactArticleRow(
                        title = entry.title.ifBlank { entry.link },
                        subtitle = listOf(host, timeStr)
                            .filter { it.isNotBlank() }
                            .joinToString(" · "),
                        actionIconRes = DesignR.drawable.ic_close,
                        onRowClick = {
                            viewModel.recordClick(entry.link, entry.title)
                            requireContext().findNavigator()?.openArticleDetail(entry.link, entry.title)
                        },
                        onActionClick = {
                            viewModel.removeHistoryItem(entry.link)
                        },
                    )
                }
                val canToggle = items.size > MineViewModel.PREVIEW_COUNT
                binding.btnMineContentExpandOrMore.isVisible = canToggle
                if (canToggle) {
                    binding.btnMineContentExpandOrMore.text = if (expanded) {
                        getString(DesignR.string.mine_collapse)
                    } else {
                        getString(DesignR.string.mine_view_all_count, items.size)
                    }
                }
            }
        }
    }

    private fun showContentEmpty(msg: String) {
        binding.tvMineContentEmpty.isVisible = true
        binding.tvMineContentEmpty.text = msg
    }

    private fun updateExpandButton(expanded: Boolean, totalLoaded: Int, hasMoreRemote: Boolean) {
        if (!expanded && totalLoaded > MineViewModel.PREVIEW_COUNT) {
            binding.btnMineContentExpandOrMore.isVisible = true
            binding.btnMineContentExpandOrMore.text = getString(DesignR.string.mine_view_all_count, totalLoaded)
        } else if (expanded && hasMoreRemote) {
            binding.btnMineContentExpandOrMore.isVisible = true
            binding.btnMineContentExpandOrMore.text = getString(DesignR.string.mine_load_more)
        } else {
            binding.btnMineContentExpandOrMore.isVisible = false
        }
    }

    private fun addCompactArticleRow(
        title: String,
        subtitle: String,
        actionIconRes: Int,
        onRowClick: () -> Unit,
        onActionClick: () -> Unit,
    ) {
        val rowBinding = ItemMineCompactRowBinding.inflate(
            layoutInflater,
            binding.containerMineContentRows,
            false,
        )
        rowBinding.tvRowTitle.text = title
        rowBinding.tvRowSubtitle.text = subtitle
        rowBinding.tvRowSubtitle.isVisible = subtitle.isNotBlank()
        rowBinding.btnRowAction.setImageResource(actionIconRes)
        rowBinding.rowCompactRoot.setOnClickListener { onRowClick() }
        rowBinding.btnRowAction.setOnClickListener { onActionClick() }
        binding.containerMineContentRows.addView(rowBinding.root)
    }

    /**
     * 1:1 `SkinPicker` (`next-play-hm/src/components/skin/skin-picker.tsx`):
     * Responsive 2/3/4-column grid showing all 7 skins at a glance, each with a miniature UI
     * preview swatch (title bars, glass card, accent dot, and Canvas holiday `SkinGlyph` ornament),
     * active accent border + checkmark + subtitle.
     */
    private fun renderSkinSwatches(selectedSkin: AppSkin) {
        val ctx = requireContext()
        binding.containerSkinSwatches.removeAllViews()

        val skinItems = listOf(
            Triple(AppSkin.NONE, DesignR.string.skin_none_name, DesignR.string.skin_none_desc),
            Triple(AppSkin.SPRING_FESTIVAL, DesignR.string.skin_spring_name, DesignR.string.skin_spring_desc),
            Triple(AppSkin.CHRISTMAS, DesignR.string.skin_christmas_name, DesignR.string.skin_christmas_desc),
            Triple(AppSkin.HALLOWEEN, DesignR.string.skin_halloween_name, DesignR.string.skin_halloween_desc),
            Triple(AppSkin.MID_AUTUMN, DesignR.string.skin_mid_autumn_name, DesignR.string.skin_mid_autumn_desc),
            Triple(AppSkin.QIXI, DesignR.string.skin_qixi_name, DesignR.string.skin_qixi_desc),
            Triple(AppSkin.DUANWU, DesignR.string.skin_duanwu_name, DesignR.string.skin_duanwu_desc),
        )

        val widthDp = resources.configuration.screenWidthDp
        val columns = when {
            widthDp >= 840 -> 4
            widthDp >= 600 -> 3
            else -> 2
        }

        val currentCardBorder = PlayHmThemeManager.resolveAttrColor(ctx, DesignR.attr.palCardBorder)
        val currentAccent = PlayHmThemeManager.resolveAttrColor(ctx, DesignR.attr.palAccent)
        val currentPrimary = PlayHmThemeManager.resolveAttrColor(ctx, DesignR.attr.palTextPrimary)
        val currentSecondary = PlayHmThemeManager.resolveAttrColor(ctx, DesignR.attr.palTextSecondary)
        val currentTertiary = PlayHmThemeManager.resolveAttrColor(ctx, DesignR.attr.palTextTertiary)

        skinItems.chunked(columns).forEachIndexed { rowIdx, rowChunk ->
            val rowLayout = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (rowIdx > 0) topMargin = dp(10)
                }
            }

            for (colIdx in 0 until columns) {
                if (colIdx >= rowChunk.size) {
                    rowLayout.addView(
                        View(ctx).apply {
                            layoutParams = LinearLayout.LayoutParams(0, 0, 1f).apply {
                                if (colIdx > 0) marginStart = dp(10)
                            }
                        },
                    )
                    continue
                }

                val (skin, nameRes, descRes) = rowChunk[colIdx]
                val palette = PlayHmThemeManager.previewPalette(ctx, skin)
                val activeSkin = skin == selectedSkin

                val card = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    val pad = dp(6)
                    setPadding(pad, pad, pad, pad)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (colIdx > 0) marginStart = dp(10)
                    }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(16).toFloat()
                        setColor(PlayHmThemeManager.resolveAttrColor(ctx, DesignR.attr.palCard))
                        setStroke(
                            if (activeSkin) dp(2) else dp(1),
                            if (activeSkin) currentAccent else currentCardBorder,
                        )
                    }
                    isClickable = true
                    isFocusable = true
                    this.isSelected = activeSkin
                    setOnClickListener { viewModel.setSkin(skin) }
                }

                val swatchView = SkinMiniSwatchView(ctx, skin, palette).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        dp(78),
                    )
                }
                card.addView(swatchView)

                val titleRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(4), dp(6), dp(4), 0)
                }
                titleRow.addView(
                    TextView(ctx).apply {
                        text = getString(nameRes)
                        textSize = 13f
                        maxLines = 1
                        paint.isFakeBoldText = activeSkin
                        setTextColor(if (activeSkin) currentPrimary else currentSecondary)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    },
                )
                if (activeSkin) {
                    titleRow.addView(
                        TextView(ctx).apply {
                            text = "✓"
                            textSize = 12f
                            paint.isFakeBoldText = true
                            setTextColor(currentAccent)
                        },
                    )
                }
                card.addView(titleRow)

                card.addView(
                    TextView(ctx).apply {
                        text = getString(descRes)
                        textSize = 11f
                        maxLines = 1
                        setTextColor(currentTertiary)
                        setPadding(dp(4), dp(1), dp(4), dp(2))
                    },
                )

                rowLayout.addView(card)
            }
            binding.containerSkinSwatches.addView(rowLayout)
        }
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}

/**
 * Miniature UI skeleton + holiday vector ornament preview for each `AppSkin`
 * (`SkinPicker` swatch + `SkinGlyph` in `next-play-hm/src/components/skin/ornaments.tsx`).
 */
private class SkinMiniSwatchView(
    context: Context,
    private val skin: AppSkin,
    private val palette: PlayHmThemeManager.SkinPreviewPalette,
) : View(context) {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val rect = RectF()
    private val path = Path()

    init {
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(palette.bgTop, palette.bgMid, palette.bgBottom),
        ).apply {
            cornerRadius = context.dp(12).toFloat()
        }
        clipToOutline = true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val d = resources.displayMetrics.density

        // Top simulated title skeleton bars
        fillPaint.color = (palette.textPrimary and 0x00FFFFFF) or 0xBF000000.toInt()
        rect.set(10f * d, 10f * d, 64f * d, 16f * d)
        canvas.drawRoundRect(rect, 99f * d, 99f * d, fillPaint)

        fillPaint.color = (palette.textSecondary and 0x00FFFFFF) or 0x8C000000.toInt()
        rect.set(10f * d, 22f * d, 86f * d, 27f * d)
        canvas.drawRoundRect(rect, 99f * d, 99f * d, fillPaint)

        // Bottom simulated glass card
        val cardTop = h - 34f * d
        val cardBottom = h - 8f * d
        rect.set(10f * d, cardTop, w - 10f * d, cardBottom)
        fillPaint.color = palette.card
        canvas.drawRoundRect(rect, 8f * d, 8f * d, fillPaint)
        strokePaint.color = palette.cardBorder
        strokePaint.strokeWidth = 0.75f * d
        canvas.drawRoundRect(rect, 8f * d, 8f * d, strokePaint)

        // Accent dot inside miniature card
        fillPaint.color = palette.accent
        canvas.drawCircle(22f * d, (cardTop + cardBottom) * 0.5f, 6f * d, fillPaint)

        // Right-side holiday SkinGlyph vector ornament
        drawHolidayGlyph(canvas, w - 24f * d, h - 22f * d, d)
    }

    private fun drawHolidayGlyph(canvas: Canvas, cx: Float, cy: Float, d: Float) {
        when (skin) {
            AppSkin.NONE -> {
                // Classic sparkle diamond
                fillPaint.color = (palette.accent and 0x00FFFFFF) or 0x55000000
                path.reset()
                path.moveTo(cx, cy - 9f * d)
                path.lineTo(cx + 3f * d, cy - 3f * d)
                path.lineTo(cx + 9f * d, cy)
                path.lineTo(cx + 3f * d, cy + 3f * d)
                path.lineTo(cx, cy + 9f * d)
                path.lineTo(cx - 3f * d, cy + 3f * d)
                path.lineTo(cx - 9f * d, cy)
                path.lineTo(cx - 3f * d, cy - 3f * d)
                path.close()
                canvas.drawPath(path, fillPaint)
            }
            AppSkin.SPRING_FESTIVAL -> {
                // Red & gold lantern
                strokePaint.color = 0xFFD97706.toInt()
                strokePaint.strokeWidth = 1.5f * d
                canvas.drawLine(cx, cy - 13f * d, cx, cy - 8f * d, strokePaint)
                fillPaint.color = 0xFFDC2626.toInt()
                rect.set(cx - 9f * d, cy - 8f * d, cx + 9f * d, cy + 6f * d)
                canvas.drawOval(rect, fillPaint)
                fillPaint.color = 0xFFF59E0B.toInt()
                rect.set(cx - 5f * d, cy - 9f * d, cx + 5f * d, cy - 6.5f * d)
                canvas.drawRoundRect(rect, 2f * d, 2f * d, fillPaint)
                canvas.drawLine(cx, cy + 6f * d, cx, cy + 12f * d, strokePaint)
            }
            AppSkin.CHRISTMAS -> {
                // Pine tree + gold star
                fillPaint.color = 0xFF15803D.toInt()
                path.reset()
                path.moveTo(cx, cy - 11f * d)
                path.lineTo(cx + 9f * d, cy + 6f * d)
                path.lineTo(cx - 9f * d, cy + 6f * d)
                path.close()
                canvas.drawPath(path, fillPaint)
                fillPaint.color = 0xFFFBBF24.toInt()
                canvas.drawCircle(cx, cy - 11f * d, 2.5f * d, fillPaint)
            }
            AppSkin.HALLOWEEN -> {
                // Jack-o'-lantern pumpkin
                fillPaint.color = 0xFFEA580C.toInt()
                rect.set(cx - 10f * d, cy - 7f * d, cx + 10f * d, cy + 8f * d)
                canvas.drawOval(rect, fillPaint)
                strokePaint.color = 0xFF166534.toInt()
                strokePaint.strokeWidth = 2f * d
                canvas.drawLine(cx, cy - 11f * d, cx + 2f * d, cy - 7f * d, strokePaint)
            }
            AppSkin.MID_AUTUMN -> {
                // Full golden moon + cloud wisp
                fillPaint.color = 0xFFFACC15.toInt()
                canvas.drawCircle(cx, cy - 1f * d, 9f * d, fillPaint)
                fillPaint.color = 0x99FFFFFF.toInt()
                rect.set(cx - 11f * d, cy + 3f * d, cx + 6f * d, cy + 8f * d)
                canvas.drawRoundRect(rect, 4f * d, 4f * d, fillPaint)
            }
            AppSkin.QIXI -> {
                // Twin stars + magpie arc
                strokePaint.color = palette.accent
                strokePaint.strokeWidth = 1.6f * d
                rect.set(cx - 10f * d, cy - 6f * d, cx + 10f * d, cy + 10f * d)
                canvas.drawArc(rect, 200f, 140f, false, strokePaint)
                fillPaint.color = palette.accent
                canvas.drawCircle(cx - 7f * d, cy - 5f * d, 2.5f * d, fillPaint)
                canvas.drawCircle(cx + 7f * d, cy - 5f * d, 2.5f * d, fillPaint)
            }
            AppSkin.DUANWU -> {
                // Zongzi bamboo triangle
                fillPaint.color = 0xFF15803D.toInt()
                path.reset()
                path.moveTo(cx, cy - 10f * d)
                path.lineTo(cx + 10f * d, cy + 7f * d)
                path.lineTo(cx - 10f * d, cy + 7f * d)
                path.close()
                canvas.drawPath(path, fillPaint)
                strokePaint.color = 0xFFFDE047.toInt()
                strokePaint.strokeWidth = 1.5f * d
                canvas.drawLine(cx - 5f * d, cy - 1f * d, cx + 5f * d, cy - 1f * d, strokePaint)
            }
        }
    }
}
