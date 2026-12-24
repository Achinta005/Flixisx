package com.muxics.app

/** Release → production server; debug → local Ficxus (see app/build.gradle.kts). Not configurable from the UI. */
object Config {
    val BASE_URL: String = BuildConfig.SERVER_URL
}
