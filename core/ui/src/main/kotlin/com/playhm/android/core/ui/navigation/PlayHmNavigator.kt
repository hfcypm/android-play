package com.playhm.android.core.ui.navigation

import android.content.Context
import android.content.ContextWrapper

/**
 * Cross-module navigation contract implemented by the host Activity so feature modules
 * stay completely decoupled from `:app` and from each other.
 */
interface PlayHmNavigator {
    fun openArticleDetail(url: String, title: String)
    fun openTreeDetail(chapterId: Long, chapterName: String)
    fun openLogin()
    fun openRegister()
    fun openLabIndex()

    /**
     * Captures the current window frame as an overlay in the host Activity before an explicit
     * configuration/theme/skin change (`setDefaultNightMode`, `recreate`) so the transition
     * crossfades smoothly with zero black/white flash or scroll jump.
     */
    fun performSmoothAppearanceChange(action: () -> Unit) {
        action()
    }

    /**
     * Switches UI language in-place inside the live Activity window (`configChanges="locale|layoutDirection"`)
     * without destroying or recreating the OS Window/Surface, eliminating any black-screen flash.
     */
    fun applyLanguageInPlace(mode: com.playhm.android.core.model.LanguageMode) = Unit
}

tailrec fun Context.findNavigator(): PlayHmNavigator? = when (this) {
    is PlayHmNavigator -> this
    is ContextWrapper -> baseContext?.findNavigator()
    else -> null
}
