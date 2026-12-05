package com.playhm.android.feature.system

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.designsystem.R as DesignR
import com.playhm.android.core.designsystem.theme.PlayHmThemeManager
import com.playhm.android.core.domain.repository.SettingsRepository
import com.playhm.android.core.domain.repository.SystemRepository
import com.playhm.android.core.domain.usecase.RecordArticleVisitUseCase
import com.playhm.android.core.model.Article
import com.playhm.android.core.model.TreeChapter
import com.playhm.android.core.model.TreeSection
import com.playhm.android.core.ui.adapter.ArticleListAdapter
import com.playhm.android.core.ui.adapter.ListFooterAdapter
import com.playhm.android.core.ui.adapter.ListFooterState
import com.playhm.android.core.ui.adapter.PillTabOption
import com.playhm.android.core.ui.adapter.PillTabsAdapter
import com.playhm.android.core.ui.ext.attachInfiniteScrollListener
import com.playhm.android.core.ui.ext.launchOnStarted
import com.playhm.android.core.ui.navigation.findNavigator
import com.playhm.android.core.ui.view.PageStateController
import com.playhm.android.feature.system.databinding.ActivityTreeDetailBinding
import com.playhm.android.feature.system.databinding.FragmentSystemBinding
import com.playhm.android.feature.system.databinding.ItemTreeSectionBinding
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import javax.inject.Inject

data class SystemTreeUiState(
    val chapters: List<TreeChapter> = emptyList(),
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val error: Throwable? = null,
)

@HiltViewModel
class SystemViewModel @Inject constructor(
    private val systemRepository: SystemRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SystemTreeUiState())
    val uiState: StateFlow<SystemTreeUiState> = _uiState.asStateFlow()

    init {
        loadTree(forceRefresh = false)
    }

    fun loadTree(forceRefresh: Boolean) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = it.chapters.isEmpty() && !forceRefresh,
                    isRefreshing = forceRefresh,
                    error = null,
                )
            }
            when (val result = systemRepository.getTreeChapters(forceRefresh)) {
                is AppResult.Success -> {
                    _uiState.update {
                        it.copy(
                            chapters = result.data,
                            isLoading = false,
                            isRefreshing = false,
                            error = null,
                        )
                    }
                }
                is AppResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isRefreshing = false,
                            error = if (it.chapters.isEmpty()) result.error else null,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 1:1 `SystemCard` (`next-play-hm/src/views/system-view.tsx`):
 * Large glass card (`minHeight = 108dp`, `radius = 20dp`), 2-column grid on phone / 3-column on tablet,
 * showing chapter title (16sp bold, 2 lines) + child section count (24sp accent bold) + `" · "` joined section names.
 */
private class TreeChapterGridAdapter(
    private val onChapterClick: (TreeChapter) -> Unit,
) : ListAdapter<TreeChapter, TreeChapterGridAdapter.Holder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemTreeSectionBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false,
        )
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class Holder(
        private val binding: ItemTreeSectionBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(chapter: TreeChapter) {
            binding.tvSectionTitle.text = chapter.name
            binding.tvSectionCount.text = chapter.sections.size.toString()
            val summary = chapter.sections.joinToString(" · ") { it.name }
            binding.tvSectionChildrenSummary.text = summary
            binding.tvSectionChildrenSummary.isVisible = summary.isNotBlank()
            binding.cardTreeChapterRoot.setOnClickListener {
                onChapterClick(chapter)
            }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<TreeChapter>() {
            override fun areItemsTheSame(oldItem: TreeChapter, newItem: TreeChapter): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: TreeChapter, newItem: TreeChapter): Boolean =
                oldItem == newItem
        }
    }
}

@AndroidEntryPoint
class SystemFragment : Fragment() {

    private var _binding: FragmentSystemBinding? = null
    private val binding get() = _binding!!

