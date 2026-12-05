plugins {
    alias(libs.plugins.playhm.android.feature)
}

android {
    namespace = "com.playhm.android.feature.reader"
}

dependencies {
    implementation(projects.core.reader)
    implementation(libs.androidx.webkit)
    implementation(libs.coil)
}
