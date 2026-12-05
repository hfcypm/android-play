plugins {
    alias(libs.plugins.playhm.android.library.viewbinding)
}

android {
    namespace = "com.playhm.android.core.designsystem"
}

dependencies {
    api(projects.core.common)
    api(projects.core.model)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    api(libs.androidx.dynamicanimation)
    implementation(libs.google.material)
}