    private val viewModel: SystemViewModel by viewModels()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentSystemBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val stateController = PageStateController(binding.stateSystem)
        val chapterAdapter = TreeChapterGridAdapter { chapter ->
            requireContext().findNavigator()?.openTreeDetail(chapter.id, chapter.name)
        }

        val screenWidthDp = resources.configuration.screenWidthDp
        val spanCount = if (screenWidthDp >= 840) 3 else 2

        binding.rvSystemTree.apply {
            layoutManager = GridLayoutManager(requireContext(), spanCount)
            adapter = chapterAdapter
        }

        binding.swipeSystem.setColorSchemeColors(
            PlayHmThemeManager.resolveAttrColor(requireContext(), DesignR.attr.palAccent),
        )
        binding.swipeSystem.setOnRefreshListener {
            viewModel.loadTree(forceRefresh = true)
        }

        viewLifecycleOwner.launchOnStarted {
            viewModel.uiState.collect { state ->
                binding.swipeSystem.isRefreshing = state.isRefreshing
                chapterAdapter.submitList(state.chapters)
                when {
                    state.isLoading && state.chapters.isEmpty() -> {
                        binding.rvSystemTree.isVisible = false
                        stateController.showLoading()
                    }
                    state.error != null && state.chapters.isEmpty() -> {
                        binding.rvSystemTree.isVisible = false
                        stateController.showError(state.error) { viewModel.loadTree(forceRefresh = true) }
                    }
                    !state.isLoading && state.chapters.isEmpty() -> {
                        binding.rvSystemTree.isVisible = false
                        stateController.showEmpty()
                    }
                    else -> {
                        binding.rvSystemTree.isVisible = true
                        stateController.hide()
                    }
                }
            }
        }
    }

    override fun onDestroyView() {
        binding.rvSystemTree.adapter = null
        _binding = null
        super.onDestroyView()
    }
}

private data class CachedSectionFeed(
    val articles: List<Article>,
    val currentPage: Int,
    val hasMore: Boolean,
)

data class TreeDetailUiState(
    val chapterTitle: String = "",
    val sections: List<TreeSection> = emptyList(),
    val selectedCid: Long = -1L,
    val noSubSections: Boolean = false,
    val articles: List<Article> = emptyList(),
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = true,
    val error: Throwable? = null,
)

/**
 * 1:1 `TreeDetailView` (`next-play-hm/src/views/tree-detail-view.tsx`):
 * - Resolves parent `TreeChapter` via `getChapterById()`, displaying `PillTabs` for `chapter.sections`
 * - Retains per-`cid` paginated article cache in memory so switching sub-tabs back and forth doesn't refetch
 */
