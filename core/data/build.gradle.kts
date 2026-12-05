plugins {
    alias(libs.plugins.playhm.android.library)
    alias(libs.plugins.playhm.hilt)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.playhm.android.core.data"
}

dependencies {
    api(projects.core.common)
    api(projects.core.model)
    api(projects.core.domain)
    implementation(projects.core.network)
    implementation(projects.core.database)
    implementation(projects.core.datastore)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(projects.core.testing)
    testImplementation(projects.core.database)
}
