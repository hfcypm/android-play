plugins {
    alias(libs.plugins.playhm.android.library)
    alias(libs.plugins.playhm.hilt)
}

android {
    namespace = "com.playhm.android.core.datastore"
}

dependencies {
    api(projects.core.common)
    api(projects.core.model)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.androidx.datastore.preferences)
}
