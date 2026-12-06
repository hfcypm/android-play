pluginManagement {
    includeBuild("build-logic")
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
    }
}

rootProject.name = "android-play"

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

include(":app")

// Core foundation modules
include(":core:common")
include(":core:model")
include(":core:network")
include(":core:database")
include(":core:datastore")
include(":core:reader")
include(":core:data")
include(":core:domain")
include(":core:designsystem")
include(":core:ui")
include(":core:testing")

// Feature modules (1:1 parity with next-play-hm)
include(":feature:home")
include(":feature:project")
include(":feature:official")
include(":feature:system")
include(":feature:mine")
include(":feature:auth")
include(":feature:reader")
include(":feature:lab")
include(":feature:market")
