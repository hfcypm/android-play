package com.playhm.android.feature.lab

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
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
import com.playhm.android.core.domain.repository.StockFlashRepository
import com.playhm.android.core.model.StockFlashItem
import com.playhm.android.core.model.StockFlashPage
import com.playhm.android.core.ui.adapter.ListFooterAdapter
import com.playhm.android.core.ui.adapter.ListFooterState
import com.playhm.android.core.ui.ext.attachInfiniteScrollListener
import com.playhm.android.core.ui.ext.dp
import com.playhm.android.core.ui.ext.launchOnStarted
import com.playhm.android.core.ui.ext.openExternalBrowser
import com.playhm.android.core.ui.ext.toFriendlyMessage
import com.playhm.android.core.ui.view.PageStateController
import com.playhm.android.feature.lab.databinding.ActivityStockFlashDetailBinding
import com.playhm.android.feature.lab.databinding.ActivityStockFlashListBinding
import com.playhm.android.feature.lab.databinding.ItemStockFlashCardBinding
import com.playhm.android.feature.lab.databinding.PageStockFlashFeedBinding
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

// =============================================================================
// 1. 7×24 A-Share Flash News ViewModel & Adapter (30 items/page)
// =============================================================================

data class StockFlashUiState(
    val items: List<StockFlashItem> = emptyList(),
    val isInitialLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = true,
    val activeSource: String = "",
    val error: Throwable? = null,
)

@HiltViewModel
class StockFlashViewModel @Inject constructor(
    private val stockFlashRepository: StockFlashRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(StockFlashUiState())
    val uiState: StateFlow<StockFlashUiState> = _uiState.asStateFlow()

    private val _errors = Channel<Throwable>(Channel.BUFFERED)
    val errors = _errors.receiveAsFlow()

    private var nextPage: Int = 1
    private var nextCursor: String = ""
    private var activeLoadJob: Job? = null

    init {
        loadInitial(isPullRefresh = false)
    }

    fun refresh() {
        loadInitial(isPullRefresh = true)
    }

    fun loadInitial(isPullRefresh: Boolean = false) {
        activeLoadJob?.cancel()
        activeLoadJob = viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    isInitialLoading = !isPullRefresh && state.items.isEmpty(),
                    isRefreshing = isPullRefresh,
                    isLoadingMore = false,
                    error = null,
                )
            }
            when (
                val result = stockFlashRepository.getFlashPage(
                    page = 1,
                    cursor = "",
                    pageSize = StockFlashPage.PAGE_SIZE,
                )
            ) {
                is AppResult.Success -> {
                    val pageData = result.data
                    nextPage = pageData.nextPage
                    nextCursor = pageData.nextCursor
                    _uiState.update {
                        it.copy(
                            items = pageData.items.distinctBy { item -> item.id },
                            isInitialLoading = false,
                            isRefreshing = false,
                            hasMore = pageData.hasMore,
                            activeSource = pageData.activeSource,
                            error = null,
                        )
                    }
                }
                is AppResult.Error -> {
                    val currentEmpty = _uiState.value.items.isEmpty()
                    _uiState.update {
                        it.copy(
                            isInitialLoading = false,
                            isRefreshing = false,
                            error = if (currentEmpty) result.error else null,
                        )
                    }
                    if (!currentEmpty) {
                        _errors.send(result.error)
                    }
                }
            }
        }
    }

    fun loadMore() {
        val state = _uiState.value
        if (state.isInitialLoading || state.isRefreshing || state.isLoadingMore || !state.hasMore) {
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMore = true) }
            when (
                val result = stockFlashRepository.getFlashPage(
                    page = nextPage,
                    cursor = nextCursor,
                    pageSize = StockFlashPage.PAGE_SIZE,
                )
            ) {
                is AppResult.Success -> {
                    val pageData = result.data
                    nextPage = pageData.nextPage
                    nextCursor = pageData.nextCursor
                    val merged = (state.items + pageData.items).distinctBy { it.id }
                    _uiState.update {
                        it.copy(
                            items = merged,
                            isLoadingMore = false,
                            hasMore = pageData.hasMore && merged.size > state.items.size,
                            activeSource = pageData.activeSource.ifBlank { it.activeSource },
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
}

class StockFlashAdapter(
    private val onItemClick: (StockFlashItem) -> Unit,
) : ListAdapter<StockFlashItem, StockFlashAdapter.Holder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemStockFlashCardBinding.inflate(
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
        private val binding: ItemStockFlashCardBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: StockFlashItem) {
            val ctx = binding.root.context
            val accent = PlayHmThemeManager.resolveAttrColor(ctx, DesignR.attr.palAccent)
            val primary = PlayHmThemeManager.resolveAttrColor(ctx, DesignR.attr.palTextPrimary)
            val tertiary = PlayHmThemeManager.resolveAttrColor(ctx, DesignR.attr.palTextTertiary)

            binding.viewTimelineDot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (item.important) accent else tertiary)
            }

            binding.tvFlashTime.text = formatShortTime(item.publishTime)
            binding.tvFlashFocusBadge.isVisible = item.important

            val firstTag = item.tags.firstOrNull().orEmpty()
            binding.tvFlashPrimaryTag.isVisible = firstTag.isNotBlank()
            binding.tvFlashPrimaryTag.text = firstTag

            binding.tvFlashSource.text = item.source
            binding.tvFlashTitle.text = item.title
            binding.tvFlashTitle.setTextColor(if (item.important) accent else primary)

            val summaryText = item.content.replace('\n', ' ').trim()
            binding.tvFlashSummary.text = summaryText
            binding.tvFlashSummary.isVisible = summaryText.isNotBlank() && summaryText != item.title

            binding.cardFlashItemRoot.setOnClickListener {
                onItemClick(item)
            }
        }

        private fun formatShortTime(raw: String): String {
            val trimmed = raw.trim()
            return if (trimmed.length >= 19 && trimmed[10] == ' ') {
                trimmed.substring(5, 19)
            } else {
                trimmed.ifBlank { "--:--" }
            }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<StockFlashItem>() {
            override fun areItemsTheSame(oldItem: StockFlashItem, newItem: StockFlashItem): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: StockFlashItem, newItem: StockFlashItem): Boolean =
                oldItem == newItem
        }
    }
}

