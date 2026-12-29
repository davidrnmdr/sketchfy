rootProject.name = "sketchify"

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io") {
            content {
                includeGroup("com.github.requery")
            }
        }
    }
}

include(":shared")
include(":desktopApp")
include(":androidApp")
