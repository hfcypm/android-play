plugins {
    alias(libs.plugins.playhm.android.library)
    alias(libs.plugins.playhm.android.room)
    alias(libs.plugins.playhm.hilt)
}

android {
    namespace = "com.playhm.android.core.database"
}

dependencies {
    api(projects.core.common)
    api(projects.core.model)
    implementation(libs.kotlinx.coroutines.android)
}
