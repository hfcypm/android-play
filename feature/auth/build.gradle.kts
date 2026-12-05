plugins {
    alias(libs.plugins.playhm.android.feature)
}

android {
    namespace = "com.playhm.android.feature.auth"
}

dependencies {
    implementation(libs.androidx.constraintlayout)
}
