plugins {
    alias(libs.plugins.playhm.android.library)
}

android {
    namespace = "com.playhm.android.core.domain"
}

dependencies {
    api(projects.core.common)
    api(projects.core.model)
    api(projects.core.reader)
    implementation(libs.javax.inject)
    implementation(libs.kotlinx.coroutines.android)
}
