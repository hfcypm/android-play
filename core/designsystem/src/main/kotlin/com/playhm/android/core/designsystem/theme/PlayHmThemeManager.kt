package com.playhm.android.core.designsystem.theme

import android.content.Context
import android.content.res.Configuration
import android.util.TypedValue
import androidx.annotation.AttrRes
import androidx.annotation.ColorInt
import androidx.annotation.StyleRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.playhm.android.core.designsystem.R
import com.playhm.android.core.model.AppSkin
import com.playhm.android.core.model.LanguageMode
import com.playhm.android.core.model.ThemeMode

/**
 * Resolves PlayHM semantic attributes, holiday skin theme overlays, DayNight mode,
 * and per-app locales (`AppCompatDelegate.setApplicationLocales`).
 */
object PlayHmThemeManager {

    @StyleRes
    fun skinOverlayResId(skin: AppSkin): Int = when (skin) {
        AppSkin.NONE -> R.style.ThemeOverlay_PlayHM_Skin_None
        AppSkin.SPRING_FESTIVAL -> R.style.ThemeOverlay_PlayHM_Skin_SpringFestival
        AppSkin.CHRISTMAS -> R.style.ThemeOverlay_PlayHM_Skin_Christmas
        AppSkin.HALLOWEEN -> R.style.ThemeOverlay_PlayHM_Skin_Halloween
        AppSkin.MID_AUTUMN -> R.style.ThemeOverlay_PlayHM_Skin_MidAutumn
        AppSkin.QIXI -> R.style.ThemeOverlay_PlayHM_Skin_Qixi
        AppSkin.DUANWU -> R.style.ThemeOverlay_PlayHM_Skin_Duanwu
    }

    fun applyThemeMode(mode: ThemeMode) {
        val targetNightMode = when (mode) {
            ThemeMode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            ThemeMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            ThemeMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
        }
        if (AppCompatDelegate.getDefaultNightMode() != targetNightMode) {
            AppCompatDelegate.setDefaultNightMode(targetNightMode)
        }
    }

    fun applyLanguageMode(mode: LanguageMode) {
        val targetLocales = localeListFor(mode)
        val currentLocales = AppCompatDelegate.getApplicationLocales()
        if (currentLocales.toLanguageTags() != targetLocales.toLanguageTags()) {
            AppCompatDelegate.setApplicationLocales(targetLocales)
        }
    }

    /**
     * Ensures the given [context] (and `applicationContext`) `Resources.configuration` immediately
     * reflects [mode] even when the host Activity handles `android:configChanges="locale|layoutDirection"`
     * without Activity recreation (including on Android < 13 and Robolectric).
     */
    @Suppress("DEPRECATION")
    fun syncContextResourcesLocale(context: Context, mode: LanguageMode) {
        val locale = resolveEffectiveLocale(mode)
        java.util.Locale.setDefault(locale)
        listOfNotNull(context, context.applicationContext).distinct().forEach { target ->
            val res = target.resources
            val config = Configuration(res.configuration)
            config.setLocale(locale)
            config.setLayoutDirection(locale)
            res.updateConfiguration(config, res.displayMetrics)
        }
    }

    fun localeListFor(mode: LanguageMode): LocaleListCompat =
        if (mode == LanguageMode.SYSTEM || mode.languageTag.isEmpty()) {
            LocaleListCompat.getEmptyLocaleList()
        } else {
            LocaleListCompat.forLanguageTags(mode.languageTag)
        }

    private fun resolveEffectiveLocale(mode: LanguageMode): java.util.Locale {
        if (mode != LanguageMode.SYSTEM && mode.languageTag.isNotEmpty()) {
            return java.util.Locale.forLanguageTag(mode.languageTag)
        }
        val sysList = android.content.res.Resources.getSystem().configuration.locales
        return if (!sysList.isEmpty) sysList[0] else java.util.Locale.getDefault()
    }

    fun isDarkTheme(context: Context): Boolean {
        val nightFlags = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return nightFlags == Configuration.UI_MODE_NIGHT_YES
    }

    @ColorInt
    fun resolveAttrColor(context: Context, @AttrRes attrRes: Int): Int {
        val typedValue = TypedValue()
        val resolved = context.theme.resolveAttribute(attrRes, typedValue, true)
        if (!resolved) return 0
        return if (typedValue.resourceId != 0) {
            context.getColor(typedValue.resourceId)
        } else {
            typedValue.data
        }
    }

