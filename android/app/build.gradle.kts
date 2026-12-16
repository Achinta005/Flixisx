import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.muxics.app"
    compileSdk = 35
    defaultConfig {
        // vivo's Origin player/island only lists apps whose package id is on its built-in whitelist. this default is one of those ids (confirmed to show up in the Origin list); -PappId=<id> overrides it.
        applicationId = (project.findProperty("appId") as String?) ?: "com.soundcloud.android"
        minSdk = 26
        targetSdk = 35
        versionCode = 54
        versionName = "2.22.0"
    }
    buildFeatures { buildConfig = true }
    // GitHub repo ("owner/name") whose latest Release drives in-app updates; override with -PupdateRepo=owner/name.
    defaultConfig.buildConfigField("String", "UPDATE_REPO", "\"${(project.findProperty("updateRepo") as String?) ?: "Achinta005/Flixisx"}\"")
    // Release signing: keystore.properties + the .jks live next to the project (both git-ignored).
    val ksFile = rootProject.file("keystore.properties")
    val signing = if (ksFile.exists()) {
        val p = Properties().apply { ksFile.inputStream().use { load(it) } }
        signingConfigs.create("release") {
            storeFile = rootProject.file(p.getProperty("storeFile")); storePassword = p.getProperty("storePassword")
            keyAlias = p.getProperty("keyAlias"); keyPassword = p.getProperty("keyPassword")
        }
    } else null
    buildTypes {
        debug {
            // Local Ficxus server over `adb reverse tcp:3001 tcp:3001` (override with -PserverUrl=...).
            buildConfigField("String", "SERVER_URL", "\"${(project.findProperty("serverUrl") as String?) ?: "http://localhost:3001"}\"")
            buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"${(project.findProperty("googleWebClientId") as String?) ?: ""}\"")
        }
        release {
            buildConfigField("String", "SERVER_URL", "\"https://server.achinta.me\"")
            buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"${(project.findProperty("googleWebClientId") as String?) ?: ""}\"")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signing ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}

dependencies {
    implementation(project(":shared"))
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.github.teamnewpipe:NewPipeExtractor:v0.27.1") {
        // The extractor calls Rhino directly. Android does not provide the JSR-223 scripting API.
        exclude(group = "org.mozilla", module = "rhino-engine")
    }
    // Playback (background, lock-screen + notification controls via MediaSession)
    implementation("androidx.media3:media3-exoplayer:1.5.0")
    implementation("androidx.media3:media3-session:1.5.0")
    implementation("androidx.media3:media3-ui:1.5.0")
    // Software audio decoders (E-AC3/Dolby Digital+, DTS, TrueHD, AC3...) for phones whose hardware lacks them
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.5.0+1")
    implementation("androidx.media3:media3-datasource-okhttp:1.5.0")
    // Cover art
    implementation("io.coil-kt:coil-compose:2.7.0")
    // Google authorization (YouTube account link: one-time server auth code)
    implementation("com.google.android.gms:play-services-auth:21.2.0")
}

// >> GIT_ALL_IN_ONE:preBuildStartApi
tasks.named("preBuild") { dependsOn(rootProject.tasks.named("startApi")) }
// << GIT_ALL_IN_ONE:preBuildStartApi
