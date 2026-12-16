plugins {
    id("org.jetbrains.kotlin.multiplatform")
}

kotlin {
    js {
        browser {
            commonWebpackConfig {
                outputFileName = "flixisx.js"
            }
        }
        binaries.executable()
    }

    sourceSets.jsMain.dependencies {
        implementation(project(":shared"))
        implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
    }
}

val vercelOutput = rootProject.layout.projectDirectory.dir("../.vercel/output")

tasks.register<Sync>("prepareVercel") {
    group = "distribution"
    description = "Build the web app and package it for Vercel prebuilt deployment."
    dependsOn("jsBrowserDistribution")
    from(layout.buildDirectory.dir("dist/js/productionExecutable")) { into("static") }
    from("vercel/config.json")
    into(vercelOutput)
}
