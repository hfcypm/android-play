package com.playhm.android.core.model

/**
 * Config-driven main navigation tabs
 * (1:1 parity with `next-play-hm/src/lib/config/tabs.ts` & HarmonyOS `play_tabs.json`).
 */
enum class MainTab(
    val index: Int,
    val pageKey: String,
    val route: String,
) {
    HOME(0, "home", "/"),
    PROJECT(1, "project", "/project"),
    OFFICIAL(2, "official", "/official"),
    SYSTEM(3, "system", "/system"),
    MINE(4, "mine", "/mine"),
    ;

    companion object {
        val TABS_CONFIG: List<MainTab> = entries
    }
}
