package com.playhm.android.feature.project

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
import com.playhm.android.core.domain.repository.ProjectRepository
import com.playhm.android.core.domain.usecase.RecordArticleVisitUseCase
import com.playhm.android.core.model.ProjectItem
import com.playhm.android.core.model.ProjectTab
import com.playhm.android.core.ui.adapter.ListFooterAdapter
import com.playhm.android.core.ui.adapter.ListFooterState
import com.playhm.android.core.ui.adapter.PillTabOption
import com.playhm.android.core.ui.adapter.PillTabsAdapter
import com.playhm.android.core.ui.adapter.ProjectListAdapter
import com.playhm.android.core.ui.ext.attachInfiniteScrollListener
import com.playhm.android.core.ui.ext.launchOnStarted
import com.playhm.android.core.ui.ext.showToast
import com.playhm.android.core.ui.ext.toFriendlyMessage
import com.playhm.android.core.ui.navigation.findNavigator
import com.playhm.android.core.ui.view.PageStateController
import com.playhm.android.feature.project.databinding.FragmentProjectBinding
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

data class ProjectUiState(
    val tabs: List<ProjectTab> = emptyList(),
    val selectedCid: Long = -1L,
    val projects: List<ProjectItem> = emptyList(),
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = true,
    val error: Throwable? = null,
)

