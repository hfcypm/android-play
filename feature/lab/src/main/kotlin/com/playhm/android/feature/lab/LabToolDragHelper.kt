package com.playhm.android.feature.lab

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs

/**
 * 实验室列表的「长按拖拽排序 + 上下带动画」触碰辅助器。
 *
 * - **长按**任意卡片进入拖拽（`isLongPressDragEnabled`）；
 * - 只有↑↓两个方向可移动，拖到列表上 / 下边缘时由 `ItemTouchHelper` 原生自动滚动，
 *   所以卡片很多时也能一路从上拖到下；
 * - 拖拽中的卡片放大、浮起、随手指轻微倾斜；上下相邻的两张卡片轻微缩小，
 *   松手后通过默认 `ItemAnimator` 平滑归位（这就是“上下带动画”）；
 * - 落位后只在顺序**真的变化**时回调 [onOrderChanged]，避免每次长按都写一次本地库。
 */
class LabToolDragHelper(
    recyclerView: RecyclerView,
    private val onDragStateChanged: (dragging: Boolean) -> Unit = {},
    private val onOrderChanged: (List<LabTool>) -> Unit,
) : ItemTouchHelper.SimpleCallback(0, 0) {

    private val hostRecycler = recyclerView
    private val touchHelper = ItemTouchHelper(this)

    /** 拖拽开始瞬间的顺序快照，用于判断是否真的发生了位移。 */
    private var orderBeforeDrag: List<LabTool> = emptyList()

    init {
        touchHelper.attachToRecyclerView(recyclerView)
    }

    override fun isLongPressDragEnabled(): Boolean = true

    override fun isItemViewSwipeEnabled(): Boolean = false

    override fun getMovementFlags(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder): Int =
        makeMovementFlags(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0)

    override fun canDropOver(
        recyclerView: RecyclerView,
        current: RecyclerView.ViewHolder,
        target: RecyclerView.ViewHolder,
    ): Boolean = current.itemViewType == target.itemViewType

    override fun onMove(
        recyclerView: RecyclerView,
        viewHolder: RecyclerView.ViewHolder,
        target: RecyclerView.ViewHolder,
    ): Boolean {
        val from = viewHolder.bindingAdapterPosition
        val to = target.bindingAdapterPosition
        if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) return false
        val adapter = recyclerView.adapter as? LabToolReorderAdapter ?: return false
        adapter.moveItem(from, to)
        return true
    }

    override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

    override fun onChildDraw(
        c: Canvas,
        recyclerView: RecyclerView,
        viewHolder: RecyclerView.ViewHolder,
        dX: Float,
        dY: Float,
        actionState: Int,
        isCurrentlyActive: Boolean,
    ) {
        val item = viewHolder.itemView
        if (isCurrentlyActive) {
            // 跟随手指的轻微倾斜，营造“卡片被捏起来”的手感。
            val tilt = (dY / item.height.coerceAtLeast(1)).coerceIn(-1f, 1f) * MAX_TILT
            item.rotation = tilt
            chipNeighbours(recyclerView, viewHolder)
        } else {
            item.rotation = 0f
        }
        super.onChildDraw(c, recyclerView, viewHolder, dX, dY, actionState, isCurrentlyActive)
    }

    override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
        super.onSelectedChanged(viewHolder, actionState)
        if (actionState == ItemTouchHelper.ACTION_STATE_DRAG && viewHolder != null) {
            orderBeforeDrag = (hostRecycler.adapter as? LabToolReorderAdapter)
                ?.currentOrder()
                .orEmpty()
            viewHolder.itemView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            animateLift(viewHolder.itemView, up = true)
            onDragStateChanged(true)
        }
    }

    override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
        super.clearView(recyclerView, viewHolder)
        animateLift(viewHolder.itemView, up = false) {
            recyclerView.animate().translationZ(0f).setDuration(0L).start()
        }
        val after = (hostRecycler.adapter as? LabToolReorderAdapter)?.currentOrder().orEmpty()
        onDragStateChanged(false)
        if (after.isNotEmpty() && after != orderBeforeDrag) {
            onOrderChanged(after)
        }
        orderBeforeDrag = emptyList()
    }

    /** 卡片抬起 / 落下的补间，避免 `clearView` 时缩放瞬间归零造成“跳一下”。 */
    private fun animateLift(view: View, up: Boolean, onEnd: (() -> Unit)? = null) {
        val fromScale = if (up) 1f else DRAG_SCALE
        val toScale = if (up) DRAG_SCALE else 1f
        val density = view.resources.displayMetrics.density
        val fromZ = if (up) 0f else DRAG_ELEVATION_DP * density
        val toZ = if (up) DRAG_ELEVATION_DP * density else 0f
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (up) 130L else 190L
            addUpdateListener { animator ->
                val fraction = animator.animatedValue as Float
                val scale = fromScale + (toScale - fromScale) * fraction
                view.scaleX = scale
                view.scaleY = scale
                view.translationZ = fromZ + (toZ - fromZ) * fraction
                view.rotation *= (1f - fraction)
                view.alpha = if (up) 0.98f else 0.98f + 0.02f * fraction
            }
            addListener(
                object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (!up) {
                            view.scaleX = 1f
                            view.scaleY = 1f
                            view.translationZ = 0f
                            view.rotation = 0f
                            view.alpha = 1f
                        }
                        onEnd?.invoke()
                    }
                },
            )
            start()
        }
    }

    /** 拖拽卡片上下相邻的卡片轻微缩小，强化“上下带动画”的视觉反馈。 */
    private fun chipNeighbours(recyclerView: RecyclerView, dragging: RecyclerView.ViewHolder) {
        val draggingPos = dragging.bindingAdapterPosition
        if (draggingPos == RecyclerView.NO_POSITION) return
        for (i in 0 until recyclerView.childCount) {
            val child = recyclerView.getChildAt(i)
            val holder = recyclerView.getChildViewHolder(child)
            if (holder === dragging) continue
            val pos = holder.bindingAdapterPosition
            if (pos == RecyclerView.NO_POSITION) continue
            val target = if (abs(pos - draggingPos) <= NEIGHBOUR_RANGE) NEIGHBOUR_SCALE else 1f
            if (abs(child.scaleX - target) > 0.001f) {
                child.animate().scaleX(target).scaleY(target).setDuration(130L).start()
            }
        }
    }

    private companion object {
        const val DRAG_SCALE = 1.045f
        const val NEIGHBOUR_SCALE = 0.972f
        const val NEIGHBOUR_RANGE = 2
        const val MAX_TILT = 2.2f
        const val DRAG_ELEVATION_DP = 14f
    }
}
