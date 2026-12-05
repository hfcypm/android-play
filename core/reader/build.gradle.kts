plugins {
    alias(libs.plugins.playhm.android.library)
    alias(libs.plugins.playhm.hilt)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.playhm.android.core.reader"
}

dependencies {
    api(projects.core.common)
    api(projects.core.model)
    implementation(projects.core.network)
    implementation(projects.core.database)

    implementation(libs.jsoup)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.okhttp.mockwebserver)
}
