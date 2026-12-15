pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositories {
        google(); mavenCentral()
        // JitPack only for NewPipe Extractor (and its nanojson, whose group keeps the capital
        // TeamNewPipe spelling); nothing else may be pulled from JitPack.
        maven("https://jitpack.io") {
            content {
                includeGroup("com.github.teamnewpipe")
                includeGroup("com.github.TeamNewPipe")
            }
        }
    }
}
rootProject.name = "music"
include(":app", ":shared")