@HiltViewModel
class ProjectViewModel @Inject constructor(
    private val projectRepository: ProjectRepository,
    private val recordArticleVisitUseCase: RecordArticleVisitUseCase,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ProjectUiState())
    val uiState: StateFlow<ProjectUiState> = _uiState.asStateFlow()

    private val _errors = Channel<Throwable>(Channel.BUFFERED)
    val errors = _errors.receiveAsFlow()

    private var currentPage = 1 // Project starts at page 1
    private var listJob: Job? = null

    init {
        loadTabs(forceRefresh = false)
    }

    fun loadTabs(forceRefresh: Boolean) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = it.tabs.isEmpty(), error = null) }
            when (val result = projectRepository.getProjectTabs(forceRefresh)) {
                is AppResult.Success -> {
                    val tabs = result.data
                    val cid = _uiState.value.selectedCid.takeIf { id -> tabs.any { it.id == id } }
                        ?: tabs.firstOrNull()?.id
                        ?: -1L
                    _uiState.update {
                        it.copy(
                            tabs = tabs,
                            selectedCid = cid,
                            isLoading = cid != -1L && it.projects.isEmpty(),
                        )
                    }
                    if (cid != -1L) {
                        loadFirstPage(cid, forceRefresh = forceRefresh)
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

    fun selectTab(cid: Long) {
        if (cid == _uiState.value.selectedCid && _uiState.value.projects.isNotEmpty()) return
        _uiState.update {
            it.copy(
                selectedCid = cid,
                projects = emptyList(),
                isLoading = true,
                hasMore = true,
                error = null,
            )
        }
        loadFirstPage(cid, forceRefresh = false)
    }

    fun refresh() {
        val state = _uiState.value
        if (state.tabs.isEmpty() || state.selectedCid == -1L) {
            loadTabs(forceRefresh = true)
        } else {
            _uiState.update { it.copy(isRefreshing = true, error = null) }
            loadTabs(forceRefresh = true)
        }
    }

    fun retry() {
        val state = _uiState.value
        if (state.tabs.isEmpty() || state.selectedCid == -1L) {
            loadTabs(forceRefresh = true)
        } else {
            _uiState.update { it.copy(isLoading = true, error = null) }
            loadFirstPage(state.selectedCid, forceRefresh = true)
        }
    }

    private fun loadFirstPage(cid: Long, forceRefresh: Boolean) {
        listJob?.cancel()
        listJob = viewModelScope.launch {
            when (val result = projectRepository.getProjectArticles(cid = cid, page = 1, forceRefresh = forceRefresh)) {
                is AppResult.Success -> {
                    val page = result.data
                    currentPage = 1
                    _uiState.update {
                        it.copy(
                            projects = page.items,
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
                            error = if (it.projects.isEmpty()) result.error else null,
                        )
                    }
                    if (_uiState.value.projects.isNotEmpty()) {
                        _errors.send(result.error)
                    }
                }
            }
        }
    }

    fun loadMore() {
        val state = _uiState.value
        if (state.selectedCid == -1L || state.isLoading || state.isRefreshing || state.isLoadingMore || !state.hasMore) {
            return
        }
        val nextPage = currentPage + 1
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMore = true) }
            when (
                val result = projectRepository.getProjectArticles(
                    cid = state.selectedCid,
                    page = nextPage,
                    forceRefresh = false,
                )
            ) {
                is AppResult.Success -> {
                    val page = result.data
                    currentPage = nextPage
                    val merged = (state.projects + page.items).distinctBy { it.id }
                    _uiState.update {
                        it.copy(
                            projects = merged,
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

    fun onProjectClicked(item: ProjectItem) {
        viewModelScope.launch {
            recordArticleVisitUseCase(item.link, item.title)
        }
    }
}

@AndroidEntryPoint
class ProjectFragment : Fragment() {

    private var _binding: FragmentProjectBinding? = null
    private val binding get() = _binding!!

    private val viewModel: ProjectViewModel by viewModels()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentProjectBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val stateController = PageStateController(binding.stateProject)

        val tabsAdapter = PillTabsAdapter { option ->
            viewModel.selectTab(option.id)
        }
        binding.rvProjectTabs.apply {
            layoutManager = LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
            adapter = tabsAdapter
        }

        val projectAdapter = ProjectListAdapter(
            onProjectClick = { item ->
                viewModel.onProjectClicked(item)
                requireContext().findNavigator()?.openArticleDetail(item.link, item.title)
            },
        )
        val footerAdapter = ListFooterAdapter()

        val isExpandedScreen = resources.configuration.screenWidthDp >= 840
        binding.rvProjectList.apply {
            layoutManager = if (isExpandedScreen) {
                GridLayoutManager(requireContext(), 2).apply {
                    spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                        override fun getSpanSize(position: Int): Int =
                            if (position >= projectAdapter.itemCount) 2 else 1
                    }
                }
            } else {
                LinearLayoutManager(requireContext())
            }
            adapter = ConcatAdapter(projectAdapter, footerAdapter)
            attachInfiniteScrollListener { viewModel.loadMore() }
        }

        binding.swipeProject.setColorSchemeColors(
            PlayHmThemeManager.resolveAttrColor(requireContext(), DesignR.attr.palAccent),
        )
        binding.swipeProject.setOnRefreshListener { viewModel.refresh() }

        viewLifecycleOwner.launchOnStarted {
            viewModel.uiState.collect { state ->
                binding.rvProjectTabs.isVisible = state.tabs.isNotEmpty()
                tabsAdapter.submitList(state.tabs.map { PillTabOption(it.id, it.name) })
                tabsAdapter.selectedId = state.selectedCid

                binding.swipeProject.isRefreshing = state.isRefreshing
                projectAdapter.submitList(state.projects)

                footerAdapter.state = when {
                    state.projects.isEmpty() -> ListFooterState.HIDDEN
                    state.isLoadingMore -> ListFooterState.LOADING
                    !state.hasMore -> ListFooterState.NO_MORE
                    else -> ListFooterState.HIDDEN
                }

                when {
                    state.isLoading && state.projects.isEmpty() -> {
                        binding.rvProjectList.isVisible = false
                        stateController.showLoading()
                    }
                    state.error != null && state.projects.isEmpty() -> {
                        binding.rvProjectList.isVisible = false
                        stateController.showError(state.error) { viewModel.retry() }
                    }
                    !state.isLoading && state.projects.isEmpty() -> {
                        binding.rvProjectList.isVisible = false
                        stateController.showEmpty()
                    }
                    else -> {
                        binding.rvProjectList.isVisible = true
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
        binding.rvProjectTabs.adapter = null
        binding.rvProjectList.adapter = null
        _binding = null
        super.onDestroyView()
    }
}
