package com.playhm.android.core.ui.navigation

import android.content.Context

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

fun Context.findNavigator(): PlayHmNavigator? = this as? PlayHmNavigator