    data class SkinPreviewPalette(
        @ColorInt val bgTop: Int,
        @ColorInt val bgMid: Int,
        @ColorInt val bgBottom: Int,
        @ColorInt val card: Int,
        @ColorInt val cardBorder: Int,
        @ColorInt val textPrimary: Int,
        @ColorInt val textSecondary: Int,
        @ColorInt val accent: Int,
    )

    fun previewPalette(context: Context, skin: AppSkin): SkinPreviewPalette {
        val dark = isDarkTheme(context)
        fun c(resId: Int) = context.getColor(resId)
        return when (skin) {
            AppSkin.NONE -> if (!dark) {
                SkinPreviewPalette(
                    c(R.color.pal_classic_light_bg_top),
                    c(R.color.pal_classic_light_bg_mid),
                    c(R.color.pal_classic_light_bg_bottom),
                    c(R.color.pal_classic_light_card),
                    c(R.color.pal_classic_light_card_border),
                    c(R.color.pal_classic_light_text_primary),
                    c(R.color.pal_classic_light_text_secondary),
                    c(R.color.pal_classic_light_accent),
                )
            } else {
                SkinPreviewPalette(
                    c(R.color.pal_classic_dark_bg_top),
                    c(R.color.pal_classic_dark_bg_mid),
                    c(R.color.pal_classic_dark_bg_bottom),
                    c(R.color.pal_classic_dark_card),
                    c(R.color.pal_classic_dark_card_border),
                    c(R.color.pal_classic_dark_text_primary),
                    c(R.color.pal_classic_dark_text_secondary),
                    c(R.color.pal_classic_dark_accent),
                )
            }
            AppSkin.SPRING_FESTIVAL -> if (!dark) {
                SkinPreviewPalette(
                    c(R.color.pal_spring_light_bg_top),
                    c(R.color.pal_spring_light_bg_mid),
                    c(R.color.pal_spring_light_bg_bottom),
                    c(R.color.pal_spring_light_card),
                    c(R.color.pal_spring_light_card_border),
                    c(R.color.pal_spring_light_text_primary),
                    c(R.color.pal_spring_light_text_secondary),
                    c(R.color.pal_spring_light_accent),
                )
            } else {
                SkinPreviewPalette(
                    c(R.color.pal_spring_dark_bg_top),
                    c(R.color.pal_spring_dark_bg_mid),
                    c(R.color.pal_spring_dark_bg_bottom),
                    c(R.color.pal_spring_dark_card),
                    c(R.color.pal_spring_dark_card_border),
                    c(R.color.pal_spring_dark_text_primary),
                    c(R.color.pal_spring_dark_text_secondary),
                    c(R.color.pal_spring_dark_accent),
                )
            }
            AppSkin.CHRISTMAS -> if (!dark) {
                SkinPreviewPalette(
                    c(R.color.pal_xmas_light_bg_top),
                    c(R.color.pal_xmas_light_bg_mid),
                    c(R.color.pal_xmas_light_bg_bottom),
                    c(R.color.pal_xmas_light_card),
                    c(R.color.pal_xmas_light_card_border),
                    c(R.color.pal_xmas_light_text_primary),
                    c(R.color.pal_xmas_light_text_secondary),
                    c(R.color.pal_xmas_light_accent),
                )
            } else {
                SkinPreviewPalette(
                    c(R.color.pal_xmas_dark_bg_top),
                    c(R.color.pal_xmas_dark_bg_mid),
                    c(R.color.pal_xmas_dark_bg_bottom),
                    c(R.color.pal_xmas_dark_card),
                    c(R.color.pal_xmas_dark_card_border),
                    c(R.color.pal_xmas_dark_text_primary),
                    c(R.color.pal_xmas_dark_text_secondary),
                    c(R.color.pal_xmas_dark_accent),
                )
            }
            AppSkin.HALLOWEEN -> if (!dark) {
                SkinPreviewPalette(
                    c(R.color.pal_halloween_light_bg_top),
                    c(R.color.pal_halloween_light_bg_mid),
                    c(R.color.pal_halloween_light_bg_bottom),
                    c(R.color.pal_halloween_light_card),
                    c(R.color.pal_halloween_light_card_border),
                    c(R.color.pal_halloween_light_text_primary),
                    c(R.color.pal_halloween_light_text_secondary),
                    c(R.color.pal_halloween_light_accent),
                )
            } else {
                SkinPreviewPalette(
                    c(R.color.pal_halloween_dark_bg_top),
                    c(R.color.pal_halloween_dark_bg_mid),
                    c(R.color.pal_halloween_dark_bg_bottom),
                    c(R.color.pal_halloween_dark_card),
                    c(R.color.pal_halloween_dark_card_border),
                    c(R.color.pal_halloween_dark_text_primary),
                    c(R.color.pal_halloween_dark_text_secondary),
                    c(R.color.pal_halloween_dark_accent),
                )
            }
            AppSkin.MID_AUTUMN -> if (!dark) {
                SkinPreviewPalette(
                    c(R.color.pal_midautumn_light_bg_top),
                    c(R.color.pal_midautumn_light_bg_mid),
                    c(R.color.pal_midautumn_light_bg_bottom),
                    c(R.color.pal_midautumn_light_card),
                    c(R.color.pal_midautumn_light_card_border),
                    c(R.color.pal_midautumn_light_text_primary),
                    c(R.color.pal_midautumn_light_text_secondary),
                    c(R.color.pal_midautumn_light_accent),
                )
            } else {
                SkinPreviewPalette(
                    c(R.color.pal_midautumn_dark_bg_top),
                    c(R.color.pal_midautumn_dark_bg_mid),
                    c(R.color.pal_midautumn_dark_bg_bottom),
                    c(R.color.pal_midautumn_dark_card),
                    c(R.color.pal_midautumn_dark_card_border),
                    c(R.color.pal_midautumn_dark_text_primary),
                    c(R.color.pal_midautumn_dark_text_secondary),
                    c(R.color.pal_midautumn_dark_accent),
                )
            }
            AppSkin.QIXI -> if (!dark) {
                SkinPreviewPalette(
                    c(R.color.pal_qixi_light_bg_top),
                    c(R.color.pal_qixi_light_bg_mid),
                    c(R.color.pal_qixi_light_bg_bottom),
                    c(R.color.pal_qixi_light_card),
                    c(R.color.pal_qixi_light_card_border),
                    c(R.color.pal_qixi_light_text_primary),
                    c(R.color.pal_qixi_light_text_secondary),
                    c(R.color.pal_qixi_light_accent),
                )
            } else {
                SkinPreviewPalette(
                    c(R.color.pal_qixi_dark_bg_top),
                    c(R.color.pal_qixi_dark_bg_mid),
                    c(R.color.pal_qixi_dark_bg_bottom),
                    c(R.color.pal_qixi_dark_card),
                    c(R.color.pal_qixi_dark_card_border),
                    c(R.color.pal_qixi_dark_text_primary),
                    c(R.color.pal_qixi_dark_text_secondary),
                    c(R.color.pal_qixi_dark_accent),
                )
            }
            AppSkin.DUANWU -> if (!dark) {
                SkinPreviewPalette(
                    c(R.color.pal_duanwu_light_bg_top),
                    c(R.color.pal_duanwu_light_bg_mid),
                    c(R.color.pal_duanwu_light_bg_bottom),
                    c(R.color.pal_duanwu_light_card),
                    c(R.color.pal_duanwu_light_card_border),
                    c(R.color.pal_duanwu_light_text_primary),
                    c(R.color.pal_duanwu_light_text_secondary),
                    c(R.color.pal_duanwu_light_accent),
                )
            } else {
                SkinPreviewPalette(
                    c(R.color.pal_duanwu_dark_bg_top),
                    c(R.color.pal_duanwu_dark_bg_mid),
                    c(R.color.pal_duanwu_dark_bg_bottom),
                    c(R.color.pal_duanwu_dark_card),
                    c(R.color.pal_duanwu_dark_card_border),
                    c(R.color.pal_duanwu_dark_text_primary),
                    c(R.color.pal_duanwu_dark_text_secondary),
                    c(R.color.pal_duanwu_dark_accent),
                )
            }
        }
    }
}
