package com.playhm.android.core.datastore

import com.playhm.android.core.model.AppSkin
import com.playhm.android.core.model.LanguageMode
import com.playhm.android.core.model.QuoteColorScheme
import com.playhm.android.core.model.ReaderFontRatio
import com.playhm.android.core.model.ThemeMode
import com.playhm.android.core.model.UserSettings
import kotlinx.coroutines.flow.Flow

/**
 * Persistent preferences & WanAndroid session cookie store.
 */
interface PlayHmPreferencesDataSource {
    val userSettings: Flow<UserSettings>
    val sessionCookieJar: Flow<String?>

    suspend fun getSessionCookieJar(): String?
    suspend fun setSessionCookieJar(cookieJar: String?)
    suspend fun clearSessionCookieJar()

    suspend fun setThemeMode(mode: ThemeMode)
    suspend fun setLanguageMode(mode: LanguageMode)
    suspend fun setSkin(skin: AppSkin)
    suspend fun setReaderFontRatio(ratio: ReaderFontRatio)
    suspend fun setQuoteColorScheme(scheme: QuoteColorScheme)

    /** 实验室列表拖拽后的顺序（`LabTool` 枚举名列表）；空列表代表默认声明顺序。 */
    suspend fun setLabToolOrder(order: List<String>)
}
