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

data class UserSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val languageMode: LanguageMode = LanguageMode.SYSTEM,
    val skin: AppSkin = AppSkin.DEFAULT,
    val readerFontRatio: ReaderFontRatio = ReaderFontRatio.MEDIUM,
)
