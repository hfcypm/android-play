plugins {
    alias(libs.plugins.playhm.android.application)
    alias(libs.plugins.playhm.hilt)
}

android {
    namespace = "com.playhm.android"

    /**
     * 固定签名 + 固定包名 = 可覆盖安装。
     *
     * 这里使用仓库内随源码一起管理的共享签名（`app/keystore/playhm-shared-debug.p12`）：
     * - 每个 CI Runner 的 `~/.android/debug.keystore` 都是**重新随机生成**的，导致每次 CI 打出的
     *   Debug APK 签名证书都不同，覆盖安装时必然报 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`。
     * - 改为固定 keystore 后，CI / 本地 / Release 打出来的所有包签名指纹完全一致，
     *   新包可直接覆盖旧包（`adb install -r` 或点击 APK 安装），Room 数据（自选股 / 历史 / 缓存）全部保留。
     *
     * ⚠️ 该证书仅用于内测分发与本地安装；如需上架 Google Play，请替换为你自己的私有上传密钥。
     */
    signingConfigs {
        create("sharedDebug") {
            storeFile = file("keystore/playhm-shared-debug.p12")
            storeType = "PKCS12"
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    defaultConfig {
        applicationId = "com.playhm.android"
        // 版本号单调递增，保证新包永远被系统识别为“升级”而不是“降级”。
        versionCode = 2
        versionName = "1.0.1"
        testInstrumentationRunner = "com.playhm.android.HiltTestRunner"
    }

    buildTypes {
        debug {
            // Debug 与 Release 共用同一个 applicationId：升级永远落在同一个包里，
            // 不会在同一台设备上出现 `com.playhm.android` 与 `com.playhm.android.debug` 两个“克隆应用”。
            signingConfig = signingConfigs.getByName("sharedDebug")
            isMinifyEnabled = false
        }
        release {
            // Release 也用同一把钥匙签名，保证 debug ⇄ release 之间同样可以覆盖升级。
            signingConfig = signingConfigs.getByName("sharedDebug")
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
    implementation(projects.feature.market)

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
