package com.playhm.android.feature.home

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
import androidx.recyclerview.widget.RecyclerView
import com.playhm.android.core.common.error.isNotLoggedInError
import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.designsystem.R as DesignR
import com.playhm.android.core.designsystem.theme.PlayHmThemeManager
import com.playhm.android.core.domain.repository.AuthRepository
import com.playhm.android.core.domain.repository.HomeRepository
import com.playhm.android.core.domain.repository.MineRepository
import com.playhm.android.core.domain.usecase.RecordArticleVisitUseCase
import com.playhm.android.core.model.Article
import com.playhm.android.core.model.Banner
import com.playhm.android.core.ui.adapter.ArticleListAdapter
import com.playhm.android.core.ui.adapter.ListFooterAdapter
import com.playhm.android.core.ui.adapter.ListFooterState
import com.playhm.android.core.ui.ext.attachInfiniteScrollListener
import com.playhm.android.core.ui.ext.launchOnStarted
import com.playhm.android.core.ui.ext.showToast
import com.playhm.android.core.ui.ext.toFriendlyMessage
import com.playhm.android.core.ui.navigation.findNavigator
import com.playhm.android.core.ui.view.BannerCarouselView
import com.playhm.android.core.ui.view.ConfirmDialogHelper
import com.playhm.android.core.ui.view.PageStateController
import com.playhm.android.feature.home.databinding.FragmentHomeBinding
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class HomeUiState(
    val banners: List<Banner> = emptyList(),
    val articles: List<Article> = emptyList(),
    val isInitialLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = true,
    val error: Throwable? = null,
)

sealed interface HomeUiEvent {
    data class ShowMessage(val error: Throwable?, val successRes: Int? = null) : HomeUiEvent
    data object RequireLogin : HomeUiEvent
}

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val homeRepository: HomeRepository,
    private val mineRepository: MineRepository,
    private val authRepository: AuthRepository,
    private val recordArticleVisitUseCase: RecordArticleVisitUseCase,
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private val _events = Channel<HomeUiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var currentPage = 0 // Home starts at page 0

    init {
        loadInitial(forceRefresh = false)
    }

    fun refresh() {
        loadInitial(forceRefresh = true)
    }

    fun loadInitial(forceRefresh: Boolean) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isInitialLoading = it.articles.isEmpty() && !forceRefresh,
                    isRefreshing = forceRefresh,
                    error = null,
                )
            }
            val bannersDeferred = async { homeRepository.getBanners(forceRefresh) }
            val articlesDeferred = async { homeRepository.getHomeArticles(page = 0, forceRefresh = forceRefresh) }

            val bannersResult = bannersDeferred.await()
            val articlesResult = articlesDeferred.await()

            val banners = (bannersResult as? AppResult.Success)?.data ?: _uiState.value.banners

            when (articlesResult) {
                is AppResult.Success -> {
                    val page = articlesResult.data
                    currentPage = 0
                    _uiState.update {
                        it.copy(
                            banners = banners,
                            articles = page.items,
                            isInitialLoading = false,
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
                            banners = banners,
                            isInitialLoading = false,
                            isRefreshing = false,
                            error = if (it.articles.isEmpty()) articlesResult.error else null,
                        )
                    }
                    if (_uiState.value.articles.isNotEmpty()) {
                        _events.send(HomeUiEvent.ShowMessage(articlesResult.error))
                    }
                }
            }
        }
    }

    fun loadMore() {
        val current = _uiState.value
        if (current.isInitialLoading || current.isRefreshing || current.isLoadingMore || !current.hasMore) {
            return
        }
        val nextPage = currentPage + 1
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMore = true) }
            when (val result = homeRepository.getHomeArticles(page = nextPage, forceRefresh = false)) {
                is AppResult.Success -> {
                    val page = result.data
                    currentPage = nextPage
                    val merged = (current.articles + page.items).distinctBy { it.id }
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
                    _events.send(HomeUiEvent.ShowMessage(result.error))
                }
            }
        }
    }

    fun onArticleClicked(article: Article) {
        viewModelScope.launch {
            recordArticleVisitUseCase(article.link, article.title)
        }
    }

    fun onBannerClicked(banner: Banner) {
        if (banner.link.isNotBlank()) {
            viewModelScope.launch {
                recordArticleVisitUseCase(banner.link, banner.title)
            }
        }
    }

    fun toggleCollect(article: Article) {
        viewModelScope.launch {
            val result = if (article.collect) {
                mineRepository.uncollectFromFeed(article.id)
            } else {
                mineRepository.collectArticle(article.id)
            }
            when (result) {
                is AppResult.Success -> {
                    val updated = !article.collect
                    _uiState.update { state ->
                        state.copy(
                            articles = state.articles.map {
                                if (it.id == article.id) it.copy(collect = updated) else it
                            },
                        )
                    }
                }
                is AppResult.Error -> {
                    if (result.error.isNotLoggedInError()) {
                        authRepository.refreshUserInfo()
                        _events.send(HomeUiEvent.RequireLogin)
                    } else {
                        _events.send(HomeUiEvent.ShowMessage(result.error))
                    }
                }
            }
        }
    }
}