/**
 * 7×24 A 股快讯列表页。
 *
 * 原本是「自选股 + 快讯」双页签 Hub；自选股已迁移到 `:feature:market`
 * （`MarketWatchlistActivity`），本页因此只负责快讯单一职责。
 *
 * 快讯入口仍从 Lab 索引页的「24H」卡片进入；自选股入口在行情 Hub 顶栏。
 */
@AndroidEntryPoint
class StockFlashListActivity : AppCompatActivity() {

    @Inject
    lateinit var settingsRepository: SettingsRepository

    private lateinit var binding: ActivityStockFlashListBinding
    private lateinit var flashPageBinding: PageStockFlashFeedBinding

    private val flashViewModel: StockFlashViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val settings = runBlocking { settingsRepository.userSettings.first() }
        theme.applyStyle(PlayHmThemeManager.skinOverlayResId(settings.skin), true)

        binding = ActivityStockFlashListBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.skinDecorStockFlash.skin = settings.skin

        ViewCompat.setOnApplyWindowInsetsListener(binding.layoutStockFlashRoot) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(top = bars.top, bottom = bars.bottom)
            insets
        }

        flashPageBinding = PageStockFlashFeedBinding.inflate(layoutInflater)

        binding.btnFlashBack.setOnClickListener { finish() }
        // 搜索按钮打开行情模块的搜索页：lab 不依赖 market，
        // 因此走 :app 注入的静态 hook（与行情入口卡片同一套模式）。
        binding.btnFlashStockSearch.setOnClickListener {
            val opener = stockSearchOpener
            if (opener != null) {
                opener(this)
            } else {
                Toast.makeText(this, DesignR.string.market_entry_unavailable, Toast.LENGTH_SHORT).show()
            }
        }
        binding.btnFlashRefresh.setOnClickListener { flashViewModel.refresh() }

        inflateFlashPageIntoContentArea()

        launchOnStarted {
            flashViewModel.errors.collect { err ->
                Toast.makeText(
                    this@StockFlashListActivity,
                    err.toFriendlyMessage(this@StockFlashListActivity),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    /**
     * 把快讯页直接铺到原 ViewPager2 的位置。
     *
     * 保留 `activity_stock_flash_list.xml` 不变（标题、返回、搜索、刷新都还在），
     * 只把中间的 ViewPager2 换成单页内容——这样不用改动那个布局的其它部分。
     */
    private fun inflateFlashPageIntoContentArea() {
        val container = binding.containerStockFlashContent
        container.removeAllViews()
        container.addView(
            flashPageBinding.root,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        setupFlashPage()
    }

    private fun setupFlashPage() {
        val stateController = PageStateController(flashPageBinding.stateStockFlash)
        val flashAdapter = StockFlashAdapter { item ->
            startActivity(StockFlashDetailActivity.createIntent(this, item))
        }
        val footerAdapter = ListFooterAdapter()

        val isExpandedScreen = resources.configuration.screenWidthDp >= 840
        flashPageBinding.rvStockFlash.apply {
            layoutManager = if (isExpandedScreen) {
                GridLayoutManager(this@StockFlashListActivity, 2).apply {
                    spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                        override fun getSpanSize(position: Int): Int =
                            if (position >= flashAdapter.itemCount) 2 else 1
                    }
                }
            } else {
                LinearLayoutManager(this@StockFlashListActivity)
            }
            adapter = ConcatAdapter(flashAdapter, footerAdapter)
            attachInfiniteScrollListener(prefetchThreshold = 5) {
                flashViewModel.loadMore()
            }
        }

        flashPageBinding.swipeStockFlash.setColorSchemeColors(
            PlayHmThemeManager.resolveAttrColor(this, DesignR.attr.palAccent),
        )
        flashPageBinding.swipeStockFlash.setOnRefreshListener { flashViewModel.refresh() }

        launchOnStarted {
            flashViewModel.uiState.collect { state ->
                flashPageBinding.swipeStockFlash.isRefreshing = state.isRefreshing
                flashAdapter.submitList(state.items)

                val countLabel = getString(DesignR.string.stock_flash_loaded_count, state.items.size)
                flashPageBinding.tvFlashMetaStats.text = if (state.activeSource.isNotBlank()) {
                    "${state.activeSource} · $countLabel"
                } else {
                    countLabel
                }

                footerAdapter.state = when {
                    state.items.isEmpty() -> ListFooterState.HIDDEN
                    state.isLoadingMore -> ListFooterState.LOADING
                    !state.hasMore -> ListFooterState.NO_MORE
                    else -> ListFooterState.HIDDEN
                }

                when {
                    state.isInitialLoading && state.items.isEmpty() -> {
                        flashPageBinding.rvStockFlash.isVisible = false
                        stateController.showLoading()
                    }

                    state.error != null && state.items.isEmpty() -> {
                        flashPageBinding.rvStockFlash.isVisible = false
                        stateController.showError(state.error) {
                            flashViewModel.loadInitial(isPullRefresh = false)
                        }
                    }

                    !state.isInitialLoading && state.items.isEmpty() -> {
                        flashPageBinding.rvStockFlash.isVisible = false
                        stateController.showEmpty()
                    }

                    else -> {
                        flashPageBinding.rvStockFlash.isVisible = true
                        stateController.hide()
                    }
                }
            }
        }
    }

    companion object {
        /**
         * 搜索入口 hook，由 `:app` 的 `PlayHmApplication` 赋值：
         * `StockFlashListActivity.stockSearchOpener = { ctx ->
         *      ctx.startActivity(MarketSearchActivity.createIntent(ctx)) }`
         */
        @Volatile
        var stockSearchOpener: ((Context) -> Unit)? = null

        fun createIntent(context: Context): Intent =
            Intent(context, StockFlashListActivity::class.java)
    }
}

/**
 * Native Stock Flash Detail Page (`StockFlashDetailActivity`):
 * Displays the complete headline, timestamp, source badge, market tags, and full specific content,
 * plus one-tap copy and optional external source browser action.
 */
@AndroidEntryPoint
class StockFlashDetailActivity : AppCompatActivity() {

    @Inject
    lateinit var settingsRepository: SettingsRepository

    private lateinit var binding: ActivityStockFlashDetailBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val settings = runBlocking { settingsRepository.userSettings.first() }
        theme.applyStyle(PlayHmThemeManager.skinOverlayResId(settings.skin), true)

        binding = ActivityStockFlashDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.skinDecorFlashDetail.skin = settings.skin

        ViewCompat.setOnApplyWindowInsetsListener(binding.layoutFlashDetailRoot) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(top = bars.top, bottom = bars.bottom)
            insets
        }

        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        val content = intent.getStringExtra(EXTRA_CONTENT).orEmpty()
        val publishTime = intent.getStringExtra(EXTRA_TIME).orEmpty()
        val source = intent.getStringExtra(EXTRA_SOURCE).orEmpty()
        val docUrl = intent.getStringExtra(EXTRA_DOC_URL).orEmpty()
        val tags = intent.getStringArrayListExtra(EXTRA_TAGS).orEmpty()
        val important = intent.getBooleanExtra(EXTRA_IMPORTANT, false)

        binding.btnFlashDetailBack.setOnClickListener { finish() }

        binding.tvDetailSourceBadge.text = source.ifBlank { getString(DesignR.string.lab_stock_flash_title) }
        binding.tvDetailPublishTime.text = publishTime
        binding.tvDetailPublishTime.isVisible = publishTime.isNotBlank()

        binding.tvDetailTitle.text = title.ifBlank { getString(DesignR.string.stock_flash_detail_title) }
        if (important) {
            binding.tvDetailTitle.setTextColor(
                PlayHmThemeManager.resolveAttrColor(this, DesignR.attr.palAccent),
            )
        }
        binding.tvDetailContent.text = content.ifBlank { title }

        // Render clean tag pills
        binding.containerDetailTags.removeAllViews()
        val displayTags = buildList {
            if (important) add(getString(DesignR.string.stock_flash_focus_tag))
            addAll(tags.filter { it.isNotBlank() })
        }.distinct().take(4)

        binding.containerDetailTags.isVisible = displayTags.isNotEmpty()
        val textSecondary = PlayHmThemeManager.resolveAttrColor(this, DesignR.attr.palTextSecondary)
        displayTags.forEachIndexed { idx, tagText ->
            val chip = TextView(this).apply {
                text = "# $tagText"
                textSize = 11f
                setTextColor(textSecondary)
                setBackgroundResource(DesignR.drawable.bg_pill_unselected)
                val hPad = dp(10)
                val vPad = dp(4)
                setPadding(hPad, vPad, hPad, vPad)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (idx > 0) marginStart = dp(8)
                }
            }
            binding.containerDetailTags.addView(chip)
        }

        binding.btnFlashCopy.setOnClickListener {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val fullCopy = buildString {
                if (title.isNotBlank()) append("【").append(title).append("】\n")
                if (publishTime.isNotBlank()) append(publishTime).append(" · ").append(source).append("\n\n")
                append(content.ifBlank { title })
            }
            clipboard?.setPrimaryClip(ClipData.newPlainText("stock_flash", fullCopy))
            Toast.makeText(this, getString(DesignR.string.stock_flash_copied), Toast.LENGTH_SHORT).show()
        }

        val hasValidUrl = docUrl.startsWith("https://") || docUrl.startsWith("http://")
        binding.btnDetailOpenSource.isVisible = hasValidUrl
        if (hasValidUrl) {
            binding.btnDetailOpenSource.setOnClickListener {
                openExternalBrowser(docUrl)
            }
        }
    }

    companion object {
        const val EXTRA_ID = "extra_flash_id"
        const val EXTRA_TITLE = "extra_flash_title"
        const val EXTRA_CONTENT = "extra_flash_content"
        const val EXTRA_TIME = "extra_flash_time"
        const val EXTRA_SOURCE = "extra_flash_source"
        const val EXTRA_DOC_URL = "extra_flash_doc_url"
        const val EXTRA_TAGS = "extra_flash_tags"
        const val EXTRA_IMPORTANT = "extra_flash_important"

        fun createIntent(context: Context, item: StockFlashItem): Intent =
            Intent(context, StockFlashDetailActivity::class.java).apply {
                putExtra(EXTRA_ID, item.id)
                putExtra(EXTRA_TITLE, item.title)
                putExtra(EXTRA_CONTENT, item.content)
                putExtra(EXTRA_TIME, item.publishTime)
                putExtra(EXTRA_SOURCE, item.source)
                putExtra(EXTRA_DOC_URL, item.docUrl)
                putStringArrayListExtra(EXTRA_TAGS, ArrayList(item.tags))
                putExtra(EXTRA_IMPORTANT, item.important)
            }
    }
}
