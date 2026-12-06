plugins {
    alias(libs.plugins.playhm.android.feature)
}

android {
    namespace = "com.playhm.android.feature.market"
}

dependencies {
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.viewpager2)
}
