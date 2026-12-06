package com.playhm.android.feature.lab

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.setPadding
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.playhm.android.core.common.result.AppResult
import com.playhm.android.core.designsystem.R as DesignR
import com.playhm.android.core.designsystem.theme.PlayHmThemeManager
import com.playhm.android.core.domain.repository.NetTestRepository
import com.playhm.android.core.domain.repository.SettingsRepository
import com.playhm.android.core.ui.ext.dp
import com.playhm.android.core.ui.ext.toFriendlyMessage
import com.playhm.android.core.ui.view.SegmentedTabsView
import com.playhm.android.feature.lab.databinding.ActivityLabBinding
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.Locale
import javax.inject.Inject
import kotlin.random.Random

enum class LabTool(
    val titleRes: Int,
    val descRes: Int,
    val badge: String,
) {
    CALCULATOR(DesignR.string.lab_calc_title, DesignR.string.lab_calc_desc, "±÷"),
    PIXEL_CONVERTER(DesignR.string.lab_pixel_title, DesignR.string.lab_pixel_desc, "VP"),
    PROVINCE_CITY(DesignR.string.lab_province_title, DesignR.string.lab_province_desc, "省市"),
    LUCKY_DRAW(DesignR.string.lab_lucky_title, DesignR.string.lab_lucky_desc, "9x"),
    TODO(DesignR.string.lab_todo_title, DesignR.string.lab_todo_desc, "✓"),
    GOALS(DesignR.string.lab_goals_title, DesignR.string.lab_goals_desc, "%"),
    SWIPER(DesignR.string.lab_swiper_title, DesignR.string.lab_swiper_desc, "⇄"),
    NAV_DEMO(DesignR.string.lab_nav_title, DesignR.string.lab_nav_desc, "⇶"),
    NET_TEST(DesignR.string.lab_net_title, DesignR.string.lab_net_desc, "HTTP"),
}

@AndroidEntryPoint
class LabActivity : AppCompatActivity() {

    @Inject
    lateinit var settingsRepository: SettingsRepository

    @Inject
    lateinit var netTestRepository: NetTestRepository

    private lateinit var binding: ActivityLabBinding
    private var activeTool: LabTool? = null

    /** 实验室列表的卡片适配器（索引页可见时非空），用于把拖拽结果落库。 */
    private var labToolAdapter: LabToolReorderAdapter? = null

    /** 进入页面时从 DataStore 读出的持久化顺序；空列表表示用户从未拖拽过。 */
    private var storedLabOrder: List<String> = emptyList()

    /** 本次会话是否已提示过“顺序已保存”，避免每次拖拽都弹 Toast。 */
    private var reorderHintShown = false

    /** 当前展示顺序：持久化顺序经 [LabToolOrdering.normalize] 补齐新增工具后的结果。 */
    private val orderedLabTools: List<LabTool>
        get() = LabToolOrdering.normalize(storedLabOrder, LabTool.entries)

    // Persistent in-session states for Todo, Goals, and Nav Stack demos
    private data class TodoItem(val id: Long, val text: String, val done: Boolean)
    private data class GoalItem(val id: Long, val title: String, val progress: Int)

    private val todoItems = mutableListOf(
        TodoItem(1L, "Complete Clean Architecture modularization", true),
        TodoItem(2L, "Verify SSRF 7-gate Article Reader", true),
        TodoItem(3L, "Explore all 7 holiday skins in Light & Dark", false),
    )
    private var todoFilter: String = "ALL"

    private val goalItems = mutableListOf(
        GoalItem(1L, "Kotlin Coroutines & Flow Mastery", 85),
        GoalItem(2L, "HarmonyOS <-> Android 1:1 Parity", 100),
        GoalItem(3L, "Custom View & Spring Physics Polish", 70),
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val settings = runBlocking { settingsRepository.userSettings.first() }
        theme.applyStyle(PlayHmThemeManager.skinOverlayResId(settings.skin), true)
        storedLabOrder = settings.labToolOrder

        binding = ActivityLabBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.skinDecorLab.skin = settings.skin

        ViewCompat.setOnApplyWindowInsetsListener(binding.layoutLabRoot) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.updatePadding(top = bars.top, bottom = bars.bottom)
            insets
        }