@HiltViewModel
class TreeDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val systemRepository: SystemRepository,
    private val recordArticleVisitUseCase: RecordArticleVisitUseCase,
) : ViewModel() {

    private val chapterId: Long = savedStateHandle.get<Long>(TreeDetailActivity.EXTRA_CID) ?: -1L
    private val initialTitle: String = savedStateHandle.get<String>(TreeDetailActivity.EXTRA_NAME).orEmpty()

    private val _uiState = MutableStateFlow(TreeDetailUiState(chapterTitle = initialTitle))
    val uiState: StateFlow<TreeDetailUiState> = _uiState.asStateFlow()

    private val perCidCache = mutableMapOf<Long, CachedSectionFeed>()
    private var activeLoadJob: Job? = null

    init {
        initializeChapter()
    }

    private fun initializeChapter() {
        if (chapterId <= 0L) {
            _uiState.update { it.copy(isLoading = false, noSubSections = true, hasMore = false) }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            when (val chapterRes = systemRepository.getChapterById(chapterId, forceRefresh = false)) {
                is AppResult.Success -> {
                    val chapter = chapterRes.data
                    if (chapter != null) {
                        if (chapter.sections.isEmpty()) {
                            _uiState.update {
                                it.copy(
                                    chapterTitle = chapter.name.ifBlank { initialTitle },
                                    sections = emptyList(),
                                    noSubSections = true,
                                    isLoading = false,
                                    hasMore = false,
                                )
                            }
                        } else {
                            val firstCid = chapter.sections.first().id
                            _uiState.update {
                                it.copy(
                                    chapterTitle = chapter.name.ifBlank { initialTitle },
                                    sections = chapter.sections,
                                    selectedCid = firstCid,
                                    noSubSections = false,
                                )
                            }
                            loadSectionFirstPage(firstCid, forceRefresh = false)
                        }
                    } else {
                        // Direct leaf section cid fallback
                        _uiState.update { it.copy(selectedCid = chapterId) }
                        loadSectionFirstPage(chapterId, forceRefresh = false)
                    }
                }
                is AppResult.Error -> {
                    _uiState.update {
                        it.copy(isLoading = false, error = chapterRes.error)
                    }
                }
            }
        }
    }

    fun selectSection(cid: Long) {
        if (cid == _uiState.value.selectedCid && _uiState.value.articles.isNotEmpty()) return
        val cached = perCidCache[cid]
        if (cached != null) {
            activeLoadJob?.cancel()
            _uiState.update {
                it.copy(
                    selectedCid = cid,
                    articles = cached.articles,
                    hasMore = cached.hasMore,
                    isLoading = false,
                    isRefreshing = false,
                    isLoadingMore = false,
                    error = null,
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    selectedCid = cid,
                    articles = emptyList(),
                    isLoading = true,
                    hasMore = true,
                    error = null,
                )
            }
            loadSectionFirstPage(cid, forceRefresh = false)
        }
    }

    fun refreshCurrentSection() {
        val cid = _uiState.value.selectedCid
        if (cid <= 0L) {
            initializeChapter()
            return
        }
        _uiState.update { it.copy(isRefreshing = true, error = null) }
        loadSectionFirstPage(cid, forceRefresh = true)
    }

    private fun loadSectionFirstPage(cid: Long, forceRefresh: Boolean) {
        activeLoadJob?.cancel()
        activeLoadJob = viewModelScope.launch {
            when (
                val result = systemRepository.getTreeArticles(
                    cid = cid,
                    page = 0,
                    forceRefresh = forceRefresh,
                )
            ) {
                is AppResult.Success -> {
                    val page = result.data
                    perCidCache[cid] = CachedSectionFeed(
                        articles = page.items,
                        currentPage = 0,
                        hasMore = page.hasNextPage,
                    )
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
                }
            }
        }
    }

    fun loadMore() {
        val state = _uiState.value
        val cid = state.selectedCid
        val cached = perCidCache[cid] ?: return
        if (cid <= 0L || state.isLoading || state.isRefreshing || state.isLoadingMore || !state.hasMore) {
            return
        }
        val nextPage = cached.currentPage + 1
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMore = true) }
            when (
                val result = systemRepository.getTreeArticles(
                    cid = cid,
                    page = nextPage,
                    forceRefresh = false,
                )
            ) {
                is AppResult.Success -> {
                    val page = result.data
                    val merged = (state.articles + page.items).distinctBy { it.id }
                    perCidCache[cid] = CachedSectionFeed(
                        articles = merged,
                        currentPage = nextPage,
                        hasMore = page.hasNextPage,
                    )
                    if (_uiState.value.selectedCid == cid) {
                        _uiState.update {
                            it.copy(
                                articles = merged,
                                isLoadingMore = false,
                                hasMore = page.hasNextPage,
                            )
                        }
                    }
                }
                is AppResult.Error -> {
                    _uiState.update { it.copy(isLoadingMore = false) }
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
class TreeDetailActivity : AppCompatActivity() {

    @Inject
    lateinit var settingsRepository: SettingsRepository

    private lateinit var binding: ActivityTreeDetailBinding
    private val viewModel: TreeDetailViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val settings = runBlocking { settingsRepository.userSettings.first() }
        theme.applyStyle(PlayHmThemeManager.skinOverlayResId(settings.skin), true)

        binding = ActivityTreeDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.skinDecorTreeDetail.skin = settings.skin

        ViewCompat.setOnApplyWindowInsetsListener(binding.layoutTreeDetailRoot) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(top = bars.top, bottom = bars.bottom)
            insets
        }

        binding.btnTreeBack.setOnClickListener { finish() }

        val subTabsAdapter = PillTabsAdapter { option ->
            viewModel.selectSection(option.id)
        }
        binding.rvTreeSubTabs.apply {
            layoutManager = LinearLayoutManager(this@TreeDetailActivity, LinearLayoutManager.HORIZONTAL, false)
            adapter = subTabsAdapter
        }

        val stateController = PageStateController(binding.stateTreeDetail)
        val articleAdapter = ArticleListAdapter(
            onArticleClick = { article ->
                viewModel.onArticleClicked(article)
                articleOpener?.invoke(this, article.link, article.title)
            },
        )
        val footerAdapter = ListFooterAdapter()

        binding.rvTreeDetailArticles.apply {
            layoutManager = LinearLayoutManager(this@TreeDetailActivity)
            adapter = ConcatAdapter(articleAdapter, footerAdapter)
            attachInfiniteScrollListener { viewModel.loadMore() }
        }

        binding.swipeTreeDetail.setColorSchemeColors(
            PlayHmThemeManager.resolveAttrColor(this, DesignR.attr.palAccent),
        )
        binding.swipeTreeDetail.setOnRefreshListener {
            viewModel.refreshCurrentSection()
        }

        launchOnStarted {
            viewModel.uiState.collect { state ->
                binding.tvTreeDetailTitle.text = state.chapterTitle
                    .ifBlank { intent.getStringExtra(EXTRA_NAME).orEmpty() }
                    .ifBlank { getString(DesignR.string.tab_system) }

                binding.rvTreeSubTabs.isVisible = state.sections.isNotEmpty()
                subTabsAdapter.submitList(state.sections.map { PillTabOption(it.id, it.name) })
                subTabsAdapter.selectedId = state.selectedCid

                binding.swipeTreeDetail.isVisible = !state.noSubSections
                binding.swipeTreeDetail.isRefreshing = state.isRefreshing
                articleAdapter.submitList(state.articles)
                footerAdapter.state = when {
                    state.articles.isEmpty() -> ListFooterState.HIDDEN
                    state.isLoadingMore -> ListFooterState.LOADING
                    !state.hasMore -> ListFooterState.NO_MORE
                    else -> ListFooterState.HIDDEN
                }

                when {
                    state.noSubSections -> {
                        binding.rvTreeDetailArticles.isVisible = false
                        stateController.showEmpty(getString(DesignR.string.system_no_sections))
                    }
                    state.isLoading && state.articles.isEmpty() -> {
                        binding.rvTreeDetailArticles.isVisible = false
                        stateController.showLoading()
                    }
                    state.error != null && state.articles.isEmpty() -> {
                        binding.rvTreeDetailArticles.isVisible = false
                        stateController.showError(state.error) {
                            viewModel.refreshCurrentSection()
                        }
                    }
                    !state.isLoading && state.articles.isEmpty() -> {
                        binding.rvTreeDetailArticles.isVisible = false
                        stateController.showEmpty()
                    }
                    else -> {
                        binding.rvTreeDetailArticles.isVisible = true
                        stateController.hide()
                    }
                }
            }
        }
    }

    companion object {
        const val EXTRA_CID = "extra_cid"
        const val EXTRA_NAME = "extra_name"

        /** Wired by `:app` startup so `TreeDetailActivity` can open `WebDetailActivity` without circular deps. */
        var articleOpener: ((Context, String, String) -> Unit)? = null

        fun createIntent(context: Context, cid: Long, name: String): Intent =
            Intent(context, TreeDetailActivity::class.java)
                .putExtra(EXTRA_CID, cid)
                .putExtra(EXTRA_NAME, name)
    }
}
