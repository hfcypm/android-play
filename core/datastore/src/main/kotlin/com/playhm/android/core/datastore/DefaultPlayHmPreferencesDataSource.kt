package com.playhm.android.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.playhm.android.core.model.AppSkin
import com.playhm.android.core.model.LanguageMode
import com.playhm.android.core.model.QuoteColorScheme
import com.playhm.android.core.model.ReaderFontRatio
import com.playhm.android.core.model.ThemeMode
import com.playhm.android.core.model.UserSettings
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import timber.log.Timber

private val Context.playHmDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "playhm_preferences",
)

@Singleton
class DefaultPlayHmPreferencesDataSource @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) : PlayHmPreferencesDataSource {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("app_theme")
        val LANGUAGE_MODE = stringPreferencesKey("app_language")
        val SKIN = stringPreferencesKey("app_skin")
        val READER_FONT_RATIO = intPreferencesKey("reader_font_ratio")
        val QUOTE_COLOR_SCHEME = stringPreferencesKey("quote_color_scheme")
        val LAB_TOOL_ORDER = stringPreferencesKey("lab_tool_order")
        val WAN_AUTH_COOKIE_JAR = stringPreferencesKey("wan_auth_cookie_jar")
    }

    private val safeData: Flow<Preferences> = dataStore.data.catch { exception ->
        if (exception is IOException) {
            Timber.e(exception, "Failed reading DataStore preferences; falling back to defaults")
            emit(emptyPreferences())
        } else {
            throw exception
        }
    }

    override val userSettings: Flow<UserSettings> = safeData
        .map { prefs ->
            UserSettings(
                themeMode = ThemeMode.fromStorage(prefs[Keys.THEME_MODE]),
                languageMode = LanguageMode.fromStorage(prefs[Keys.LANGUAGE_MODE]),
                skin = AppSkin.resolve(prefs[Keys.SKIN]),
                readerFontRatio = ReaderFontRatio.fromRatio(
                    prefs[Keys.READER_FONT_RATIO] ?: ReaderFontRatio.MEDIUM.ratio,
                ),
                quoteColorScheme = QuoteColorScheme.fromStorage(prefs[Keys.QUOTE_COLOR_SCHEME]),
                labToolOrder = prefs[Keys.LAB_TOOL_ORDER]
                    ?.split(',')
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() }
                    .orEmpty(),
            )
        }
        .distinctUntilChanged()

    override val sessionCookieJar: Flow<String?> = safeData
        .map { prefs -> prefs[Keys.WAN_AUTH_COOKIE_JAR]?.takeIf { it.isNotBlank() } }
        .distinctUntilChanged()

    override suspend fun getSessionCookieJar(): String? = sessionCookieJar.first()

    override suspend fun setSessionCookieJar(cookieJar: String?) {
        dataStore.edit { prefs ->
            if (cookieJar.isNullOrBlank()) {
                prefs.remove(Keys.WAN_AUTH_COOKIE_JAR)
            } else {
                prefs[Keys.WAN_AUTH_COOKIE_JAR] = cookieJar
            }
        }
    }

    override suspend fun clearSessionCookieJar() {
        dataStore.edit { prefs ->
            prefs.remove(Keys.WAN_AUTH_COOKIE_JAR)
        }
    }

    override suspend fun setThemeMode(mode: ThemeMode) {
        dataStore.edit { prefs ->
            prefs[Keys.THEME_MODE] = mode.storageValue
        }
    }

    override suspend fun setLanguageMode(mode: LanguageMode) {
        dataStore.edit { prefs ->
            prefs[Keys.LANGUAGE_MODE] = mode.storageValue
        }
    }

    override suspend fun setSkin(skin: AppSkin) {
        dataStore.edit { prefs ->
            prefs[Keys.SKIN] = skin.id
        }
    }

    override suspend fun setReaderFontRatio(ratio: ReaderFontRatio) {
        dataStore.edit { prefs ->
            prefs[Keys.READER_FONT_RATIO] = ratio.ratio
        }
    }

    override suspend fun setQuoteColorScheme(scheme: QuoteColorScheme) {
        dataStore.edit { prefs ->
            prefs[Keys.QUOTE_COLOR_SCHEME] = scheme.storageValue
        }
    }

    override suspend fun setLabToolOrder(order: List<String>) {
        dataStore.edit { prefs ->
            val normalized = order
                .asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .toList()
            if (normalized.isEmpty()) {
                prefs.remove(Keys.LAB_TOOL_ORDER)
            } else {
                prefs[Keys.LAB_TOOL_ORDER] = normalized.joinToString(separator = ",")
            }
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class DataStoreModule {
    @Binds
    @Singleton
    abstract fun bindPreferencesDataSource(
        impl: DefaultPlayHmPreferencesDataSource,
    ): PlayHmPreferencesDataSource

    companion object {
        @Provides
        @Singleton
        fun providePreferencesDataStore(
            @ApplicationContext context: Context,
        ): DataStore<Preferences> = context.playHmDataStore
    }
}