        binding.btnLabBack.setOnClickListener { handleBackNavigation() }
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    handleBackNavigation()
                }
            },
        )

        val initialToolName = savedInstanceState?.getString(KEY_ACTIVE_TOOL)
            ?: intent.getStringExtra(EXTRA_INITIAL_TOOL)
        val initialTool = initialToolName?.let { name -> LabTool.entries.find { it.name == name } }
        openTool(initialTool)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_ACTIVE_TOOL, activeTool?.name)
    }

    private fun handleBackNavigation() {
        if (activeTool != null) {
            openTool(null)
        } else {
            finish()
        }
    }

    private fun openTool(tool: LabTool?) {
        activeTool = tool
        binding.tvLabHeaderTitle.text = if (tool == null) {
            getString(DesignR.string.lab_title)
        } else {
            getString(tool.titleRes)
        }
        if (tool != null) labToolAdapter = null
        binding.containerLabScreen.removeAllViews()
        val view = when (tool) {
            null -> buildIndexScreen()
            LabTool.CALCULATOR -> buildCalculatorScreen()
            LabTool.PIXEL_CONVERTER -> buildPixelConverterScreen()
            LabTool.PROVINCE_CITY -> buildProvinceCityScreen()
            LabTool.LUCKY_DRAW -> buildLuckyDrawScreen()
            LabTool.TODO -> buildTodoScreen()
            LabTool.GOALS -> buildGoalsScreen()
            LabTool.SWIPER -> buildSwiperScreen()
            LabTool.NAV_DEMO -> buildNavDemoScreen()
            LabTool.NET_TEST -> buildNetTestScreen()
        }
        binding.containerLabScreen.addView(
            view,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
    }

    private fun buildIndexScreen(): View {
        val scroll = ScrollView(this).apply { id = R.id.layoutLabIndexScroll }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(28))
        }
        root.addView(
            TextView(this).apply {
                text = getString(DesignR.string.lab_subtitle)
                setTextColor(attrColor(DesignR.attr.palTextSecondary))
                textSize = 13f
                setPadding(dp(2), 0, dp(2), dp(12))
            },
        )
        root.addView(buildStockFlashEntryCard())

        // 长按卡片即可上下拖动排序，顺序持久化到 DataStore，下次进入按保存顺序渲染。
        root.addView(
            TextView(this).apply {
                id = R.id.tvLabReorderHint
                text = getString(DesignR.string.lab_reorder_hint)
                setTextColor(attrColor(DesignR.attr.palTextTertiary))
                textSize = 11.5f
                setPadding(dp(2), dp(2), dp(2), dp(8))
            },
        )

        val adapter = LabToolReorderAdapter(
            context = this,
            tools = orderedLabTools,
            onToolClick = { tool -> openTool(tool) },
        )
        adapter.isCustomOrder = storedLabOrder.isNotEmpty()
        labToolAdapter = adapter
        val recycler = RecyclerView(this).apply {
            id = R.id.rvLabTools
            layoutManager = LinearLayoutManager(this@LabActivity)
            setHasFixedSize(false)
            itemAnimator = DefaultItemAnimator().apply {
                // 拖拽让位时“上下带动画”更柔和。
                moveDuration = 210L
                addDuration = 160L
                removeDuration = 160L
            }
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            isNestedScrollingEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        recycler.adapter = adapter
        LabToolDragHelper(
            recyclerView = recycler,
            onDragStateChanged = { dragging -> onLabDragStateChanged(dragging) },
            onOrderChanged = { order -> onLabOrderChanged(order) },
        )
        root.addView(recycler)

        // 行情入口（不走 LabTool 枚举：smoke-07 会遍历 entries 并断言每页只有 1 个子 View，
        // 行情页需要网络与本地数据，放在枚举里会让 smoke 变脆）。由 :app 注入 opener。
        root.addView(buildMarketEntryCard())
        scroll.addView(root)
        return scroll
    }

    /**
     * 「A 股行情」独立卡片。
     *
     * `:feature:lab` **不依赖** `:feature:market`（否则 lab ↔ market 横向依赖成环），
     * 因此这里只能通过 [marketEntryOpener] 这个静态 hook 跳转，由 `PlayHmApplication` 赋值。
     */
    private fun buildMarketEntryCard(): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(DesignR.drawable.bg_glass_card)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(6)
                bottomMargin = dp(10)
            }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                val opener = marketEntryOpener
                if (opener != null) {
                    opener(this@LabActivity)
                } else {
                    Toast.makeText(
                        this@LabActivity,
                        DesignR.string.market_entry_unavailable,
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
        card.addView(
            TextView(this).apply {
                text = "A股"
                gravity = Gravity.CENTER
                textSize = 12f
                paint.isFakeBoldText = true
                setTextColor(Color.WHITE)
                setBackgroundResource(DesignR.drawable.bg_accent_pill_button)
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            },
        )
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(14)
            }
        }
        textCol.addView(
            TextView(this).apply {
                text = getString(DesignR.string.market_lab_entry_title)
                textSize = 15f
                paint.isFakeBoldText = true
                setTextColor(attrColor(DesignR.attr.palTextPrimary))
            },
        )
        textCol.addView(
            TextView(this).apply {
                text = getString(DesignR.string.market_lab_entry_desc)
                textSize = 12f
                setTextColor(attrColor(DesignR.attr.palTextSecondary))
            },
        )
        card.addView(textCol)
        card.addView(
            TextView(this).apply {
                text = "›"
                textSize = 20f
                setTextColor(attrColor(DesignR.attr.palTextTertiary))
            },
        )
        return card
    }

    private fun buildStockFlashEntryCard(): View {
        val accent = attrColor(DesignR.attr.palAccent)
        val card = LinearLayout(this).apply {
            id = R.id.cardLabStockFlashEntry
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(attrColor(DesignR.attr.palCard))
                setStroke(dp(1), accent)
            }
            setPadding(dp(14), dp(15), dp(14), dp(15))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = dp(12)
            }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                startActivity(StockFlashListActivity.createIntent(this@LabActivity))
            }
        }
        val badgeView = TextView(this).apply {
            text = "24H"
            gravity = Gravity.CENTER
            textSize = 12f
            paint.isFakeBoldText = true
            setTextColor(Color.WHITE)
            setBackgroundResource(DesignR.drawable.bg_accent_pill_button)
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        }
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(14)
            }
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        titleRow.addView(
            TextView(this).apply {
                text = getString(DesignR.string.lab_stock_flash_title)
                textSize = 15.5f
                paint.isFakeBoldText = true
                setTextColor(attrColor(DesignR.attr.palTextPrimary))
            },
        )
        titleRow.addView(
            TextView(this).apply {
                text = "LIVE"
                textSize = 9.5f
                paint.isFakeBoldText = true
                setTextColor(Color.WHITE)
                setBackgroundResource(DesignR.drawable.bg_accent_pill_button)
                setPadding(dp(6), dp(1), dp(6), dp(1))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    marginStart = dp(8)
                }
            },
        )
        titleRow.addView(
            View(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
            },
        )
        // Top-right A-Share search quick capsule button on the flash entry card
        titleRow.addView(
            LinearLayout(this).apply {
                id = R.id.btnLabStockSearch
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(999).toFloat()
                    setColor(attrColor(DesignR.attr.palPill))
                    setStroke(dp(1), accent)
                }
                setPadding(dp(9), dp(4), dp(9), dp(4))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    // 搜索页已迁到 :feature:market；lab 不直接依赖它，走 :app 注入的 hook。
                    // 与快讯页顶栏的搜索按钮共用同一个 opener。
                    val opener = StockFlashListActivity.stockSearchOpener
                    if (opener != null) {
                        opener(this@LabActivity)
                    } else {
                        Toast.makeText(
                            this@LabActivity,
                            DesignR.string.market_entry_unavailable,
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
                addView(
                    TextView(this@LabActivity).apply {
                        text = "🔍 ${getString(DesignR.string.stock_search_entry_short)}"
                        textSize = 11.5f
                        paint.isFakeBoldText = true
                        setTextColor(accent)
                    },
                )
            },
        )
        textCol.addView(titleRow)
        textCol.addView(
            TextView(this).apply {
                text = getString(DesignR.string.lab_stock_flash_desc)
                textSize = 12f
                setTextColor(attrColor(DesignR.attr.palTextSecondary))
                setPadding(0, dp(4), 0, 0)
            },
        )
        card.addView(badgeView)
        card.addView(textCol)
        card.addView(
            TextView(this).apply {
                text = "›"
                textSize = 20f
                setTextColor(accent)
            },
        )
        return card
    }

    // 1. Calculator
    private fun buildCalculatorScreen(): View {
        var calcState = CalculatorState()
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(12), dp(16), dp(24))
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(DesignR.drawable.bg_glass_card_lg)
            setPadding(dp(18))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        val exprView = TextView(this).apply {
            gravity = Gravity.END
            textSize = 13f
            setTextColor(attrColor(DesignR.attr.palTextTertiary))
            minHeight = dp(20)
        }
        val displayView = TextView(this).apply {
            text = "0"
            gravity = Gravity.END
            textSize = 36f
            typeface = Typeface.MONOSPACE
            paint.isFakeBoldText = true
            maxLines = 1
            setTextColor(attrColor(DesignR.attr.palTextPrimary))
            setPadding(0, dp(6), 0, dp(16))
        }
        card.addView(exprView)
        card.addView(displayView)

        fun renderCalc() {
            displayView.text = calcState.display
            exprView.text = if (calcState.accumulator != null && calcState.pendingOp != null) {
                "${CalculatorState.formatNumber(calcState.accumulator!!)} ${calcState.pendingOp}"
            } else {
                ""
            }
        }

        val rows = listOf(
            listOf("AC", "±", "%", "÷"),
            listOf("7", "8", "9", "×"),
            listOf("4", "5", "6", "−"),
            listOf("1", "2", "3", "+"),
            listOf("0", ".", "="),
        )
        rows.forEach { rowKeys ->
            val rowLayout = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(8) }
            }
            rowKeys.forEachIndexed { idx, key ->
                val isOperator = key in setOf("÷", "×", "−", "+", "=")
                val weight = if (key == "0") 2f else 1f
                val btn = TextView(this).apply {
                    text = key
                    gravity = Gravity.CENTER
                    textSize = 18f
                    paint.isFakeBoldText = true
                    setTextColor(
                        if (isOperator) Color.WHITE else attrColor(DesignR.attr.palTextPrimary),
                    )
                    setBackgroundResource(
                        if (isOperator) DesignR.drawable.bg_accent_pill_button else DesignR.drawable.bg_pill_unselected,
                    )
                    layoutParams = LinearLayout.LayoutParams(0, dp(54), weight).apply {
                        if (idx > 0) marginStart = dp(8)
                    }
                    setOnClickListener {
                        calcState = when (key) {
                            "AC" -> calcState.clearAll()
                            "±" -> calcState.toggleSign()
                            "%" -> calcState.percent()
                            "." -> calcState.inputDot()
                            "+" -> calcState.applyOperator('+')
                            "−" -> calcState.applyOperator('-')
                            "×" -> calcState.applyOperator('*')
                            "÷" -> calcState.applyOperator('/')
                            "=" -> calcState.evaluateEquals()
                            else -> calcState.inputDigit(key.first())
                        }
                        renderCalc()
                    }
                }
                rowLayout.addView(btn)
            }
            card.addView(rowLayout)
        }

        wrapper.addView(card)
        return wrapper
    }

    // 2. Pixel Converter (px / vp / fp / lpx)
    private fun buildPixelConverterScreen(): View {
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(24))
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(DesignR.drawable.bg_glass_card_lg)
            setPadding(dp(18))
        }

        var selectedUnit = "px"
        var densityScale = 3.0
        var inputVal = 108.0

        val resultContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(14), 0, 0)
        }

        fun refreshOutputs() {
            resultContainer.removeAllViews()
            val px = PixelUnitConverter.toPx(inputVal, selectedUnit, densityScale = densityScale)
            val out = PixelUnitConverter.convertFromPx(px, densityScale = densityScale)
            listOf(
                "px (Physical Pixels)" to out.px,
                "vp / dp (Density Independent)" to out.vp,
                "fp / sp (Scaled Font)" to out.fp,
                "lpx (720 Design Width)" to out.lpx,
            ).forEach { (label, v) ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(8), 0, dp(8))
                }
                row.addView(
                    TextView(this).apply {
                        text = label
                        textSize = 13f
                        setTextColor(attrColor(DesignR.attr.palTextSecondary))
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    },
                )
                row.addView(
                    TextView(this).apply {
                        text = String.format(Locale.US, "%.2f", v)
                        textSize = 15f
                        typeface = Typeface.MONOSPACE
                        paint.isFakeBoldText = true
                        setTextColor(attrColor(DesignR.attr.palAccent))
                    },
                )
                resultContainer.addView(row)
            }
        }

        val unitSeg = SegmentedTabsView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36))
            setSegments(
                segments = listOf(
                    SegmentedTabsView.Segment("px", "px"),
                    SegmentedTabsView.Segment("vp", "vp/dp"),
                    SegmentedTabsView.Segment("fp", "fp/sp"),
                    SegmentedTabsView.Segment("lpx", "lpx"),
                ),
                selectedKey = selectedUnit,
                onSelected = {
                    selectedUnit = it
                    refreshOutputs()
                },
            )
        }
        card.addView(unitSeg)

        val valueInput = EditText(this).apply {
            setText("108")
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setBackgroundResource(DesignR.drawable.bg_glass_input)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setTextColor(attrColor(DesignR.attr.palTextPrimary))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)).apply {
                topMargin = dp(12)
            }
            addTextChangedListener(
                object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                    override fun afterTextChanged(s: Editable?) {
                        inputVal = s?.toString()?.toDoubleOrNull() ?: 0.0
                        refreshOutputs()
                    }
                },
            )
        }
        card.addView(valueInput)

        val densitySeg = SegmentedTabsView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(34)).apply {
                topMargin = dp(10)
            }
            setSegments(
                segments = listOf(
                    SegmentedTabsView.Segment(2.0, "2.0x (xhdpi)"),
                    SegmentedTabsView.Segment(3.0, "3.0x (xxhdpi)"),
                    SegmentedTabsView.Segment(3.5, "3.5x (xxxhdpi)"),
                ),
                selectedKey = densityScale,
                onSelected = {
                    densityScale = it
                    refreshOutputs()
                },
            )
        }
        card.addView(densitySeg)
        card.addView(resultContainer)

        refreshOutputs()
        root.addView(card)
        scroll.addView(root)
        return scroll
    }

    // 3. Province-City Dual Linked Selector
    private fun buildProvinceCityScreen(): View {
        var selectedProvinceIdx = 0
        var selectedCityIdx = 0

        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(24))
        }
        val summaryBanner = TextView(this).apply {
            setBackgroundResource(DesignR.drawable.bg_glass_card)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            textSize = 14f
            paint.isFakeBoldText = true
            setTextColor(attrColor(DesignR.attr.palAccent))
        }
        wrapper.addView(summaryBanner)

        val columns = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            ).apply { topMargin = dp(12) }
        }
        val provinceList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val cityList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        fun renderLists() {
            val prov = LabDatasets.PROVINCES[selectedProvinceIdx]
            val city = prov.cities.getOrElse(selectedCityIdx) { prov.cities.first() }
            summaryBanner.text = "${prov.name} · $city"

            provinceList.removeAllViews()
            LabDatasets.PROVINCES.forEachIndexed { idx, p ->
                val active = idx == selectedProvinceIdx
                provinceList.addView(
                    TextView(this).apply {
                        text = p.name
                        textSize = 14f
                        paint.isFakeBoldText = active
                        setPadding(dp(12), dp(12), dp(12), dp(12))
                        setBackgroundResource(
                            if (active) DesignR.drawable.bg_pill_selected else 0,
                        )
                        setTextColor(
                            attrColor(if (active) DesignR.attr.palAccent else DesignR.attr.palTextPrimary),
                        )
                        setOnClickListener {
                            selectedProvinceIdx = idx
                            selectedCityIdx = 0
                            renderLists()
                        }
                    },
                )
            }

            cityList.removeAllViews()
            prov.cities.forEachIndexed { idx, c ->
                val active = idx == selectedCityIdx
                cityList.addView(
                    TextView(this).apply {
                        text = c
                        textSize = 14f
                        paint.isFakeBoldText = active
                        setPadding(dp(12), dp(12), dp(12), dp(12))
                        setBackgroundResource(
                            if (active) DesignR.drawable.bg_pill_selected else 0,
                        )
                        setTextColor(
                            attrColor(if (active) DesignR.attr.palAccent else DesignR.attr.palTextSecondary),
                        )
                        setOnClickListener {
                            selectedCityIdx = idx
                            renderLists()
                        }
                    },
                )
            }
        }

        val leftScroll = ScrollView(this).apply {
            setBackgroundResource(DesignR.drawable.bg_glass_card)
            setPadding(dp(8))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                marginEnd = dp(6)
            }
            addView(provinceList)
        }
        val rightScroll = ScrollView(this).apply {
            setBackgroundResource(DesignR.drawable.bg_glass_card)
            setPadding(dp(8))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.2f).apply {
                marginStart = dp(6)
            }
            addView(cityList)
        }
        columns.addView(leftScroll)
        columns.addView(rightScroll)
        wrapper.addView(columns)
        renderLists()
        return wrapper
    }

    // 4. 9-Grid Lucky Draw Wheel
    private fun buildLuckyDrawScreen(): View {
        val isEn = resources.configuration.locales[0]?.language == "en"
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
        }
        val resultTv = TextView(this).apply {
            text = getString(DesignR.string.lab_lucky_desc)
            textSize = 15f
            paint.isFakeBoldText = true
            setTextColor(attrColor(DesignR.attr.palAccent))
            setPadding(0, 0, 0, dp(16))
        }
        wrapper.addView(resultTv)

        val grid = GridLayout(this).apply {
            rowCount = 3
            columnCount = 3
            setBackgroundResource(DesignR.drawable.bg_glass_card_lg)
            setPadding(dp(12))
        }

        // Map perimeter slot index 0..7 to 3x3 cell coordinates
        val perimeterOrder = listOf(0, 1, 2, 5, 8, 7, 6, 3)
        val slotViews = arrayOfNulls<TextView>(8)
        var isSpinning = false

        fun highlightSlot(activePerimeterIdx: Int) {
            for (i in 0 until 8) {
                val tv = slotViews[i] ?: continue
                val active = i == activePerimeterIdx
                tv.setBackgroundResource(
                    if (active) DesignR.drawable.bg_accent_pill_button else DesignR.drawable.bg_pill_unselected,
                )
                tv.setTextColor(
                    if (active) Color.WHITE else attrColor(DesignR.attr.palTextPrimary),
                )
            }
        }

        for (cellIdx in 0 until 9) {
            if (cellIdx == 4) {
                val startBtn = TextView(this).apply {
                    text = "GO"
                    gravity = Gravity.CENTER
                    textSize = 18f
                    paint.isFakeBoldText = true
                    setTextColor(Color.WHITE)
                    setBackgroundResource(DesignR.drawable.bg_accent_pill_button)
                    layoutParams = GridLayout.LayoutParams().apply {
                        width = dp(92)
                        height = dp(82)
                        setMargins(dp(4), dp(4), dp(4), dp(4))
                    }
                    setOnClickListener {
                        if (isSpinning) return@setOnClickListener
                        isSpinning = true
                        val winnerIdx = Random.nextInt(8)
                        val totalSteps = 24 + winnerIdx
                        ValueAnimator.ofInt(0, totalSteps).apply {
                            duration = 2800L
                            interpolator = DecelerateInterpolator(2.2f)
                            addUpdateListener { anim ->
                                val step = anim.animatedValue as Int
                                highlightSlot(step % 8)
                            }
                            addListener(
                                object : AnimatorListenerAdapter() {
                                    override fun onAnimationEnd(animation: Animator) {
                                        isSpinning = false
                                        val prize = LabDatasets.PRIZE_SLOTS[winnerIdx]
                                        val label = if (isEn) prize.labelEn else prize.labelZh
                                        resultTv.text = "🎉 $label"
                                    }
                                },
                            )
                            start()
                        }
                    }
                }
                grid.addView(startBtn)
            } else {
                val perimIdx = perimeterOrder.indexOf(cellIdx)
                val slot = LabDatasets.PRIZE_SLOTS[perimIdx]
                val cellTv = TextView(this).apply {
                    text = if (isEn) slot.labelEn else slot.labelZh
                    gravity = Gravity.CENTER
                    textSize = 12f
                    paint.isFakeBoldText = true
                    setPadding(dp(6))
                    setBackgroundResource(DesignR.drawable.bg_pill_unselected)
                    setTextColor(attrColor(DesignR.attr.palTextPrimary))
                    layoutParams = GridLayout.LayoutParams().apply {
                        width = dp(92)
                        height = dp(82)
                        setMargins(dp(4), dp(4), dp(4), dp(4))
                    }
                }
                slotViews[perimIdx] = cellTv
                grid.addView(cellTv)
            }
        }
        wrapper.addView(grid)
        return wrapper
    }

    // 5. Todo List
    private fun buildTodoScreen(): View {
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(24))
        }
        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val etNewTodo = EditText(this).apply {
            hint = getString(DesignR.string.lab_todo_title) + "…"
            setBackgroundResource(DesignR.drawable.bg_glass_input)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setTextColor(attrColor(DesignR.attr.palTextPrimary))
            setHintTextColor(attrColor(DesignR.attr.palTextTertiary))
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
        }
        val listBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, 0)
        }

        fun renderTodos() {
            listBox.removeAllViews()
            val visible = when (todoFilter) {
                "ACTIVE" -> todoItems.filter { !it.done }
                "DONE" -> todoItems.filter { it.done }
                else -> todoItems
            }
            visible.forEach { item ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setBackgroundResource(DesignR.drawable.bg_glass_card)
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { bottomMargin = dp(8) }
                }
                val cb = CheckBox(this).apply {
                    isChecked = item.done
                    setOnCheckedChangeListener { _, checked ->
                        val i = todoItems.indexOfFirst { it.id == item.id }
                        if (i >= 0) todoItems[i] = item.copy(done = checked)
                        renderTodos()
                    }
                }
                val label = TextView(this).apply {
                    text = item.text
                    textSize = 14f
                    paint.isStrikeThruText = item.done
                    setTextColor(
                        attrColor(if (item.done) DesignR.attr.palTextTertiary else DesignR.attr.palTextPrimary),
                    )
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                val del = TextView(this).apply {
                    text = "✕"
                    textSize = 14f
                    setPadding(dp(8), dp(4), dp(8), dp(4))
                    setTextColor(attrColor(DesignR.attr.palTextTertiary))
                    setOnClickListener {
                        todoItems.removeAll { it.id == item.id }
                        renderTodos()
                    }
                }
                row.addView(cb)
                row.addView(label)
                row.addView(del)
                listBox.addView(row)
            }
        }

        val addBtn = TextView(this).apply {
            text = "+"
            gravity = Gravity.CENTER
            textSize = 20f
            paint.isFakeBoldText = true
            setTextColor(Color.WHITE)
            setBackgroundResource(DesignR.drawable.bg_accent_pill_button)
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(42)).apply { marginStart = dp(8) }
            setOnClickListener {
                val txt = etNewTodo.text?.toString()?.trim().orEmpty()
                if (txt.isNotEmpty()) {
                    todoItems.add(0, TodoItem(System.nanoTime(), txt, false))
                    etNewTodo.text?.clear()
                    renderTodos()
                }
            }
        }
        inputRow.addView(etNewTodo)
        inputRow.addView(addBtn)
        root.addView(inputRow)

        val filterSeg = SegmentedTabsView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36)).apply {
                topMargin = dp(12)
            }
            setSegments(
                segments = listOf(
                    SegmentedTabsView.Segment("ALL", "All"),
                    SegmentedTabsView.Segment("ACTIVE", "Active"),
                    SegmentedTabsView.Segment("DONE", "Done"),
                ),
                selectedKey = todoFilter,
                onSelected = {
                    todoFilter = it
                    renderTodos()
                },
            )
        }
        root.addView(filterSeg)
        root.addView(listBox)
        renderTodos()
        scroll.addView(root)
        return scroll
    }

    // 6. Goal Progress Manager (Add goal at 0%, +10% step button, SeekBar, and delete)
    private fun buildGoalsScreen(): View {
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(24))
        }
        val overallTv = TextView(this).apply {
            setBackgroundResource(DesignR.drawable.bg_glass_card)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            textSize = 15f
            paint.isFakeBoldText = true
            setTextColor(attrColor(DesignR.attr.palAccent))
        }

        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
        }
        val etNewGoal = EditText(this).apply {
            hint = getString(DesignR.string.lab_goals_title) + "…"
            setBackgroundResource(DesignR.drawable.bg_glass_input)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setTextColor(attrColor(DesignR.attr.palTextPrimary))
            setHintTextColor(attrColor(DesignR.attr.palTextTertiary))
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
        }

        val goalsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(12), 0, 0)
        }

        fun renderGoals() {
            val avg = if (goalItems.isEmpty()) 0 else goalItems.sumOf { it.progress } / goalItems.size
            overallTv.text = "${getString(DesignR.string.lab_goals_title)}: $avg%"
            goalsContainer.removeAllViews()
            goalItems.forEachIndexed { idx, goal ->
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundResource(DesignR.drawable.bg_glass_card)
                    setPadding(dp(14))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { bottomMargin = dp(10) }
                }

                val topRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val pctTv = TextView(this).apply {
                    text = "${goal.title} — ${goal.progress}%"
                    textSize = 14f
                    paint.isFakeBoldText = true
                    setTextColor(attrColor(DesignR.attr.palTextPrimary))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                val stepBtn = TextView(this).apply {
                    text = "+10%"
                    gravity = Gravity.CENTER
                    textSize = 12f
                    paint.isFakeBoldText = true
                    setTextColor(attrColor(DesignR.attr.palAccent))
                    setBackgroundResource(DesignR.drawable.bg_pill_selected)
                    setPadding(dp(10), dp(5), dp(10), dp(5))
                    setOnClickListener {
                        val nextPct = (goal.progress + 10).coerceAtMost(100)
                        goalItems[idx] = goal.copy(progress = nextPct)
                        renderGoals()
                    }
                }
                val delBtn = TextView(this).apply {
                    text = "✕"
                    textSize = 14f
                    setPadding(dp(10), dp(4), dp(4), dp(4))
                    setTextColor(attrColor(DesignR.attr.palTextTertiary))
                    setOnClickListener {
                        goalItems.removeAt(idx)
                        renderGoals()
                    }
                }
                topRow.addView(pctTv)
                topRow.addView(stepBtn)
                topRow.addView(delBtn)

                val seek = SeekBar(this).apply {
                    max = 100
                    progress = goal.progress
                    setOnSeekBarChangeListener(
                        object : SeekBar.OnSeekBarChangeListener {
                            override fun onProgressChanged(seekBar: SeekBar?, p: Int, fromUser: Boolean) {
                                if (!fromUser) return
                                goalItems[idx] = goal.copy(progress = p)
                                pctTv.text = "${goal.title} — $p%"
                                val newAvg = if (goalItems.isEmpty()) 0 else goalItems.sumOf { it.progress } / goalItems.size
                                overallTv.text = "${getString(DesignR.string.lab_goals_title)}: $newAvg%"
                            }
                            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
                        },
                    )
                }
                card.addView(topRow)
                card.addView(seek)
                goalsContainer.addView(card)
            }
        }

        val addGoalBtn = TextView(this).apply {
            text = "+"
            gravity = Gravity.CENTER
            textSize = 20f
            paint.isFakeBoldText = true
            setTextColor(Color.WHITE)
            setBackgroundResource(DesignR.drawable.bg_accent_pill_button)
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(42)).apply { marginStart = dp(8) }
            setOnClickListener {
                val txt = etNewGoal.text?.toString()?.trim().orEmpty()
                if (txt.isNotEmpty()) {
                    goalItems.add(GoalItem(System.nanoTime(), txt, 0))
                    etNewGoal.text?.clear()
                    renderGoals()
                }
            }
        }
        inputRow.addView(etNewGoal)
        inputRow.addView(addGoalBtn)

        root.addView(overallTv)
        root.addView(inputRow)
        root.addView(goalsContainer)
        renderGoals()
        scroll.addView(root)
        return scroll
    }

    // 7. Interactive Swiper Gallery
    private fun buildSwiperScreen(): View {
        val slides = listOf(
            Triple("Liquid Glass Material", "Translucent multi-layer glass surfaces with 0.75dp crisp borders", 0xFFE8423F.toInt()),
            Triple("7 Holiday Skins", "Spring Festival, Christmas, Halloween, Mid-Autumn, Qixi, Duanwu", 0xFF1F7A4C.toInt()),
            Triple("SSRF-Guarded Reader", "7-gate IP/DNS/redirect validation + Jsoup AST sanitizer", 0xFF2563EB.toInt()),
            Triple("Spring Physics Shell", "DynamicAnimation SpringForce sliding capsule indicator", 0xFF9333EA.toInt()),
        )
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
        }
        val indicatorTv = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 13f
            setTextColor(attrColor(DesignR.attr.palTextSecondary))
            setPadding(0, dp(12), 0, 0)
        }
        val pager = ViewPager2(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(220))
            adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                    val box = LinearLayout(parent.context).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.BOTTOM
                        setPadding(dp(22))
                        layoutParams = RecyclerView.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                    }
                    return object : RecyclerView.ViewHolder(box) {}
                }

                override fun getItemCount(): Int = slides.size

                override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                    val (title, subtitle, color) = slides[position]
                    val box = holder.itemView as LinearLayout
                    box.removeAllViews()
                    box.background = GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        intArrayOf(color, 0xFF111827.toInt()),
                    ).apply { cornerRadius = dp(20).toFloat() }
                    box.addView(
                        TextView(box.context).apply {
                            text = title
                            textSize = 20f
                            paint.isFakeBoldText = true
                            setTextColor(Color.WHITE)
                        },
                    )
                    box.addView(
                        TextView(box.context).apply {
                            text = subtitle
                            textSize = 13f
                            setTextColor(0xDDFFFFFF.toInt())
                            setPadding(0, dp(6), 0, 0)
                        },
                    )
                }
            }
            registerOnPageChangeCallback(
                object : ViewPager2.OnPageChangeCallback() {
                    override fun onPageSelected(position: Int) {
                        indicatorTv.text = "${position + 1} / ${slides.size}"
                    }
                },
            )
        }
        indicatorTv.text = "1 / ${slides.size}"
        wrapper.addView(pager)
        wrapper.addView(indicatorTv)
        return wrapper
    }

    // 8. Navigation Stack Push / Pop / Replace / Clear Simulator
    private fun buildNavDemoScreen(): View {
        val stack = mutableListOf("RootPage(Home)")
        var seq = 1
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(24))
        }
        val stackContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(DesignR.drawable.bg_glass_card_lg)
            setPadding(dp(16))
        }

        fun renderStack() {
            stackContainer.removeAllViews()
            stack.asReversed().forEachIndexed { idx, entry ->
                val isTop = idx == 0
                stackContainer.addView(
                    TextView(this).apply {
                        text = if (isTop) "● TOP  $entry" else "  ↑    $entry"
                        textSize = 13.5f
                        typeface = Typeface.MONOSPACE
                        paint.isFakeBoldText = isTop
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                        setBackgroundResource(
                            if (isTop) DesignR.drawable.bg_pill_selected else 0,
                        )
                        setTextColor(
                            attrColor(if (isTop) DesignR.attr.palAccent else DesignR.attr.palTextSecondary),
                        )
                    },
                )
            }
        }

        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(12) }
        }
        listOf(
            "Push" to {
                stack.add("DetailPage#${seq++}")
                renderStack()
            },
            "Pop" to {
                if (stack.size > 1) stack.removeAt(stack.lastIndex)
                renderStack()
            },
            "Replace" to {
                stack[stack.lastIndex] = "ReplacedPage#${seq++}"
                renderStack()
            },
            "Reset" to {
                stack.clear()
                stack.add("RootPage(Home)")
                renderStack()
            },
        ).forEachIndexed { idx, (label, fn) ->
            actionsRow.addView(
                TextView(this).apply {
                    text = label
                    gravity = Gravity.CENTER
                    textSize = 13f
                    paint.isFakeBoldText = true
                    setBackgroundResource(
                        if (idx == 0) DesignR.drawable.bg_accent_pill_button else DesignR.drawable.bg_pill_unselected,
                    )
                    setTextColor(
                        if (idx == 0) Color.WHITE else attrColor(DesignR.attr.palTextPrimary),
                    )
                    layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                        if (idx > 0) marginStart = dp(6)
                    }
                    setOnClickListener { fn() }
                },
            )
        }

        wrapper.addView(actionsRow)
        wrapper.addView(stackContainer)
        renderStack()
        return wrapper
    }

    // 9. Network Diagnostics (httpbin GET / POST)
    private fun buildNetTestScreen(): View {
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(24))
        }
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val progress = ProgressBar(this).apply {
            visibility = View.GONE
        }
        val outputTv = TextView(this).apply {
            text = "Tap GET or POST to inspect latency, status code, and JSON echo payload."
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setTextIsSelectable(true)
            setBackgroundResource(DesignR.drawable.bg_glass_card_lg)
            setPadding(dp(14))
            setTextColor(attrColor(DesignR.attr.palTextPrimary))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) }
        }

        fun runProbe(mode: Int) {
            progress.visibility = View.VISIBLE
            lifecycleScope.launch {
                when (mode) {
                    0 -> {
                        val res = netTestRepository.runGetRaw()
                        progress.visibility = View.GONE
                        outputTv.text = when (res) {
                            is AppResult.Success -> {
                                val d = res.data
                                "Mode:    GET /get (Raw)\nHTTP:    ${d.status}\nLatency: ${d.costMs} ms\n\n${d.body}"
                            }
                            is AppResult.Error -> {
                                "Request failed:\n${res.error.toFriendlyMessage(this@LabActivity)}\n\n(${res.error.message})"
                            }
                        }
                    }
                    1 -> {
                        val res = netTestRepository.runGetTyped()
                        progress.visibility = View.GONE
                        outputTv.text = when (res) {
                            is AppResult.Success -> {
                                val d = res.data
                                "Mode:   GET /get (Typed)\nURL:    ${d.url}\nOrigin: ${d.origin}"
                            }
                            is AppResult.Error -> {
                                "Request failed:\n${res.error.toFriendlyMessage(this@LabActivity)}\n\n(${res.error.message})"
                            }
                        }
                    }
                    else -> {
                        val res = netTestRepository.runPostJson(
                            name = "PlayHM-Android",
                            framework = "Kotlin + Hilt + OkHttp",
                        )
                        progress.visibility = View.GONE
                        outputTv.text = when (res) {
                            is AppResult.Success -> {
                                val d = res.data
                                "Mode:    POST /post (JSON)\nHTTP:    ${d.status}\nLatency: ${d.costMs} ms\n\n${d.body}"
                            }
                            is AppResult.Error -> {
                                "Request failed:\n${res.error.toFriendlyMessage(this@LabActivity)}\n\n(${res.error.message})"
                            }
                        }
                    }
                }
            }
        }

        val btnGet = TextView(this).apply {
            text = "GET Raw"
            gravity = Gravity.CENTER
            textSize = 13f
            paint.isFakeBoldText = true
            setTextColor(Color.WHITE)
            setBackgroundResource(DesignR.drawable.bg_accent_pill_button)
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(4) }
            setOnClickListener { runProbe(mode = 0) }
        }
        val btnTyped = TextView(this).apply {
            text = "GET Typed"
            gravity = Gravity.CENTER
            textSize = 13f
            paint.isFakeBoldText = true
            setTextColor(attrColor(DesignR.attr.palAccent))
            setBackgroundResource(DesignR.drawable.bg_pill_selected)
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            }
            setOnClickListener { runProbe(mode = 1) }
        }
        val btnPost = TextView(this).apply {
            text = "POST JSON"
            gravity = Gravity.CENTER
            textSize = 13f
            paint.isFakeBoldText = true
            setTextColor(attrColor(DesignR.attr.palAccent))
            setBackgroundResource(DesignR.drawable.bg_pill_selected)
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginStart = dp(4) }
            setOnClickListener { runProbe(mode = 2) }
        }
        btnRow.addView(btnGet)
        btnRow.addView(btnTyped)
        btnRow.addView(btnPost)
        root.addView(btnRow)
        root.addView(progress)
        root.addView(outputTv)
        scroll.addView(root)
        return scroll
    }

    /**
     * 拖拽落位：把新顺序写入 DataStore（下次进入实验室按此顺序渲染）。
     *
     * 同时更新内存中的 [storedLabOrder]，保证同一次会话内返回索引页时顺序一致。
     */
    private fun onLabOrderChanged(order: List<LabTool>) {
        val encoded = LabToolOrdering.encode(order)
        if (encoded == storedLabOrder) return
        storedLabOrder = encoded
        labToolAdapter?.isCustomOrder = encoded.isNotEmpty()
        lifecycleScope.launch {
            settingsRepository.setLabToolOrder(encoded)
        }
        // 顺序已由拖拽落位动画呈现，这里只做一次轻微的“保存成功”提示。
        if (!reorderHintShown) {
            reorderHintShown = true
            Toast.makeText(this, DesignR.string.lab_reorder_saved, Toast.LENGTH_SHORT).show()
        }
    }

    /** 拖拽开始 / 结束时收起或展开索引页的滚动，避免拖到边缘时页面自己乱滚。 */
    private fun onLabDragStateChanged(dragging: Boolean) {
        // 拖到列表边缘时由 RecyclerView 自己滚动；期间禁止外层 ScrollView 抢占触摸，
        // 否则卡片会被“抢走”导致拖拽中断。
        val scroll = binding.containerLabScreen.findViewById<ScrollView>(R.id.layoutLabIndexScroll)
        scroll?.requestDisallowInterceptTouchEvent(dragging)
    }

    private fun attrColor(attrRes: Int): Int =
        PlayHmThemeManager.resolveAttrColor(this, attrRes)

    companion object {
        const val EXTRA_INITIAL_TOOL = "extra_initial_tool"
        private const val KEY_ACTIVE_TOOL = "key_active_tool"

        /**
         * 行情入口 hook，由 `:app` 的 `PlayHmApplication` 赋值：
         * `LabActivity.marketEntryOpener = { ctx -> ctx.startActivity(MarketHubActivity.createIntent(ctx)) }`
         */
        @Volatile
        var marketEntryOpener: ((Context) -> Unit)? = null

        fun createIntent(context: Context, initialTool: LabTool? = null): Intent =
            Intent(context, LabActivity::class.java).apply {
                initialTool?.let { putExtra(EXTRA_INITIAL_TOOL, it.name) }
            }
    }
}
