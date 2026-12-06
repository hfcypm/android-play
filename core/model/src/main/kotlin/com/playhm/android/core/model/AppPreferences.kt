package com.playhm.android.core.model

/**
 * User preferences: Theme, Language, and Holiday Skin
 * (1:1 parity with `next-play-hm/src/i18n/config.ts`, `next-themes`, and `src/lib/config/skins.ts`).
 */

enum class ThemeMode(val storageValue: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark"),
    ;

    companion object {
        fun fromStorage(value: String?): ThemeMode =
            entries.firstOrNull { it.storageValue == value } ?: SYSTEM
    }
}

enum class LanguageMode(val storageValue: String, val languageTag: String) {
    SYSTEM("system", ""),
    ZH("zh", "zh-CN"),
    EN("en", "en-US"),
    ;

    companion object {
        fun fromStorage(value: String?): LanguageMode =
            entries.firstOrNull { it.storageValue == value } ?: SYSTEM
    }
}

enum class AppSkin(
    val id: String,
    val labelKey: String,
    val descKey: String,
) {
    NONE("none", "none", "noneDesc"),
    SPRING_FESTIVAL("spring-festival", "springFestival", "springFestivalDesc"),
    CHRISTMAS("christmas", "christmas", "christmasDesc"),
    HALLOWEEN("halloween", "halloween", "halloweenDesc"),
    MID_AUTUMN("mid-autumn", "midAutumn", "midAutumnDesc"),
    QIXI("qixi", "qixi", "qixiDesc"),
    DUANWU("duanwu", "duanwu", "duanwuDesc"),
    ;

    companion object {
        val DEFAULT: AppSkin = NONE

        fun resolve(value: String?): AppSkin =
            entries.firstOrNull { it.id == value } ?: DEFAULT
    }
}

enum class ReaderFontRatio(val ratio: Int) {
    SMALL(90),
    MEDIUM(100),
    LARGE(120),
    ;

    companion object {
        fun fromRatio(value: Int): ReaderFontRatio =
            entries.firstOrNull { it.ratio == value } ?: MEDIUM
    }
}

/**
 * 行情涨跌配色（评审决策 ⑤：**默认红涨绿跌**，设置里可切换成绿涨红跌）。
 *
 * 注意：切换只影响颜色，**箭头与符号永远保留**（色觉障碍/黑白截图也能读出方向）。
 */
enum class QuoteColorScheme(val storageValue: String) {
    RED_UP("red_up"),
    GREEN_UP("green_up"),
    ;

    companion object {
        val DEFAULT: QuoteColorScheme = RED_UP

        fun fromStorage(value: String?): QuoteColorScheme =
            entries.firstOrNull { it.storageValue == value } ?: DEFAULT
    }
}

data class UserSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val languageMode: LanguageMode = LanguageMode.SYSTEM,
    val skin: AppSkin = AppSkin.DEFAULT,
    val readerFontRatio: ReaderFontRatio = ReaderFontRatio.MEDIUM,
    val quoteColorScheme: QuoteColorScheme = QuoteColorScheme.DEFAULT,
    /**
     * 实验室列表的持久化拖拽顺序（元素为 `LabTool` 的枚举名，如 `TODO`）。
     *
     * 为空表示“用户从未拖拽过”，调用方应回退到枚举声明顺序；
     * 新增 / 下线工具时旧顺序依旧可用，见 `LabToolOrdering`。
     */
    val labToolOrder: List<String> = emptyList(),
)