private class BannerHeaderAdapter(
    private val onBannerClick: (Banner) -> Unit,
) : RecyclerView.Adapter<BannerHeaderAdapter.Holder>() {

    var banners: List<Banner> = emptyList()
        set(value) {
            if (field == value) return
            val wasVisible = field.isNotEmpty()
            val nowVisible = value.isNotEmpty()
            field = value
            when {
                !wasVisible && nowVisible -> notifyItemInserted(0)
                wasVisible && !nowVisible -> notifyItemRemoved(0)
                wasVisible && nowVisible -> notifyItemChanged(0)
            }
        }

    override fun getItemCount(): Int = if (banners.isEmpty()) 0 else 1

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = BannerCarouselView(parent.context).apply {
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.carousel.submitBanners(banners, onBannerClick)
    }

    class Holder(val carousel: BannerCarouselView) : RecyclerView.ViewHolder(carousel)
}

@AndroidEntryPoint
class HomeFragment : Fragment() {

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!

    private val viewModel: HomeViewModel by viewModels()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val stateController = PageStateController(binding.stateHome)

        val bannerAdapter = BannerHeaderAdapter { banner ->
            if (banner.link.isNotBlank()) {
                viewModel.onBannerClicked(banner)
                requireContext().findNavigator()?.openArticleDetail(banner.link, banner.title)
            }
        }

        val articleAdapter = ArticleListAdapter(
            onArticleClick = { article ->
                viewModel.onArticleClicked(article)
                requireContext().findNavigator()?.openArticleDetail(article.link, article.title)
            },
            onArticleLongClick = { article ->
                val actionTitle = if (article.collect) {
                    getString(DesignR.string.mine_uncollect_title)
                } else {
                    getString(DesignR.string.mine_tab_collect)
                }
                ConfirmDialogHelper.show(
                    context = requireContext(),
                    title = actionTitle,
                    message = article.title,
                    onConfirm = { viewModel.toggleCollect(article) },
                )
            },
        )
        val footerAdapter = ListFooterAdapter()

        val isExpandedScreen = resources.configuration.screenWidthDp >= 840
        val concat = ConcatAdapter(bannerAdapter, articleAdapter, footerAdapter)
        binding.rvHomeFeed.apply {
            layoutManager = if (isExpandedScreen) {
                GridLayoutManager(requireContext(), 2).apply {
                    spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                        override fun getSpanSize(position: Int): Int {
                            val bannerCount = bannerAdapter.itemCount
                            val articleCount = articleAdapter.itemCount
                            return if (position < bannerCount || position >= bannerCount + articleCount) 2 else 1
                        }
                    }
                }
            } else {
                LinearLayoutManager(requireContext())
            }
            adapter = concat
            attachInfiniteScrollListener { viewModel.loadMore() }
        }

        binding.swipeHome.setColorSchemeColors(
            PlayHmThemeManager.resolveAttrColor(requireContext(), DesignR.attr.palAccent),
        )
        binding.swipeHome.setOnRefreshListener {
            viewModel.refresh()
        }

        viewLifecycleOwner.launchOnStarted {
            viewModel.uiState.collect { state ->
                binding.swipeHome.isRefreshing = state.isRefreshing
                bannerAdapter.banners = state.banners
                articleAdapter.submitList(state.articles)

                footerAdapter.state = when {
                    state.articles.isEmpty() -> ListFooterState.HIDDEN
                    state.isLoadingMore -> ListFooterState.LOADING
                    !state.hasMore -> ListFooterState.NO_MORE
                    else -> ListFooterState.HIDDEN
                }

                when {
                    state.isInitialLoading && state.articles.isEmpty() -> {
                        binding.rvHomeFeed.isVisible = false
                        stateController.showLoading()
                    }
                    state.error != null && state.articles.isEmpty() -> {
                        binding.rvHomeFeed.isVisible = false
                        stateController.showError(state.error) {
                            viewModel.loadInitial(forceRefresh = true)
                        }
                    }
                    !state.isInitialLoading && state.articles.isEmpty() -> {
                        binding.rvHomeFeed.isVisible = false
                        stateController.showEmpty()
                    }
                    else -> {
                        binding.rvHomeFeed.isVisible = true
                        stateController.hide()
                    }
                }
            }
        }

        viewLifecycleOwner.launchOnStarted {
            viewModel.events.collect { event ->
                when (event) {
                    is HomeUiEvent.ShowMessage -> {
                        val msg = event.successRes?.let { getString(it) }
                            ?: event.error.toFriendlyMessage(requireContext())
                        showToast(msg)
                    }
                    HomeUiEvent.RequireLogin -> {
                        requireContext().findNavigator()?.openLogin()
                    }
                }
            }
        }
    }

    override fun onDestroyView() {
        binding.rvHomeFeed.adapter = null
        _binding = null
        super.onDestroyView()
    }
}
