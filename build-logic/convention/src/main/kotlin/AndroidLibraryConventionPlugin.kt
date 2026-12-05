import com.android.build.gradle.LibraryExtension
import com.playhm.android.buildlogic.AndroidBuildConfig
import com.playhm.android.buildlogic.configureKotlinAndroid
import com.playhm.android.buildlogic.libs
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.apply
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies

class AndroidLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            apply(plugin = "com.android.library")
            apply(plugin = "org.jetbrains.kotlin.android")

            extensions.configure<LibraryExtension> {
                configureKotlinAndroid(this)
                testOptions.targetSdk = AndroidBuildConfig.TARGET_SDK
                lint.targetSdk = AndroidBuildConfig.TARGET_SDK
                defaultConfig.testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
                if (file("consumer-rules.pro").exists()) {
                    defaultConfig.consumerProguardFiles("consumer-rules.pro")
                }
                testOptions {
                    animationsDisabled = true
                    unitTests {
                        isIncludeAndroidResources = true
                        isReturnDefaultValues = true
                    }
                }
            }

            dependencies {
                add("implementation", libs.findLibrary("timber").get())
                add("testImplementation", libs.findLibrary("junit4").get())
                add("testImplementation", libs.findLibrary("kotlin.test").get())
                add("testImplementation", libs.findLibrary("kotlinx.coroutines.test").get())
                add("testImplementation", libs.findLibrary("truth").get())
            }
        }
    }
}
