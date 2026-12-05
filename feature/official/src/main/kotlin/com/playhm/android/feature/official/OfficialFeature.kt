package com.playhm.android.feature.official

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.designsystem.R as DesignR
import com.playhm.android.core.designsystem.theme.PlayHmThemeManager
import com.playhm.android.core.domain.repository.OfficialRepository
import com.playhm.android.core.domain.usecase.RecordArticleVisitUseCase
import com.playhm.android.core.model.Article
import com.playhm.android.core.model.WxChapter
import com.playhm.android.core.ui.adapter.ArticleListAdapter
import com.playhm.android.core.ui.adapter.ListFooterAdapter
import com.playhm.android.core.ui.adapter.ListFooterState
import com.playhm.android.core.ui.adapter.PillTabOption
import com.playhm.android.core.ui.adapter.PillTabsAdapter
import com.playhm.android.core.ui.ext.attachInfiniteScrollListener
import com.playhm.android.core.ui.ext.launchOnStarted
import com.playhm.android.core.ui.ext.showToast
import com.playhm.android.core.ui.ext.toFriendlyMessage
import com.playhm.android.core.ui.navigation.findNavigator
import com.playhm.android.core.ui.view.PageStateController
import com.playhm.android.feature.official.databinding.FragmentOfficialBinding
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class OfficialUiState(
    val chapters: List<WxChapter> = emptyList(),
    val selectedAccountId: Long = -1L,
    val articles: List<Article> = emptyList(),
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = true,
    val error: Throwable? = null,
)

@HiltViewModel
class OfficialViewModel @Inject constructor(
    private val officialRepository: OfficialRepository,
    private val recordArticleVisitUseCase: RecordArticleVisitUseCase,
) : ViewModel() {

    private val _uiState = MutableStateFlow(OfficialUiState())
    val uiState: StateFlow<OfficialUiState> = _uiState.asStateFlow()

    private val _errors = Channel<Throwable>(Channel.BUFFERED)
    val errors = _errors.receiveAsFlow()

    private var currentPage = 1 // Official starts at page 1
    private var listJob: Job? = null

    init {
        loadChapters(forceRefresh = false)
    }

    fun loadChapters(forceRefresh: Boolean) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = it.chapters.isEmpty(), error = null) }
            when (val result = officialRepository.getWxChapters(forceRefresh)) {
                is AppResult.Success -> {
                    val chapters = result.data
                    val accountId = _uiState.value.selectedAccountId.takeIf { id ->
                        chapters.any { it.id == id }
                    } ?: chapters.firstOrNull()?.id ?: -1L
                    _uiState.update {
                        it.copy(
                            chapters = chapters,
                            selectedAccountId = accountId,
                            isLoading = accountId != -1L && it.articles.isEmpty(),
                        )
                    }
                    if (accountId != -1L) {
                        loadFirstPage(accountId, forceRefresh = forceRefresh)
                    } else {
                        _uiState.update { it.copy(isLoading = false, isRefreshing = false) }
                    }
                }
                is AppResult.Error -> {
                    _uiState.update {
                        it.copy(isLoading = false, isRefreshing = false, error = result.error)
                    }
                }
            }
        }
    }

    fun selectAccount(accountId: Long) {
        if (accountId == _uiState.value.selectedAccountId && _uiState.value.articles.isNotEmpty()) return
        _uiState.update {
            it.copy(
                selectedAccountId = accountId,
                articles = emptyList(),
                isLoading = true,
                hasMore = true,
                error = null,
            )
        }
        loadFirstPage(accountId, forceRefresh = false)
    }

    fun refresh() {
        _uiState.update { it.copy(isRefreshing = true, error = null) }
        loadChapters(forceRefresh = true)
    }

    fun retry() {
        val state = _uiState.value
        if (state.chapters.isEmpty() || state.selectedAccountId == -1L) {
            loadChapters(forceRefresh = true)
        } else {
            _uiState.update { it.copy(isLoading = true, error = null) }
            loadFirstPage(state.selectedAccountId, forceRefresh = true)
        }
    }

    private fun loadFirstPage(accountId: Long, forceRefresh: Boolean) {
        listJob?.cancel()
        listJob = viewModelScope.launch {
            when (
                val result = officialRepository.getWxArticles(
                    chapterId = accountId,
                    page = 1,
                    forceRefresh = forceRefresh,
                )
            ) {
                is AppResult.Success -> {
                    val page = result.data
                    currentPage = 1
                    _uiState.update {
                        it.copy(
                            articles = page.items,
                            isLoading = false,
                            isRefreshing = false,
                            isLoadingMore = false,
                            hasMore = page.hasNextPage,
                            error = null,
                        )
                    }
                }
                is AppResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isRefreshing = false,
                            error = if (it.articles.isEmpty()) result.error else null,
                        )
                    }
                    if (_uiState.value.articles.isNotEmpty()) {
                        _errors.send(result.error)
                    }
                }
            }
        }
    }

    fun loadMore() {
        val state = _uiState.value
        if (state.selectedAccountId == -1L || state.isLoading || state.isRefreshing || state.isLoadingMore || !state.hasMore) {
            return
        }
        val nextPage = currentPage + 1
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMore = true) }
            when (
                val result = officialRepository.getWxArticles(
                    chapterId = state.selectedAccountId,
                    page = nextPage,
                    forceRefresh = false,
                )
            ) {
                is AppResult.Success -> {
                    val page = result.data
                    currentPage = nextPage
                    val merged = (state.articles + page.items).distinctBy { it.id }
                    _uiState.update {
                        it.copy(
                            articles = merged,
                            isLoadingMore = false,
                            hasMore = page.hasNextPage,
                        )
                    }
                }
                is AppResult.Error -> {
                    _uiState.update { it.copy(isLoadingMore = false) }
                    _errors.send(result.error)
                }
            }
        }
    }

    fun onArticleClicked(article: Article) {
        viewModelScope.launch {
            recordArticleVisitUseCase(article.link, article.title)
        }
    }
}

