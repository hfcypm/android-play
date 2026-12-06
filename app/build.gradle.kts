plugins {
    alias(libs.plugins.playhm.android.application)
    alias(libs.plugins.playhm.hilt)
}

android {
    namespace = "com.playhm.android"

    defaultConfig {
        applicationId = "com.playhm.android"
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "com.playhm.android.HiltTestRunner"
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
            all {
                it.systemProperty(
                    "robolectric.dependency.repo.url",
                    "https://maven-central.storage-download.googleapis.com/maven2/",
                )
                it.systemProperty("robolectric.dependency.repo.id", "gcs-maven-central")
                it.maxHeapSize = "2g"
            }
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = false
        disable += setOf(
            "AndroidGradlePluginVersion",
            "GradleDependency",
            "NewerVersionAvailable",
            "OldTargetApi",
            "UnusedResources",
            "VectorPath",
            "ContentDescription",
            "SetTextI18n",
            "HardcodedText",
            "ClickableViewAccessibility",
            "SmallSp",
        )
    }
}

dependencies {
    implementation(projects.core.common)
    implementation(projects.core.model)
    implementation(projects.core.datastore)
    implementation(projects.core.database)
    implementation(projects.core.network)
    implementation(projects.core.reader)
    testImplementation(projects.core.reader)
    testImplementation(projects.core.data)
    implementation(projects.core.domain)
    implementation(projects.core.data)
    implementation(projects.core.designsystem)
    implementation(projects.core.ui)

    implementation(projects.feature.home)
    implementation(projects.feature.project)
    implementation(projects.feature.official)
    implementation(projects.feature.system)
    implementation(projects.feature.mine)
    implementation(projects.feature.auth)
    implementation(projects.feature.reader)
    implementation(projects.feature.lab)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.window)
    implementation(libs.google.material)
    implementation(libs.coil)
    implementation(libs.timber)

    testImplementation(projects.core.testing)
    testImplementation(projects.core.database)
    testImplementation(libs.room.runtime)
    testImplementation(libs.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.truth)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.hilt.android.testing)
    kspTest(libs.hilt.compiler)

    androidTestImplementation(projects.core.testing)
    androidTestImplementation(projects.core.data)
    androidTestImplementation(projects.core.reader)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.espresso.core)
    androidTestImplementation(libs.hilt.android.testing)
    kspAndroidTest(libs.hilt.compiler)
}
