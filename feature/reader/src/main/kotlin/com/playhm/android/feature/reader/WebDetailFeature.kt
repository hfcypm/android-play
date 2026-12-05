package com.playhm.android.feature.reader

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TableLayout
import android.widget.TableRow
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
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
import coil.load
import com.playhm.android.core.common.url.UrlPolicy
import com.playhm.android.core.designsystem.R as DesignR
import com.playhm.android.core.designsystem.theme.PlayHmThemeManager
import com.playhm.android.core.domain.repository.SettingsRepository
import com.playhm.android.core.domain.usecase.RecordArticleVisitUseCase
import com.playhm.android.core.model.ReaderFontRatio
import com.playhm.android.core.reader.ArticleReaderExtractor
import com.playhm.android.core.reader.ReaderExtractResult
import com.playhm.android.core.reader.ReaderNode
import com.playhm.android.core.reader.ReaderSanitizer
import com.playhm.android.core.ui.ext.dp
import com.playhm.android.core.ui.ext.launchOnStarted
import com.playhm.android.core.ui.ext.openExternalBrowser
import com.playhm.android.feature.reader.databinding.ActivityWebDetailBinding
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import javax.inject.Inject

enum class DetailDisplayMode {
    LOADING,
    READER,
    WEBVIEW,
    INVALID_URL,
}

data class WebDetailUiState(
    val url: String = "",
    val initialTitle: String = "",
    val hostname: String = "",
    val displayMode: DetailDisplayMode = DetailDisplayMode.LOADING,
    val readerAvailable: Boolean = false,
    val nodes: List<ReaderNode> = emptyList(),
    val fontRatio: ReaderFontRatio = ReaderFontRatio.MEDIUM,
)

@HiltViewModel
class WebDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val readerExtractor: ArticleReaderExtractor,
    private val settingsRepository: SettingsRepository,
    private val recordArticleVisitUseCase: RecordArticleVisitUseCase,
) : ViewModel() {

    private val rawUrl: String = savedStateHandle.get<String>(WebDetailActivity.EXTRA_URL).orEmpty()
    private val rawTitle: String = savedStateHandle.get<String>(WebDetailActivity.EXTRA_TITLE).orEmpty()
    private val parsedUri = UrlPolicy.parseExternalUrl(rawUrl)

    private val internalState = MutableStateFlow(
        WebDetailUiState(
            url = parsedUri?.toASCIIString().orEmpty(),
            initialTitle = rawTitle,
            hostname = UrlPolicy.linkHostname(rawUrl),
            displayMode = if (parsedUri == null) DetailDisplayMode.INVALID_URL else DetailDisplayMode.LOADING,
        ),
    )

    val uiState: StateFlow<WebDetailUiState> = combine(
        internalState,
        settingsRepository.userSettings,
    ) { state, settings ->
        state.copy(fontRatio = settings.readerFontRatio)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = internalState.value,
    )

    init {
        if (parsedUri != null) {
            val normalizedUrl = parsedUri.toASCIIString()
            viewModelScope.launch {
                recordArticleVisitUseCase(normalizedUrl, rawTitle)
            }
            extractArticle(forceRefresh = false)
        }
    }

    fun extractArticle(forceRefresh: Boolean) {
        val validUrl = parsedUri?.toASCIIString() ?: return
        viewModelScope.launch {
            internalState.update { it.copy(displayMode = DetailDisplayMode.LOADING) }
            when (val outcome = readerExtractor.extractArticle(validUrl, forceRefresh = forceRefresh)) {
                is ReaderExtractResult.Success -> {
                    internalState.update {
                        it.copy(
                            displayMode = DetailDisplayMode.READER,
                            readerAvailable = true,
                            nodes = outcome.nodes,
                        )
                    }
                }
                is ReaderExtractResult.Fallback -> {
                    internalState.update {
                        it.copy(
                            displayMode = DetailDisplayMode.WEBVIEW,
                            readerAvailable = false,
                        )
                    }
                }
            }
        }
    }

    fun toggleReaderAndWebView() {
        internalState.update { current ->
            when (current.displayMode) {
                DetailDisplayMode.READER -> current.copy(displayMode = DetailDisplayMode.WEBVIEW)
                DetailDisplayMode.WEBVIEW -> if (current.readerAvailable) {
                    current.copy(displayMode = DetailDisplayMode.READER)
                } else {
                    current
                }
                else -> current
            }
        }
    }

    fun setFontRatio(ratio: ReaderFontRatio) {
        viewModelScope.launch {
            settingsRepository.setReaderFontRatio(ratio)
        }
    }
}

