package com.playhm.android.feature.lab

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.setPadding
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.playhm.android.core.designsystem.R as DesignR
import com.playhm.android.core.designsystem.theme.PlayHmThemeManager
import com.playhm.android.core.ui.ext.dp

/**
 * 实验室列表的卡片适配器。
 *
 * 每个实验室工具渲染为一张与设计系统一致的玻璃卡片（徽标 + 标题 + 描述 + `›`），
 * 另外在最右侧加了一枚拖拽手柄 `⋮⋮` 提示可长按排序；卡片本身**整块可长按拖动**。
 *
 * 为什么用 RecyclerView 而不是原来的 `ScrollView + LinearLayout`：
 * 只有 RecyclerView 才能让 `ItemTouchHelper` 提供顺滑的“上下带动画”让位效果，
 * 并让拖拽顺序与稳定 id（[LabTool] 的序号）绑定，避免列表重绑定时错位。
 */
class LabToolReorderAdapter(
    private val context: Context,
    tools: List<LabTool>,
    private val onToolClick: (LabTool) -> Unit,
) : RecyclerView.Adapter<LabToolReorderAdapter.ToolViewHolder>() {

    private val items = tools.toMutableList()
    private val accent = PlayHmThemeManager.resolveAttrColor(context, DesignR.attr.palAccent)
    private val textPrimary = PlayHmThemeManager.resolveAttrColor(context, DesignR.attr.palTextPrimary)
    private val textSecondary = PlayHmThemeManager.resolveAttrColor(context, DesignR.attr.palTextSecondary)
    private val textTertiary = PlayHmThemeManager.resolveAttrColor(context, DesignR.attr.palTextTertiary)

    init {
        setHasStableIds(true)
    }

    override fun getItemId(position: Int): Long = items[position].ordinal.toLong()

    override fun getItemCount(): Int = items.size

    /** 当前展示顺序（拖拽过程中实时变化）。 */
    fun currentOrder(): List<LabTool> = items.toList()

    /** 供 `ItemTouchHelper` 调用的位置交换：负责真正的 `notifyItemMoved` 让位动画。 */
    fun moveItem(from: Int, to: Int) {
        if (from == to) return
        if (from !in items.indices || to !in items.indices) return
        val moved = items.removeAt(from)
        items.add(to, moved)
        notifyItemMoved(from, to)
    }

    fun submitTools(next: List<LabTool>) {
        val old = items.toList()
        if (old == next) return
        val diff = DiffUtil.calculateDiff(
            object : DiffUtil.Callback() {
                override fun getOldListSize(): Int = old.size
                override fun getNewListSize(): Int = next.size
                override fun areItemsTheSame(oldPos: Int, newPos: Int): Boolean = old[oldPos] == next[newPos]
                override fun areContentsTheSame(oldPos: Int, newPos: Int): Boolean = old[oldPos] == next[newPos]
            },
        )
        items.clear()
        items.addAll(next)
        diff.dispatchUpdatesTo(this)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ToolViewHolder {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(DesignR.drawable.bg_glass_card)
            setPadding(context.dp(14))
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = context.dp(10) }
            isClickable = true
            isFocusable = true
            // 关键：长按不再被卡片自己的点击消费掉，交给 ItemTouchHelper 拖动。
            isLongClickable = true
        }
        return ToolViewHolder(card)
    }

    override fun onBindViewHolder(holder: ToolViewHolder, position: Int) {
        val tool = items[position]
        // 只有用户自定义过顺序时，才在第一位标「置顶」，让人一眼看出“这是我自己排的”。
        holder.bind(tool, showPinnedBadge = position == 0 && isCustomOrder)
    }

    /** 当前顺序是否来自用户的拖拽（未自定义时第 1 位不需要「置顶」标记）。 */
    var isCustomOrder: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (items.isNotEmpty()) {
                notifyItemChanged(0)
            }
        }

    inner class ToolViewHolder(itemView: LinearLayout) : RecyclerView.ViewHolder(itemView) {

        private val badge = TextView(context).apply {
            gravity = Gravity.CENTER
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setBackgroundResource(DesignR.drawable.bg_accent_pill_button)
            layoutParams = LinearLayout.LayoutParams(context.dp(44), context.dp(44))
        }
        private val title = TextView(context).apply {
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textPrimary)
        }
        private val desc = TextView(context).apply {
            textSize = 12f
            setTextColor(textSecondary)
        }
        private val pin = TextView(context).apply {
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accent)
            setPadding(context.dp(7), context.dp(2), context.dp(7), context.dp(2))
            visibility = View.GONE
        }
        private val chevron = TextView(context).apply {
            text = "›"
            textSize = 20f
            setTextColor(textTertiary)
        }
        private val dragHandle = ImageView(context).apply {
            setImageResource(DesignR.drawable.ic_drag_handle)
            imageTintList = android.content.res.ColorStateList.valueOf(textTertiary)
            scaleType = ImageView.ScaleType.CENTER
            alpha = 0.85f
            layoutParams = LinearLayout.LayoutParams(context.dp(20), context.dp(30)).apply {
                marginStart = context.dp(2)
            }
            contentDescription = context.getString(DesignR.string.lab_reorder_handle_desc)
        }

        init {
            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = context.dp(14)
                }
            }
            textCol.addView(title)
            textCol.addView(desc)
            itemView.addView(badge)
            itemView.addView(textCol)
            itemView.addView(pin)
            itemView.addView(chevron)
            itemView.addView(dragHandle)
        }

        fun bind(tool: LabTool, showPinnedBadge: Boolean) {
            badge.text = tool.badge
            title.text = context.getString(tool.titleRes)
            desc.text = context.getString(tool.descRes)
            if (showPinnedBadge) {
                pin.text = context.getString(DesignR.string.lab_reorder_pinned)
                pin.visibility = View.VISIBLE
                pin.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = context.dp(999).toFloat()
                    setColor(PlayHmThemeManager.resolveAttrColor(context, DesignR.attr.palPill))
                    setStroke(context.dp(1), accent)
                }
            } else {
                pin.visibility = View.GONE
            }
            itemView.setOnClickListener {
                val position = bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) {
                    onToolClick(items[position])
                }
            }
        }
    }
}
