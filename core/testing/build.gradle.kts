plugins {
    alias(libs.plugins.playhm.jvm.library)
}

dependencies {
    api(projects.core.common)
    api(projects.core.model)
    api(projects.core.domain)
    api(libs.junit4)
    api(libs.kotlinx.coroutines.test)
}
