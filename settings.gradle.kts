pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    // libadb-android and its SPAKE2 and certificate helpers are only published on JitPack.
    repositories { google(); mavenCentral(); maven("https://jitpack.io") }
}
rootProject.name = "tv-remote"
include(":app")
