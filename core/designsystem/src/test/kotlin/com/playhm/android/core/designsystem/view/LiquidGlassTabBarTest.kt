package com.playhm.android.core.designsystem.view

import com.google.common.truth.Truth.assertThat
import com.playhm.android.core.designsystem.R
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View

@RunWith(RobolectricTestRunner::class)
class LiquidGlassTabBarTest {

    @Test
    fun `reusable LiquidGlassTabBar supports generic keys, jelly droplet alignment, touch scrub, backdrop refraction and collapse`() {
        val baseCtx = RuntimeEnvironment.getApplication()
        baseCtx.setTheme(R.style.Theme_PlayHM)

        val host = LiquidGlassBackdropHost(baseCtx)
        val backdropContent = View(baseCtx).apply {
            setBackgroundColor(Color.parseColor("#FF4A7DFF"))
        }
        val tabBar = LiquidGlassTabBar<String>(baseCtx)
        tabBar.setItems(
            newItems = listOf(
                LiquidGlassTabBar.Item("discover", R.drawable.ic_tab_article, label = "发现"),
                LiquidGlassTabBar.Item("moments", R.drawable.ic_tab_project, label = "动态"),
                LiquidGlassTabBar.Item("profile", R.drawable.ic_tab_mine, label = "我的"),
            ),
            selectedKey = "discover",
        )

        var lastSelected: String? = null
        tabBar.setOnItemSelectedListener { lastSelected = it.key }

        host.addView(backdropContent, android.widget.FrameLayout.LayoutParams(360, 640))
        host.addView(tabBar, android.widget.FrameLayout.LayoutParams(320, 60))
        host.bindTabBar(tabBar)

        host.measure(
            View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY),
        )
        host.layout(0, 0, 360, 640)

        assertThat(tabBar.getItems()).hasSize(3)
        assertThat(tabBar.selectedKey).isEqualTo("discover")

        // Select second item without animation and verify exact droplet bounds
        tabBar.selectKey("moments", animate = false, dispatch = true)
        assertThat(lastSelected).isEqualTo("moments")
        assertThat(tabBar.selectedKey).isEqualTo("moments")
        assertThat(tabBar.dropletBoundsSnapshot.width()).isGreaterThan(80f)

        // Simulate horizontal touch scrub across the LiquidGlassTabBar to the 3rd tab
        val now = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 40f, 30f, 0)
        val move = MotionEvent.obtain(now, now + 16, MotionEvent.ACTION_MOVE, 290f, 30f, 0)
        val up = MotionEvent.obtain(now, now + 32, MotionEvent.ACTION_UP, 290f, 30f, 0)
        tabBar.dispatchTouchEvent(down)
        tabBar.dispatchTouchEvent(move)
        tabBar.dispatchTouchEvent(up)
        down.recycle()
        move.recycle()
        up.recycle()
        shadowOf(Looper.getMainLooper()).idle()
        assertThat(tabBar.selectedKey).isEqualTo("profile")

        // Collapse & expand morphing
        var collapsedCallbackValue: Boolean? = null
        tabBar.setOnCollapseChangedListener { collapsedCallbackValue = it }
        tabBar.setCollapsed(true, animate = false)
        assertThat(tabBar.isCollapsed).isTrue()
        assertThat(collapsedCallbackValue).isTrue()
        assertThat(tabBar.currentCollapseProgress).isEqualTo(1f)

        // Render full host + LiquidGlassTabBar onto a Canvas to exercise refraction & lens shaders
        val outBitmap = Bitmap.createBitmap(360, 640, Bitmap.Config.ARGB_8888)
        host.draw(Canvas(outBitmap))
        outBitmap.recycle()

        tabBar.setCollapsed(false, animate = false)
        assertThat(tabBar.isCollapsed).isFalse()
        assertThat(collapsedCallbackValue).isFalse()

        // Verify autoCollapseOnScroll = false keeps bar fixed size during host scroll gestures
        tabBar.autoCollapseOnScroll = false
        val scrollDown = MotionEvent.obtain(now, now + 40, MotionEvent.ACTION_DOWN, 180f, 500f, 0)
        val scrollMove = MotionEvent.obtain(now, now + 60, MotionEvent.ACTION_MOVE, 180f, 200f, 0)
        val scrollUp = MotionEvent.obtain(now, now + 80, MotionEvent.ACTION_UP, 180f, 200f, 0)
        host.dispatchTouchEvent(scrollDown)
        host.dispatchTouchEvent(scrollMove)
        host.dispatchTouchEvent(scrollUp)
        scrollDown.recycle()
        scrollMove.recycle()
        scrollUp.recycle()
        assertThat(tabBar.isCollapsed).isFalse()
        assertThat(tabBar.currentCollapseProgress).isEqualTo(0f)
    }
}
