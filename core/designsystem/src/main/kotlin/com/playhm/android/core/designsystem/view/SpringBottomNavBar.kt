package com.playhm.android.core.designsystem.view

import android.content.Context
import android.util.AttributeSet
import com.playhm.android.core.designsystem.R
import com.playhm.android.core.model.MainTab

/**
 * PlayHM root bottom navigation bar powered by the reusable iOS 26+ [LiquidGlassTabBar] engine:
 * - Real-time backdrop refraction & dynamic underlying luminance/chroma adaptation
 * - Dual-anchor jelly spring droplet morphing + interactive touch-drag scrubbing
 * - Curved convex lens specular bevel & ambient touch light pool
 * - Scroll-driven fluid shrink / expand capsule morphing
 */
class SpringBottomNavBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LiquidGlassTabBar<MainTab>(context, attrs, defStyleAttr) {

    private var onTabSelectedListener: ((MainTab) -> Unit)? = null

    init {
        setItems(
            newItems = listOf(
                Item(MainTab.HOME, R.drawable.ic_tab_article, labelRes = R.string.tab_home),
                Item(MainTab.PROJECT, R.drawable.ic_tab_project, labelRes = R.string.tab_project),
                Item(MainTab.OFFICIAL, R.drawable.ic_tab_account, labelRes = R.string.tab_official),
                Item(MainTab.SYSTEM, R.drawable.ic_tab_system, labelRes = R.string.tab_system),
                Item(MainTab.MINE, R.drawable.ic_tab_mine, labelRes = R.string.tab_mine),
            ),
            selectedKey = MainTab.HOME,
        )
        setOnItemSelectedListener { item ->
            onTabSelectedListener?.invoke(item.key)
        }
    }

    fun setOnTabSelectedListener(listener: (MainTab) -> Unit) {
        onTabSelectedListener = listener
    }

    fun selectTab(tab: MainTab, animate: Boolean = true, dispatch: Boolean = false) {
        selectKey(tab, animate = animate, dispatch = dispatch)
    }
}
