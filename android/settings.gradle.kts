pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io") {
            content {
                includeModule("com.github.teamnewpipe", "NewPipeExtractor")
                includeModule("com.github.TeamNewPipe", "nanojson")
            }
        }
    }
}
rootProject.name = "Muxics"
include(":app")
