pluginManagement {
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
        maven("https://gitlab.com/api/v4/projects/18497829/packages/maven") {
            mavenContent {
                includeGroup("com.auroraoss")
            }
        }
    }
}

rootProject.name = "apkup"
include(":core-domain")
include(":core-rust")
include(":core-android")
include(":core-rust-desktop")
include(":shared")
include(":app")
include(":desktop-app")
