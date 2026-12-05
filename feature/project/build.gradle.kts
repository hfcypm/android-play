plugins {
    alias(libs.plugins.playhm.android.feature)
}

android {
    namespace = "com.playhm.android.feature.project"
}

dependencies {
    implementation(libs.androidx.swiperefreshlayout)
    implementation(libs.androidx.recyclerview)
}