/**
 * 1:1 `WebDetailView` (`next-play-hm/src/views/web-detail-view.tsx`):
 * - Sticky header with circular back button, single-line title + hostname subtitle, Reader/Web toggle,
 *   Reload, and Font Ratio (`90% | 100% | 120%`) + External Browser menu.
 * - Defense-in-depth AST renderer: re-validates `ReaderSanitizer.ALLOWED_TAGS` and strict `http/https`
 *   URLs on every `img`/`a` node before creating Android Views.
 * - Sandboxed WebView fallback with 8-second `BLOCKED_GUARD_MS` timeout / error overlay.
 */
@AndroidEntryPoint
class WebDetailActivity : AppCompatActivity() {

    @Inject
    lateinit var settingsRepository: SettingsRepository

    private lateinit var binding: ActivityWebDetailBinding
    private val viewModel: WebDetailViewModel by viewModels()

    private var renderedNodesHash: Int = 0
    private var renderedRatio: Int = -1
    private var webViewLoadedUrl: String? = null
    private var webViewLoadedOnce: Boolean = false
    private var readerLoadingActive: Boolean = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val blockedTimeoutRunnable = Runnable {
        if (!webViewLoadedOnce && viewModel.uiState.value.displayMode == DetailDisplayMode.WEBVIEW) {
            showWebViewBlockedOverlay()
        }
    }
    private val readerProgressTickRunnable = object : Runnable {
        override fun run() {
            if (!readerLoadingActive) return
            val cur = binding.pbWebLoading.progress
            if (cur < 90) {
                binding.pbWebLoading.progress = (cur + 10).coerceAtMost(90)
                mainHandler.postDelayed(this, 200L)
            }
        }
    }
    private val hideProgressRunnable = Runnable {
        binding.pbWebLoading.isVisible = false
        binding.pbWebLoading.progress = 0
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val settings = runBlocking { settingsRepository.userSettings.first() }
        theme.applyStyle(PlayHmThemeManager.skinOverlayResId(settings.skin), true)

        binding = ActivityWebDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.skinDecorReader.skin = settings.skin

        ViewCompat.setOnApplyWindowInsetsListener(binding.layoutWebDetailRoot) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(top = bars.top, bottom = bars.bottom)
            insets
        }

