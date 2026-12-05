import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.apply
import org.gradle.kotlin.dsl.configure

class AndroidLibraryViewBindingConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            apply(plugin = "playhm.android.library")
            extensions.configure<LibraryExtension> {
                buildFeatures {
                    viewBinding = true
                }
            }
        }
    }
}