@AndroidEntryPoint
class OfficialFragment : Fragment() {

    private var _binding: FragmentOfficialBinding? = null
    private val binding get() = _binding!!

    private val viewModel: OfficialViewModel by viewModels()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentOfficialBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val stateController = PageStateController(binding.stateOfficial)

        val tabsAdapter = PillTabsAdapter { option ->
            viewModel.selectAccount(option.id)
        }
        binding.rvOfficialTabs.apply {
            layoutManager = LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
            adapter = tabsAdapter
        }

        val articleAdapter = ArticleListAdapter(
            onArticleClick = { article ->
                viewModel.onArticleClicked(article)
                requireContext().findNavigator()?.openArticleDetail(article.link, article.title)
            },
        )
        val footerAdapter = ListFooterAdapter()

        val isExpandedScreen = resources.configuration.screenWidthDp >= 840
        binding.rvOfficialArticles.apply {
            layoutManager = if (isExpandedScreen) {
                GridLayoutManager(requireContext(), 2).apply {
                    spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                        override fun getSpanSize(position: Int): Int =
                            if (position >= articleAdapter.itemCount) 2 else 1
                    }
                }
            } else {
                LinearLayoutManager(requireContext())
            }
            adapter = ConcatAdapter(articleAdapter, footerAdapter)
            attachInfiniteScrollListener { viewModel.loadMore() }
        }

        binding.swipeOfficial.setColorSchemeColors(
            PlayHmThemeManager.resolveAttrColor(requireContext(), DesignR.attr.palAccent),
        )
        binding.swipeOfficial.setOnRefreshListener { viewModel.refresh() }

        viewLifecycleOwner.launchOnStarted {
            viewModel.uiState.collect { state ->
                binding.rvOfficialTabs.isVisible = state.chapters.isNotEmpty()
                tabsAdapter.submitList(state.chapters.map { PillTabOption(it.id, it.name) })
                tabsAdapter.selectedId = state.selectedAccountId

                binding.swipeOfficial.isRefreshing = state.isRefreshing
                articleAdapter.submitList(state.articles)

                footerAdapter.state = when {
                    state.articles.isEmpty() -> ListFooterState.HIDDEN
                    state.isLoadingMore -> ListFooterState.LOADING
                    !state.hasMore -> ListFooterState.NO_MORE
                    else -> ListFooterState.HIDDEN
                }

                when {
                    state.isLoading && state.articles.isEmpty() -> {
                        binding.rvOfficialArticles.isVisible = false
                        stateController.showLoading()
                    }
                    state.error != null && state.articles.isEmpty() -> {
                        binding.rvOfficialArticles.isVisible = false
                        stateController.showError(state.error) { viewModel.retry() }
                    }
                    !state.isLoading && state.articles.isEmpty() -> {
                        binding.rvOfficialArticles.isVisible = false
                        stateController.showEmpty()
                    }
                    else -> {
                        binding.rvOfficialArticles.isVisible = true
                        stateController.hide()
                    }
                }
            }
        }

        viewLifecycleOwner.launchOnStarted {
            viewModel.errors.collect { err ->
                showToast(err.toFriendlyMessage(requireContext()))
            }
        }
    }

    override fun onDestroyView() {
        binding.rvOfficialTabs.adapter = null
        binding.rvOfficialArticles.adapter = null
        _binding = null
        super.onDestroyView()
    }
}
