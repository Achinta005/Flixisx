plugins {
    id("org.jetbrains.kotlin.multiplatform")
}

kotlin {
    jvm("androidJvm")
    js { browser() }

    sourceSets.commonMain.dependencies {
        api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    }
}