        configureWebView()
        setupHeaderActions()
        setupScrollIndicator()

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (binding.webViewFallback.isVisible && binding.webViewFallback.canGoBack()) {
                        binding.webViewFallback.goBack()
                    } else {
                        finish()
                    }
                }
            },
        )

        launchOnStarted {
            viewModel.uiState.collect { state ->
                renderState(state)
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        binding.webViewFallback.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadsImagesAutomatically = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            allowFileAccess = false
            allowContentAccess = false
            setSupportMultipleWindows(false)
        }
        binding.webViewFallback.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                binding.pbWebLoading.isVisible = newProgress in 1..99
                binding.pbWebLoading.progress = newProgress
                if (newProgress >= 100) {
                    webViewLoadedOnce = true
                    mainHandler.removeCallbacks(blockedTimeoutRunnable)
                }
            }
        }
        binding.webViewFallback.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val target = request?.url?.toString().orEmpty()
                return UrlPolicy.parseExternalUrl(target) == null
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                webViewLoadedOnce = true
                mainHandler.removeCallbacks(blockedTimeoutRunnable)
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?,
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    showWebViewBlockedOverlay()
                }
            }
        }
    }

    private fun showWebViewBlockedOverlay() {
        binding.layoutWebFallbackCard.isVisible = true
        binding.tvWebFallbackHint.text = getString(DesignR.string.web_detail_blocked_hint)
        binding.btnFallbackOpenExternal.isVisible = true
    }

    private fun setupHeaderActions() {
        binding.btnWebBack.setOnClickListener { finish() }
        binding.btnReaderToggle.setOnClickListener {
            viewModel.toggleReaderAndWebView()
        }
        binding.btnWebReload.setOnClickListener {
            val current = viewModel.uiState.value
            if (current.displayMode == DetailDisplayMode.WEBVIEW) {
                binding.layoutWebFallbackCard.isVisible = false
                webViewLoadedOnce = false
                scheduleBlockedGuard()
                binding.webViewFallback.reload()
            } else {
                viewModel.extractArticle(forceRefresh = true)
            }
        }
        binding.btnWebMenu.setOnClickListener { anchor ->
            showFontAndExternalPopup(anchor)
        }
        binding.btnReaderOpenExternal.setOnClickListener {
            openExternalBrowser(viewModel.uiState.value.url)
        }
        binding.btnFallbackOpenExternal.setOnClickListener {
            openExternalBrowser(viewModel.uiState.value.url)
        }
    }

    private fun scheduleBlockedGuard() {
        mainHandler.removeCallbacks(blockedTimeoutRunnable)
        mainHandler.postDelayed(blockedTimeoutRunnable, BLOCKED_GUARD_MS)
    }

    private fun setupScrollIndicator() {
        binding.scrollReaderContent.setOnScrollChangeListener { v, _, scrollY, _, _ ->
            val child = binding.scrollReaderContent.getChildAt(0) ?: return@setOnScrollChangeListener
            binding.scrollBarReader.updateScroll(
                offset = scrollY,
                range = child.height,
                extent = v.height,
            )
        }
    }

    private fun showFontAndExternalPopup(anchor: View) {
        val currentRatio = viewModel.uiState.value.fontRatio
        val popup = PopupMenu(this, anchor)
        popup.menu.add(0, MENU_FONT_90, 0, formatFontOption(DesignR.string.web_font_small, currentRatio == ReaderFontRatio.SMALL))
        popup.menu.add(0, MENU_FONT_100, 1, formatFontOption(DesignR.string.web_font_normal, currentRatio == ReaderFontRatio.MEDIUM))
        popup.menu.add(0, MENU_FONT_120, 2, formatFontOption(DesignR.string.web_font_large, currentRatio == ReaderFontRatio.LARGE))
        popup.menu.add(1, MENU_OPEN_EXTERNAL, 3, getString(DesignR.string.web_open_external))
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_FONT_90 -> viewModel.setFontRatio(ReaderFontRatio.SMALL)
                MENU_FONT_100 -> viewModel.setFontRatio(ReaderFontRatio.MEDIUM)
                MENU_FONT_120 -> viewModel.setFontRatio(ReaderFontRatio.LARGE)
                MENU_OPEN_EXTERNAL -> openExternalBrowser(viewModel.uiState.value.url)
            }
            true
        }
        popup.show()
    }

    private fun formatFontOption(resId: Int, selected: Boolean): String {
        val base = getString(resId)
        return if (selected) "✓ $base" else base
    }

    private fun renderState(state: WebDetailUiState) {
        val effectiveTitle = state.initialTitle.ifBlank { getString(DesignR.string.web_detail_default_title) }
        binding.tvWebHeaderTitle.text = effectiveTitle
        binding.tvWebHostname.text = state.hostname
        binding.tvWebHostname.isVisible = state.hostname.isNotBlank()

        binding.btnReaderToggle.isVisible = state.readerAvailable
        binding.btnReaderToggle.text = if (state.displayMode == DetailDisplayMode.READER) "Web" else "Reader"

        binding.webViewFallback.settings.textZoom = state.fontRatio.ratio

        when (state.displayMode) {
            DetailDisplayMode.LOADING -> {
                mainHandler.removeCallbacks(blockedTimeoutRunnable)
                mainHandler.removeCallbacks(hideProgressRunnable)
                if (!readerLoadingActive) {
                    readerLoadingActive = true
                    binding.pbWebLoading.isIndeterminate = false
                    binding.pbWebLoading.isVisible = true
                    binding.pbWebLoading.progress = 10
                    mainHandler.removeCallbacks(readerProgressTickRunnable)
                    mainHandler.postDelayed(readerProgressTickRunnable, 200L)
                }
                binding.scrollReaderContent.isVisible = false
                binding.webViewFallback.isVisible = false
                binding.layoutWebFallbackCard.isVisible = false
                binding.scrollBarReader.isVisible = false
            }
            DetailDisplayMode.READER -> {
                mainHandler.removeCallbacks(blockedTimeoutRunnable)
                mainHandler.removeCallbacks(readerProgressTickRunnable)
                if (readerLoadingActive) {
                    readerLoadingActive = false
                    binding.pbWebLoading.progress = 100
                    mainHandler.removeCallbacks(hideProgressRunnable)
                    mainHandler.postDelayed(hideProgressRunnable, 400L)
                }
                binding.scrollReaderContent.isVisible = true
                binding.webViewFallback.isVisible = false
                binding.layoutWebFallbackCard.isVisible = false
                renderExtractedNodes(effectiveTitle, state.nodes, state.fontRatio.ratio)
            }
            DetailDisplayMode.WEBVIEW -> {
                readerLoadingActive = false
                mainHandler.removeCallbacks(readerProgressTickRunnable)
                mainHandler.removeCallbacks(hideProgressRunnable)
                binding.pbWebLoading.isIndeterminate = false
                binding.scrollReaderContent.isVisible = false
                binding.scrollBarReader.isVisible = false
                binding.webViewFallback.isVisible = true
                if (webViewLoadedUrl != state.url && state.url.isNotBlank()) {
                    webViewLoadedUrl = state.url
                    webViewLoadedOnce = false
                    binding.layoutWebFallbackCard.isVisible = false
                    scheduleBlockedGuard()
                    binding.webViewFallback.loadUrl(state.url)
                }
            }
            DetailDisplayMode.INVALID_URL -> {
                readerLoadingActive = false
                mainHandler.removeCallbacks(blockedTimeoutRunnable)
                mainHandler.removeCallbacks(readerProgressTickRunnable)
                mainHandler.removeCallbacks(hideProgressRunnable)
                binding.pbWebLoading.isVisible = false
                binding.scrollReaderContent.isVisible = false
                binding.webViewFallback.isVisible = false
                binding.scrollBarReader.isVisible = false
                binding.layoutWebFallbackCard.isVisible = true
                binding.tvWebFallbackHint.text = getString(DesignR.string.web_invalid_url)
                binding.btnFallbackOpenExternal.isVisible = false
            }
        }
    }

    private fun renderExtractedNodes(title: String, nodes: List<ReaderNode>, fontRatio: Int) {
        val hash = nodes.hashCode()
        if (hash == renderedNodesHash && fontRatio == renderedRatio) return
        renderedNodesHash = hash
        renderedRatio = fontRatio

        val scale = fontRatio / 100f
        binding.tvReaderTitle.text = title
        binding.tvReaderTitle.textSize = 20f * scale
        binding.tvReaderByline.isVisible = false

        binding.layoutReaderBlocks.removeAllViews()
        nodes.forEach { node ->
            renderReaderNode(binding.layoutReaderBlocks, node, scale)
        }
    }

    private fun safeHttpUrl(value: String?): String? {
        if (value.isNullOrBlank()) return null
        return UrlPolicy.parseExternalUrl(value)?.toASCIIString()
    }

    private fun isInlineNode(node: ReaderNode): Boolean =
        node.tag == ReaderSanitizer.TEXT_TAG ||
            node.tag in setOf("span", "strong", "b", "em", "i", "u", "s", "del", "code", "a", "br")

    private fun renderReaderNode(container: LinearLayout, node: ReaderNode, scale: Float) {
        val textPrimary = PlayHmThemeManager.resolveAttrColor(this, DesignR.attr.palTextPrimary)
        val textSecondary = PlayHmThemeManager.resolveAttrColor(this, DesignR.attr.palTextSecondary)
        val accent = PlayHmThemeManager.resolveAttrColor(this, DesignR.attr.palAccent)
        val muted = PlayHmThemeManager.resolveAttrColor(this, DesignR.attr.palMuted)
        val border = PlayHmThemeManager.resolveAttrColor(this, DesignR.attr.palCardBorder)

        if (node.tag == ReaderSanitizer.TEXT_TAG) {
            val value = node.text?.trim().orEmpty()
            if (value.isNotEmpty()) {
                container.addView(
                    TextView(this).apply {
                        text = value
                        setTextColor(textPrimary)
                        textSize = 15.5f * scale
                        setLineSpacing(dp(4).toFloat(), 1.15f)
                    },
                )
            }
            return
        }

        // Defense-in-depth tag allowlist check
        if (node.tag !in ReaderSanitizer.ALLOWED_TAGS) return

        when (node.tag) {
            "h1", "h2", "h3", "h4", "h5", "h6" -> {
                val tv = TextView(this).apply {
                    text = buildInlineSpannable(node.children.orEmpty(), accent)
                    movementMethod = LinkMovementMethod.getInstance()
                    setTextColor(textPrimary)
                    setTypeface(typeface, Typeface.BOLD)
                    textSize = when (node.tag) {
                        "h1" -> 20f
                        "h2" -> 18f
                        "h3" -> 16.5f
                        else -> 15.5f
                    } * scale
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        topMargin = dp(14)
                        bottomMargin = dp(6)
                    }
                }
                container.addView(tv)
            }

            "p", "figcaption" -> {
                val children = node.children.orEmpty()
                val textSpan = buildInlineSpannable(children, accent)
                if (textSpan.isNotBlank()) {
                    val tv = TextView(this).apply {
                        text = textSpan
                        movementMethod = LinkMovementMethod.getInstance()
                        setTextColor(if (node.tag == "figcaption") textSecondary else textPrimary)
                        gravity = if (node.tag == "figcaption") Gravity.CENTER_HORIZONTAL else Gravity.START
                        textSize = (if (node.tag == "figcaption") 12.5f else 15.5f) * scale
                        setLineSpacing(dp(4).toFloat(), 1.18f)
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            bottomMargin = dp(10)
                        }
                    }
                    container.addView(tv)
                }
                collectNestedImages(children).forEach { img ->
                    renderReaderNode(container, img, scale)
                }
            }

            "pre" -> {
                val rawCode = extractPlainText(node).trimEnd()
                if (rawCode.isNotEmpty()) {
                    val scroll = HorizontalScrollView(this).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp(10).toFloat()
                            setColor(muted)
                            setStroke(dp(1), border)
                        }
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            topMargin = dp(6)
                            bottomMargin = dp(12)
                        }
                    }
                    val codeTv = TextView(this).apply {
                        text = rawCode
                        typeface = Typeface.MONOSPACE
                        setTextColor(textPrimary)
                        textSize = 12.5f * scale
                        setTextIsSelectable(true)
                    }
                    scroll.addView(codeTv)
                    container.addView(scroll)
                }
            }

            "blockquote" -> {
                val quoteBox = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(8), dp(10), dp(8))
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(8).toFloat()
                        setColor(muted)
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        topMargin = dp(4)
                        bottomMargin = dp(10)
                    }
                }
                node.children.orEmpty().forEach { child ->
                    if (isInlineNode(child)) {
                        val span = buildInlineSpannable(listOf(child), accent)
                        if (span.isNotBlank()) {
                            quoteBox.addView(
                                TextView(this).apply {
                                    text = span
                                    movementMethod = LinkMovementMethod.getInstance()
                                    setTextColor(textSecondary)
                                    textSize = 14.5f * scale
                                },
                            )
                        }
                    } else {
                        renderReaderNode(quoteBox, child, scale)
                    }
                }
                container.addView(quoteBox)
            }

            "ul", "ol" -> {
                val ordered = node.tag == "ol"
                var itemIndex = 1
                node.children.orEmpty().forEach { li ->
                    if (li.tag != "li") return@forEach
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { bottomMargin = dp(6) }
                    }
                    val marker = TextView(this).apply {
                        text = if (ordered) "${itemIndex++}. " else "• "
                        setTextColor(accent)
                        textSize = 15f * scale
                    }
                    val body = TextView(this).apply {
                        text = buildInlineSpannable(li.children.orEmpty(), accent)
                        movementMethod = LinkMovementMethod.getInstance()
                        setTextColor(textPrimary)
                        textSize = 15f * scale
                        setLineSpacing(dp(3).toFloat(), 1.15f)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    row.addView(marker)
                    row.addView(body)
                    container.addView(row)
                }
            }

            "img" -> {
                val src = safeHttpUrl(node.attrs?.get("src")) ?: return
                val iv = ImageView(this).apply {
                    adjustViewBounds = true
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    contentDescription = node.attrs?.get("alt").orEmpty()
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        topMargin = dp(8)
                        bottomMargin = dp(12)
                    }
                    load(src) { crossfade(true) }
                }
                container.addView(iv)
            }

            "hr" -> {
                container.addView(
                    View(this).apply {
                        setBackgroundColor(border)
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            dp(1),
                        ).apply {
                            topMargin = dp(12)
                            bottomMargin = dp(12)
                        }
                    },
                )
            }

            "table" -> {
                val scroll = HorizontalScrollView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { bottomMargin = dp(12) }
                }
                val table = TableLayout(this)
                collectTableRows(node).forEach { trNode ->
                    val tr = TableRow(this)
                    trNode.children.orEmpty()
                        .filter { it.tag == "th" || it.tag == "td" }
                        .forEach { cell ->
                            val isHeader = cell.tag == "th"
                            tr.addView(
                                TextView(this).apply {
                                    text = extractPlainText(cell).trim()
                                    setPadding(dp(8), dp(6), dp(8), dp(6))
                                    if (isHeader) setTypeface(typeface, Typeface.BOLD)
                                    setTextColor(if (isHeader) textPrimary else textSecondary)
                                    textSize = 13f * scale
                                },
                            )
                        }
                    table.addView(tr)
                }
                scroll.addView(table)
                container.addView(scroll)
            }

            "div", "section", "article", "figure" -> {
                val children = node.children.orEmpty()
                if (children.all { isInlineNode(it) }) {
                    val span = buildInlineSpannable(children, accent)
                    if (span.isNotBlank()) {
                        container.addView(
                            TextView(this).apply {
                                text = span
                                movementMethod = LinkMovementMethod.getInstance()
                                setTextColor(textPrimary)
                                textSize = 15.5f * scale
                                layoutParams = LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                ).apply { bottomMargin = dp(8) }
                            },
                        )
                    }
                } else {
                    children.forEach { child -> renderReaderNode(container, child, scale) }
                }
            }

            else -> {
                val span = buildInlineSpannable(listOf(node), accent)
                if (span.isNotBlank()) {
                    container.addView(
                        TextView(this).apply {
                            text = span
                            movementMethod = LinkMovementMethod.getInstance()
                            setTextColor(textPrimary)
                            textSize = 15.5f * scale
                        },
                    )
                }
            }
        }
    }

    private fun collectTableRows(node: ReaderNode): List<ReaderNode> {
        val rows = mutableListOf<ReaderNode>()
        node.children.orEmpty().forEach { child ->
            when (child.tag) {
                "tr" -> rows += child
                "thead", "tbody" -> rows += collectTableRows(child)
            }
        }
        return rows
    }

    private fun collectNestedImages(nodes: List<ReaderNode>): List<ReaderNode> {
        val out = mutableListOf<ReaderNode>()
        nodes.forEach { n ->
            if (n.tag == "img") out += n
            n.children?.let { out += collectNestedImages(it) }
        }
        return out
    }

    private fun extractPlainText(node: ReaderNode): String {
        if (node.tag == ReaderSanitizer.TEXT_TAG) return node.text.orEmpty()
        if (node.tag == "br") return "\n"
        return node.children.orEmpty().joinToString("") { extractPlainText(it) }
    }

    private fun buildInlineSpannable(nodes: List<ReaderNode>, linkColor: Int): CharSequence {
        val sb = SpannableStringBuilder()
        fun appendAll(list: List<ReaderNode>) {
            list.forEach { n ->
                when (n.tag) {
                    ReaderSanitizer.TEXT_TAG -> sb.append(n.text.orEmpty())
                    "br" -> sb.append("\n")
                    "code" -> {
                        val start = sb.length
                        appendAll(n.children.orEmpty())
                        if (sb.length > start) {
                            sb.setSpan(TypefaceSpan("monospace"), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                    }
                    "strong", "b" -> {
                        val start = sb.length
                        appendAll(n.children.orEmpty())
                        if (sb.length > start) {
                            sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                    }
                    "em", "i" -> {
                        val start = sb.length
                        appendAll(n.children.orEmpty())
                        if (sb.length > start) {
                            sb.setSpan(StyleSpan(Typeface.ITALIC), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                    }
                    "u" -> {
                        val start = sb.length
                        appendAll(n.children.orEmpty())
                        if (sb.length > start) {
                            sb.setSpan(UnderlineSpan(), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                    }
                    "s", "del" -> {
                        val start = sb.length
                        appendAll(n.children.orEmpty())
                        if (sb.length > start) {
                            sb.setSpan(StrikethroughSpan(), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                    }
                    "a" -> {
                        val start = sb.length
                        appendAll(n.children.orEmpty())
                        val safeHref = safeHttpUrl(n.attrs?.get("href"))
                        if (sb.length > start && safeHref != null) {
                            sb.setSpan(
                                object : ClickableSpan() {
                                    override fun onClick(widget: View) {
                                        openExternalBrowser(safeHref)
                                    }

                                    override fun updateDrawState(ds: TextPaint) {
                                        super.updateDrawState(ds)
                                        ds.color = linkColor
                                        ds.flags = ds.flags or Paint.UNDERLINE_TEXT_FLAG
                                    }
                                },
                                start,
                                sb.length,
                                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                            )
                        }
                    }
                    else -> {
                        if (n.tag in ReaderSanitizer.ALLOWED_TAGS && n.tag != "img") {
                            appendAll(n.children.orEmpty())
                        }
                    }
                }
            }
        }
        appendAll(nodes)
        return sb
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(blockedTimeoutRunnable)
        mainHandler.removeCallbacks(readerProgressTickRunnable)
        mainHandler.removeCallbacks(hideProgressRunnable)
        binding.webViewFallback.apply {
            stopLoading()
            loadUrl("about:blank")
            destroy()
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_URL = "extra_url"
        const val EXTRA_TITLE = "extra_title"

        private const val BLOCKED_GUARD_MS = 8_000L
        private const val MENU_FONT_90 = 101
        private const val MENU_FONT_100 = 102
        private const val MENU_FONT_120 = 103
        private const val MENU_OPEN_EXTERNAL = 201

        fun createIntent(context: Context, url: String, title: String): Intent =
            Intent(context, WebDetailActivity::class.java)
                .putExtra(EXTRA_URL, url)
                .putExtra(EXTRA_TITLE, title)
    }
}
