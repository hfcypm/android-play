package com.playhm.android.core.network.di

import com.playhm.android.core.common.clock.Clock
import com.playhm.android.core.common.dispatcher.Dispatcher
import com.playhm.android.core.common.dispatcher.PlayHmDispatchers
import com.playhm.android.core.network.client.WanHttpClient
import com.playhm.android.core.network.interceptor.RequestTraceInterceptor
import com.playhm.android.core.network.interceptor.WanSessionCookieInterceptor
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient

@Qualifier
@Retention(AnnotationRetention.RUNTIME)
annotation class WanApiOkHttp

@Qualifier
@Retention(AnnotationRetention.RUNTIME)
annotation class PlainExternalOkHttp

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    @Provides
    @Dispatcher(PlayHmDispatchers.IO)
    fun provideIoDispatcher(): CoroutineDispatcher = Dispatchers.IO

    @Provides
    @Dispatcher(PlayHmDispatchers.Default)
    fun provideDefaultDispatcher(): CoroutineDispatcher = Dispatchers.Default

    @Provides
    @Dispatcher(PlayHmDispatchers.Main)
    fun provideMainDispatcher(): CoroutineDispatcher = Dispatchers.Main

    @Provides
    @Singleton
    fun provideClock(): Clock = Clock.System

    @Provides
    @Singleton
    fun provideNetworkJson(): Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        explicitNulls = false
    }

    @Provides
    @Singleton
    @WanApiOkHttp
    fun provideWanOkHttpClient(
        traceInterceptor: RequestTraceInterceptor,
        cookieInterceptor: WanSessionCookieInterceptor,
    ): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(WanHttpClient.CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .readTimeout(WanHttpClient.READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .writeTimeout(WanHttpClient.READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(false) // Retries are explicitly managed by WanHttpClient
        .addInterceptor(traceInterceptor)
        .addInterceptor(cookieInterceptor)
        .build()

    @Provides
    @Singleton
    @PlainExternalOkHttp
    fun providePlainExternalOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10_000L, TimeUnit.MILLISECONDS)
        .readTimeout(15_000L, TimeUnit.MILLISECONDS)
        .followRedirects(false) // Reader mode manually inspects each redirect hop for SSRF safety
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()

    @Provides
    @Singleton
    fun provideWanHttpClient(
        @WanApiOkHttp okHttpClient: OkHttpClient,
        json: Json,
        @Dispatcher(PlayHmDispatchers.IO) ioDispatcher: CoroutineDispatcher,
        clock: Clock,
    ): WanHttpClient = WanHttpClient(
        okHttpClient = okHttpClient,
        json = json,
        ioDispatcher = ioDispatcher,
        clock = clock,
    )
}
