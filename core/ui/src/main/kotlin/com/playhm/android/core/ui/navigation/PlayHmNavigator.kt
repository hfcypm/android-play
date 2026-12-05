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
}

tailrec fun Context.findNavigator(): PlayHmNavigator? = when (this) {
    is PlayHmNavigator -> this
    is ContextWrapper -> baseContext?.findNavigator()
    else -> null
}
