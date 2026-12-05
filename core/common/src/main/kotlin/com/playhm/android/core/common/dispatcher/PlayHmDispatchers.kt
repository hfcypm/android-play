package com.playhm.android.core.common.dispatcher

import javax.inject.Qualifier
import kotlin.annotation.AnnotationRetention.RUNTIME

@Qualifier
@Retention(RUNTIME)
annotation class Dispatcher(val playHmDispatcher: PlayHmDispatchers)

enum class PlayHmDispatchers {
    Default,
    IO,
    Main,
}
