package com.playhm.android

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.playhm.android.core.network.di.WanApiOkHttp
import com.playhm.android.feature.reader.WebDetailActivity
import com.playhm.android.feature.system.TreeDetailActivity
import dagger.hilt.android.HiltAndroidApp
import okhttp3.OkHttpClient
import timber.log.Timber
import java.util.concurrent.TimeUnit
import javax.inject.Inject

@HiltAndroidApp
class PlayHmApplication : Application(), ImageLoaderFactory {

    @Inject
    @WanApiOkHttp
    lateinit var okHttpClient: OkHttpClient

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        }
        // Wire cross-feature article detail opener for TreeDetailActivity
        TreeDetailActivity.articleOpener = { ctx, url, title ->
            ctx.startActivity(WebDetailActivity.createIntent(ctx, url, title))
        }
    }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .okHttpClient {
                okHttpClient.newBuilder()
                    .connectTimeout(10, TimeUnit.SECONDS)
                    .readTimeout(15, TimeUnit.SECONDS)
                    .build()
            }
            .crossfade(true)
            .respectCacheHeaders(false)
            .build()
}
