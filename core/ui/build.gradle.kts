plugins {
    alias(libs.plugins.playhm.android.library.viewbinding)
}

android {
    namespace = "com.playhm.android.core.ui"
}

dependencies {
    api(projects.core.common)
    api(projects.core.model)
    api(projects.core.designsystem)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.viewpager2)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.google.material)
    implementation(libs.facebook.shimmer)
    implementation(libs.coil)
    implementation(libs.kotlinx.coroutines.android)
}
