pluginManagement {
    repositories {
        if (providers.gradleProperty("webOnly").orNull != "true") google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        if (providers.gradleProperty("webOnly").orNull != "true") google()
        mavenCentral()
        maven("https://jitpack.io") {
            content {
                includeModule("com.github.teamnewpipe", "NewPipeExtractor")
                includeModule("com.github.TeamNewPipe", "nanojson")
            }
        }
    }
}
rootProject.name = "Flixisx"
if (providers.gradleProperty("webOnly").orNull != "true") include(":app")
include(":shared", ":web")
project(":shared").projectDir = file("../shared")
project(":web").projectDir = file("../web")
