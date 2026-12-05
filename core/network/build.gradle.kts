plugins {
    alias(libs.plugins.playhm.android.library)
    alias(libs.plugins.playhm.hilt)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.playhm.android.core.network"
}

dependencies {
    api(projects.core.common)
    api(projects.core.model)
    implementation(projects.core.datastore)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx.serialization)

    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(projects.core.datastore)
}
