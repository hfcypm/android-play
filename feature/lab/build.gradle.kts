plugins {
    alias(libs.plugins.playhm.android.feature)
}

android {
    namespace = "com.playhm.android.feature.lab"
}

dependencies {
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.swiperefreshlayout)
    implementation(libs.androidx.viewpager2)
}
