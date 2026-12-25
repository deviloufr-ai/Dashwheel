pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "0.10.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Only for the USB serial drivers (UsbObd.kt), which are published there alone.
        maven("https://jitpack.io") {
            content { includeGroup("com.github.mik3y") }
        }
        // Only for Mapbox's own Maps SDK (MapboxPanel.kt), which is published there alone.
        maven("https://api.mapbox.com/downloads/v2/releases/maven") {
            content { includeGroupByRegex("com\\.mapbox.*") }
        }
    }
}

rootProject.name = "Dashwheel"
include(":app", ":companion", ":link", ":display", ":unitproto", ":fakeunit", ":baselineprofile", ":roadreplay")
// Road watch's replay harness: a PC tool over recorded drives (tools/roadwatch-replay/README.md).
project(":roadreplay").projectDir = file("tools/roadwatch-replay")